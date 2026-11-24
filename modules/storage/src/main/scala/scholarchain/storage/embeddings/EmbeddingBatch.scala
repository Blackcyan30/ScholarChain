package scholarchain.storage.embeddings

import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.{CodingErrorAction, StandardCharsets}
import java.text.Normalizer
import scala.util.control.NonFatal

import scholarchain.core.ids.{ExportHashFields, IdHash, StableIds}
import scholarchain.core.model.{DocumentType, LoadManifest, SemanticDocument}
import scholarchain.core.validation.Validation
import scholarchain.core.wire.StrictJson.{ReadWriter, read, write}
import scholarchain.core.wire.Wire
import scholarchain.storage.dynamodb.{
  DynamoStore,
  EmbeddingAttempt,
  StoredItem,
  TableKey,
  WriteResult
}
import scholarchain.storage.s3.{
  ImmutableObjects,
  ObjectInput,
  ObjectPath,
  ObjectStore,
  StoredObject,
  WriteOutcome
}
import scholarchain.storage.vectors.{VectorIndex, VectorInput, VectorKey, VectorStore}

/** Model identity includes both the model and its version. */
trait Embedder:
  def modelVersion: String
  def embed(normalizedText: String): Vector[Float]
  def embedCounted(normalizedText: String, onAttempt: () => Unit): Vector[Float] =
    onAttempt()
    embed(normalizedText)

final case class EmbeddingJob(document: SemanticDocument, attributes: Map[String, String])
final case class EmbeddingManifest(runId: String, jobs: Vector[EmbeddingJob]):
  require(
    runId != null && jobs != null && jobs.forall(j =>
      j != null && j.document != null && j.document.provenance.runId == runId
    ),
    "manifest run ID must match every document"
  )

trait BoundedTextReader:
  def get(bucket: String, key: String, maxBytes: Int): Option[StoredObject]

final case class BatchLimits(maxJobs: Int, maxTextBytes: Int, maxAttempts: Int):
  require(maxJobs > 0 && maxTextBytes > 0 && maxAttempts > 0)

enum JobStatus:
  case Published, Skipped, Failed, Unknown, InProgress, Conflict

final case class JobResult(key: Option[String], status: JobStatus, detail: String)

private final case class WorkState(runId: String, attempt: Int, state: String) derives ReadWriter

/** A manifest-driven worker. Work rows serialize attempts across workers and restarts. */
final class EmbeddingBatch(
    objects: ObjectStore,
    reader: BoundedTextReader,
    ledger: DynamoStore,
    vectors: VectorStore,
    embedder: Embedder,
    allowedBuckets: Set[String],
    limits: BatchLimits
):
  require(
    objects != null && reader != null && ledger != null && vectors != null && embedder != null
  )
  require(allowedBuckets != null && allowedBuckets.nonEmpty && allowedBuckets.forall(_.nonEmpty))
  require(limits != null)

  private def location(pointer: String): (String, String) =
    val uri = URI.create(pointer)
    require(uri.getScheme == "s3" && allowedBuckets.contains(uri.getHost), "unapproved bucket")
    require(uri.getRawPath != null && uri.getRawPath.length > 1, "missing object key")
    require(!uri.getRawPath.contains("%"), "encoded object keys are unsupported")
    (uri.getHost, uri.getRawPath.substring(1))

  /** Writes versioned source text to the exact pointer in the semantic document. */
  def storeText(document: SemanticDocument, path: ObjectPath, text: String): WriteOutcome =
    require(Validation.errors(document).isEmpty, "invalid semantic document")
    require(text != null && StandardCharsets.UTF_8.newEncoder().canEncode(text), "invalid text")
    require(IdHash.textHash(text) == document.textHash, "text hash mismatch")
    val (bucket, key) = location(document.textS3Uri)
    require(bucket == path.bucket && key == path.key, "text pointer differs from object path")
    val bytes = Normalizer.normalize(text, Normalizer.Form.NFC).getBytes(StandardCharsets.UTF_8)
    require(bytes.length <= limits.maxTextBytes, "text exceeds configured bound")
    new ImmutableObjects(objects).write(path, ObjectInput(bytes, document.sourcePointers))

  private def text(document: SemanticDocument): String =
    val (bucket, key) = location(document.textS3Uri)
    val stored = reader
      .get(bucket, key, limits.maxTextBytes)
      .getOrElse(throw IllegalArgumentException("text missing"))
    val checked = StoredObject.checked(stored.bytes, stored.hash, stored.sourceReferences)
    require(checked.sourceReferences == document.sourcePointers, "source pointers differ")
    require(checked.bytes.size <= limits.maxTextBytes, "text exceeds configured bound")
    val decoder = StandardCharsets.UTF_8
      .newDecoder()
      .onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT)
    val value = decoder.decode(ByteBuffer.wrap(checked.bytes.toArray)).toString
    require(IdHash.textHash(value) == document.textHash, "text hash mismatch")
    Normalizer.normalize(value, Normalizer.Form.NFC)

  private def index(document: SemanticDocument): VectorIndex =
    VectorIndex.values.find(_.documentType == document.documentType).get

  private def identitySelector(doc: SemanticDocument): Option[String] = doc.documentType match
    case DocumentType.ResearcherProfile => Some("researcherId")
    case DocumentType.CommunitySummary  => Some("communityId")
    case DocumentType.PaperAbstract     => Some("workId")
    case DocumentType.TopicInstitutionSummary if StableIds.isTopicId(doc.entityId) =>
      Some("topicId")
    case DocumentType.TopicInstitutionSummary => Some("institutionId")
    case DocumentType.CollaborationPath       => None

  private def selectors(job: EmbeddingJob): Map[String, String] =
    val canonical = identitySelector(job.document).map(_ -> job.document.entityId).toMap
    canonical ++ job.attributes

  private def publicationResult(
      job: EmbeddingJob,
      published: EmbeddingAttempt
  ): JobResult =
    if published.runId != job.document.provenance.runId then
      JobResult(None, JobStatus.Conflict, "publication belongs to a different run")
    else if job.attributes.forall((key, value) => published.selectors.get(key).contains(value)) then
      JobResult(Some(published.storedVectorKey), JobStatus.Skipped, "already published")
    else
      JobResult(
        Some(published.storedVectorKey),
        JobStatus.Conflict,
        "published selectors differ or are missing; reindex with a new revision"
      )

  private def workFields(doc: SemanticDocument, model: String): Vector[String] =
    val fields = Vector(
      vectors.bucket,
      index(doc).name,
      doc.documentType.wire,
      doc.entityId,
      doc.windowStartYear.toString,
      doc.windowEndYear.toString,
      doc.ordinal.map(_.toString).getOrElse(""),
      doc.textHash,
      model
    )
    require(fields.forall(ExportHashFields.valid), "invalid logical identity")
    fields

  def workIdentity(doc: SemanticDocument, model: String): String =
    val runId = doc.provenance.runId
    require(StableIds.isRunId(runId), "invalid work run ID")
    "embedding:v2:" + IdHash.digest(
      "scholarchain/embedding-work/v2",
      runId +: workFields(doc, model)
    )

  private def workKey(key: String): TableKey =
    val version =
      if key.startsWith("embedding:v2:") then "embedding-work-v2" else "embedding-work-v1"
    TableKey.artifact(key, version)

  private def selectedWork(doc: SemanticDocument, model: String, scoped: String): String =
    val legacy =
      "embedding:" + IdHash.digest("scholarchain/embedding-work/v1", workFields(doc, model))
    val sameRun = ledger.read(workKey(legacy)).exists { item =>
      read[WorkState](item.payload).runId == doc.provenance.runId
    }
    if sameRun && ledger.read(workKey(scoped)).isEmpty then legacy else scoped

  private def reserve(key: String, runId: String): Either[JobStatus, (StoredItem, WorkState)] =
    val itemKey = workKey(key)
    ledger.read(itemKey) match
      case None =>
        val state = WorkState(runId, 1, "IN_PROGRESS")
        val item = StoredItem(itemKey, write(state), 1, None)
        if ledger.create(item) == WriteResult.Written then Right(item -> state)
        else Left(JobStatus.InProgress)
      case Some(old) =>
        val prior = read[WorkState](old.payload)
        val terminal = if prior.state == "IN_PROGRESS" then
          ledger.embeddingAttempt(prior.runId, key, prior.attempt)
        else None
        if terminal.exists(_.status == "SUCCEEDED") then
          if ledger.markEmbeddingPublished(prior.runId, key, prior.attempt) == WriteResult.Conflict
          then Left(JobStatus.Conflict)
          else
            finish(old, prior, "SUCCEEDED")
            Left(JobStatus.Skipped)
        else if terminal.exists(_.status == "FAILED") then
          finish(old, prior, "FAILED")
          reserve(key, runId)
        else if prior.state != "FAILED" then Left(JobStatus.InProgress)
        else if prior.attempt >= limits.maxAttempts || old.revision == Long.MaxValue then
          Left(JobStatus.Failed)
        else
          val state = WorkState(runId, prior.attempt + 1, "IN_PROGRESS")
          val next = StoredItem(itemKey, write(state), old.revision + 1, None)
          if ledger.replace(next, old.revision) == WriteResult.Written then Right(next -> state)
          else Left(JobStatus.InProgress)

  private def finish(item: StoredItem, state: WorkState, status: String): Unit =
    val updated =
      item.copy(payload = write(state.copy(state = status)), revision = item.revision + 1)
    if ledger.replace(updated, item.revision) == WriteResult.Conflict then
      throw IllegalStateException("work state update failed; reconciliation required")

  private case class Prepared(
      position: Int,
      job: EmbeddingJob,
      input: VectorInput,
      logical: String,
      row: StoredItem,
      state: WorkState,
      embeddingAttempts: Int
  )

  /** The load artifact is UTF-8 NDJSON of schema-versioned SemanticDocument records. */
  def runLoadManifest(manifest: LoadManifest, maxManifestBytes: Int): Vector[JobResult] =
    run(readLoadManifest(manifest, maxManifestBytes, limits.maxJobs))

  /** Validate the complete bounded shard before beginning any batch or model call. */
  def runLoadManifestBatched(
      manifest: LoadManifest,
      maxManifestBytes: Int,
      maxManifestJobs: Int,
      beforeBatch: () => Unit
  ): Vector[JobResult] =
    require(beforeBatch != null, "missing batch readiness callback")
    val decoded = readLoadManifest(manifest, maxManifestBytes, maxManifestJobs)
    val model = embedder.modelVersion
    val identities = decoded.jobs.iterator.map(job => workIdentity(job.document, model)).toSet
    require(identities.size == decoded.jobs.size, "duplicate logical job in load manifest")
    decoded.jobs
      .grouped(limits.maxJobs)
      .flatMap { jobs =>
        beforeBatch()
        run(EmbeddingManifest(decoded.runId, jobs))
      }
      .toVector

  private def readLoadManifest(
      manifest: LoadManifest,
      maxManifestBytes: Int,
      maxManifestJobs: Int
  ): EmbeddingManifest =
    require(manifest != null && Validation.errors(manifest).isEmpty, "invalid load manifest")
    require(manifest.destination == "S3_VECTORS", "wrong load destination")
    require(maxManifestBytes > 0 && maxManifestBytes < Int.MaxValue, "invalid manifest bound")
    require(
      maxManifestJobs > 0 && manifest.recordCount <= maxManifestJobs,
      "manifest count exceeds configured bound"
    )
    val (bucket, key) = location(manifest.artifactUri)
    val raw = reader
      .get(bucket, key, maxManifestBytes)
      .getOrElse(throw IllegalArgumentException("manifest object missing"))
    val artifact = StoredObject.checked(raw.bytes, raw.hash, raw.sourceReferences)
    require(
      artifact.bytes.size <= maxManifestBytes && artifact.hash == manifest.contentHash,
      "manifest hash or size mismatch"
    )
    require(artifact.sourceReferences == manifest.sourcePointers, "manifest sources differ")
    val decoder = StandardCharsets.UTF_8
      .newDecoder()
      .onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT)
    val value = decoder.decode(ByteBuffer.wrap(artifact.bytes.toArray)).toString
    val records =
      if value.isEmpty then Vector.empty else value.stripSuffix("\n").split("\n", -1).toVector
    require(
      records.size.toLong == manifest.recordCount && records.forall(_.trim.nonEmpty),
      "manifest record count mismatch"
    )
    val jobs = records.map { line =>
      val doc = Wire
        .readValidated[SemanticDocument](line)
        .fold(error => throw IllegalArgumentException(error.message), identity)
      EmbeddingJob(doc, Map.empty)
    }
    EmbeddingManifest(manifest.runId, jobs)

  def run(manifest: EmbeddingManifest): Vector[JobResult] =
    require(manifest != null, "manifest is required")
    val jobs = manifest.jobs
    require(jobs != null && jobs.size <= limits.maxJobs, "manifest exceeds configured bound")
    val results = Array.fill[Option[JobResult]](jobs.size)(None)
    val pending = scala.collection.mutable.ArrayBuffer.empty[Prepared]
    val seen = scala.collection.mutable.Set.empty[String]
    def cancel(primary: InterruptedException): Nothing =
      Thread.interrupted()
      try
        pending.foreach { p =>
          try
            val result = record(p, ("FAILED", Some("embedding interrupted")), 0)
            if result.status == JobStatus.Unknown then
              primary.addSuppressed(new IllegalStateException(s"${p.logical}: ${result.detail}"))
          catch
            case e: InterruptedException => primary.addSuppressed(e)
            case NonFatal(e)             => primary.addSuppressed(e)
          finally Thread.interrupted()
        }
      finally Thread.currentThread().interrupt()
      throw primary
    try
      jobs.zipWithIndex.foreach { (job, position) =>
        prepare(job, seen) match
          case Left(result) => results(position) = Some(result)
          case Right(p)     => pending += p.copy(position = position)
        if Thread.currentThread().isInterrupted then
          throw new InterruptedException("embedding batch interrupted")
      }
      if Thread.currentThread().isInterrupted then
        throw new InterruptedException("embedding batch interrupted")
    catch
      case e: InterruptedException                             => cancel(e)
      case NonFatal(e) if Thread.currentThread().isInterrupted =>
        val interrupted = new InterruptedException("embedding batch interrupted")
        interrupted.initCause(e)
        cancel(interrupted)
    pending.toVector.groupBy(p => index(p.job.document)).foreach { (idx, entries) =>
      val response = try Right(vectors.write(idx, entries.map(_.input)))
      catch case NonFatal(e) => Left(detail(e))
      entries.foreach { p =>
        val key = p.input.key
        val outcome = response match
          case Left(error)                                   => ("UNKNOWN", Some(error))
          case Right(result) if result.written.contains(key) => ("SUCCEEDED", None)
          case Right(result)                                 =>
            result.unknown.find(_.key.contains(key)) match
              case Some(value) => ("UNKNOWN", Some(value.reason))
              case None        =>
                val reason = result.rejected
                  .find(_.key.contains(key))
                  .map(_.reason)
                reason match
                  case Some(value) => ("FAILED", Some(value))
                  case None        => ("UNKNOWN", Some("vector write returned no outcome"))
        val attempts = response.toOption.flatMap(_.attempts.get(key)).getOrElse(0)
        results(p.position) = Some(record(p, outcome, attempts))
      }
    }
    results.toVector.map(_.get)

  private def safeReason(value: String): String =
    val cleaned = Option(value).getOrElse("").filterNot(Character.isISOControl).trim.take(512)
    if cleaned.isEmpty then "operation failed" else cleaned

  private def detail(e: Throwable): String = safeReason(Option(e.getMessage).getOrElse(""))

  private def prepare(
      job: EmbeddingJob,
      seen: scala.collection.mutable.Set[String]
  ): Either[JobResult, Prepared] =
    val preflight = try
      require(job != null && job.document != null && job.attributes != null, "invalid job")
      val doc = job.document
      require(Validation.errors(doc).isEmpty, "invalid semantic document")
      vectors.validateSelectors(index(doc), doc, job.attributes)
      val model = embedder.modelVersion
      val versionPattern =
        "([A-Za-z0-9][A-Za-z0-9._:/-]*)@([A-Za-z0-9][A-Za-z0-9._:/-]*)#([1-9][0-9]*)".r
      require(
        model != null && model.trim.nonEmpty && ExportHashFields.valid(model),
        "invalid model version"
      )
      val dimensions = model match
        case versionPattern(_, _, number) => number.toIntOption
        case _                            => None
      require(dimensions.contains(vectors.dimension), "model dimensions do not match vector index")
      val vectorKey = VectorKey.deriveForRun(
        doc.documentId,
        doc.textHash,
        model,
        doc.textS3Uri,
        doc.windowStartYear,
        doc.windowEndYear,
        doc.provenance.runId
      )
      val logical = workIdentity(doc, model)
      Right((doc, model, vectorKey, logical))
    catch
      case NonFatal(e) if Thread.currentThread().isInterrupted => throw e
      case NonFatal(e) => Left(JobResult(None, JobStatus.Failed, detail(e)))

    preflight match
      case Left(failure)                          => Left(failure)
      case Right((doc, model, vectorKey, scoped)) =>
        val key = Some(vectorKey)
        try {
          if !seen.add(scoped) then
            return Left(JobResult(key, JobStatus.InProgress, "duplicate key in manifest"))
          val logical = selectedWork(doc, model, scoped)
          if ledger.claimEmbedding(logical, doc.textHash, model) == WriteResult.Conflict then
            return Left(JobResult(key, JobStatus.Conflict, "embedding identity conflict"))
          ledger.publishedEmbedding(logical) match
            case Some(published) =>
              return Left(publicationResult(job, published))
            case None => ()
          reserve(logical, doc.provenance.runId) match
            case Left(JobStatus.Skipped) =>
              val recovered = ledger
                .publishedEmbedding(logical)
                .getOrElse(throw IllegalStateException("recovered publication missing"))
              Left(publicationResult(job, recovered))
            case Left(status) =>
              Left(JobResult(key, status, "work reserved or attempt limit reached"))
            case Right((row, state)) =>
              var embeddingAttempts = 0
              def cancelCurrent(primary: InterruptedException): Nothing =
                Thread.interrupted()
                val placeholder = VectorInput(doc, model, Vector.empty, job.attributes)
                try
                  val result = record(
                    Prepared(0, job, placeholder, logical, row, state, embeddingAttempts),
                    ("FAILED", Some("embedding interrupted")),
                    0
                  )
                  if result.status == JobStatus.Unknown then
                    primary.addSuppressed(new IllegalStateException(s"$logical: ${result.detail}"))
                catch
                  case e: InterruptedException => primary.addSuppressed(e)
                  case NonFatal(e)             => primary.addSuppressed(e)
                throw primary
              try
                val inputText = text(doc)
                val embedding = embedder.embedCounted(inputText, () => embeddingAttempts += 1)
                Right(
                  Prepared(
                    0,
                    job,
                    VectorInput(doc, model, embedding, job.attributes),
                    logical,
                    row,
                    state,
                    embeddingAttempts
                  )
                )
              catch
                case e: InterruptedException                             => cancelCurrent(e)
                case NonFatal(e) if Thread.currentThread().isInterrupted =>
                  val interrupted = new InterruptedException("embedding interrupted")
                  interrupted.initCause(e)
                  cancelCurrent(interrupted)
                case NonFatal(e) =>
                  val placeholder = VectorInput(doc, model, Vector.empty, job.attributes)
                  Left(
                    record(
                      Prepared(0, job, placeholder, logical, row, state, embeddingAttempts),
                      ("FAILED", Some(detail(e))),
                      0
                    )
                  )
        } catch
          case NonFatal(e) if Thread.currentThread().isInterrupted => throw e
          case NonFatal(e) => Left(JobResult(key, JobStatus.Unknown, detail(e)))

  private def record(p: Prepared, outcome: (String, Option[String]), portAttempts: Int): JobResult =
    val doc = p.job.document
    val vectorKey = p.input.key
    val key = Some(vectorKey)
    try
      val attempt = EmbeddingAttempt(
        doc.provenance.runId,
        p.logical,
        doc.textHash,
        p.input.modelVersion,
        p.state.attempt,
        outcome._1,
        outcome._2.map(safeReason),
        doc.sourcePointers,
        portAttempts,
        vectorKey,
        selectors(p.job),
        p.embeddingAttempts
      )
      def recoverInterruptedReceipt(cause: Throwable): Nothing =
        Thread.interrupted()
        var done = false
        try
          var remaining = 3
          while remaining > 0 && !done do
            remaining -= 1
            try done = ledger.recordEmbeddingAttempt(attempt) != WriteResult.Conflict
            catch
              case _: InterruptedException => Thread.interrupted()
              case NonFatal(_)             => Thread.interrupted()
        finally Thread.currentThread().interrupt()
        val interrupted = new InterruptedException("failure receipt interrupted")
        interrupted.initCause(cause)
        if !done then
          interrupted.addSuppressed(
            new IllegalStateException(s"${p.logical}: failure receipt recovery exhausted")
          )
        throw interrupted
      val recorded = try ledger.recordEmbeddingAttempt(attempt)
      catch
        case e: InterruptedException if outcome._1 == "FAILED" && portAttempts == 0 =>
          recoverInterruptedReceipt(e)
        case NonFatal(e)
            if outcome._1 == "FAILED" && portAttempts == 0 &&
              Thread.currentThread().isInterrupted =>
          recoverInterruptedReceipt(e)
      if recorded == WriteResult.Conflict then throw IllegalStateException("attempt conflict")
      if outcome._1 == "SUCCEEDED" then
        if ledger.markEmbeddingPublished(doc.provenance.runId, p.logical, p.state.attempt) ==
            WriteResult.Conflict
        then throw IllegalStateException("publication conflict")
        finish(p.row, p.state, "SUCCEEDED")
        JobResult(key, JobStatus.Published, "published")
      else
        finish(p.row, p.state, outcome._1)
        val status = if outcome._1 == "UNKNOWN" then JobStatus.Unknown else JobStatus.Failed
        JobResult(key, status, safeReason(outcome._2.get))
    catch
      case NonFatal(e) =>
        JobResult(key, JobStatus.Unknown, detail(e))
