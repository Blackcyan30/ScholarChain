package scholarchain.storage.vectors

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import scala.util.control.NonFatal

import scholarchain.core.model.{DocumentType, SemanticDocument}
import scholarchain.core.ids.{ExportHashFields, StableIds}
import scholarchain.core.validation.Validation

enum VectorIndex(val name: String, val documentType: DocumentType):
  case Researcher extends VectorIndex("researcher-profile-v1", DocumentType.ResearcherProfile)
  case Community extends VectorIndex("collaboration-community-v1", DocumentType.CommunitySummary)
  case Paper extends VectorIndex("paper-abstract-v1", DocumentType.PaperAbstract)
  case Path extends VectorIndex("collaboration-path-v1", DocumentType.CollaborationPath)
  case TopicInstitution
      extends VectorIndex("topic-institution-summary-v1", DocumentType.TopicInstitutionSummary)

/** Limits are supplied by deployment configuration after P07-B5 is resolved. */
final case class VectorPolicy(
    batchSize: Int,
    metadataBytes: Int,
    dimension: Int,
    maxAttempts: Int,
    maxTopK: Int,
    maxRequestBytes: Int,
    filterFields: Set[String]
):
  require(
    batchSize > 0 && metadataBytes > 0 && dimension > 0 && maxAttempts > 0 &&
      maxTopK > 0 && maxRequestBytes > 0
  )

object VectorKey:
  private[vectors] val RunScopedPrefix = "vector:v3:"

  /** Scope physical keys independently of the text object's address and metadata schema. */
  def deriveForRun(
      documentId: String,
      textHash: String,
      modelVersion: String,
      textS3Uri: String,
      windowStartYear: Int,
      windowEndYear: Int,
      runId: String
  ): String =
    require(StableIds.isRunId(runId), "invalid vector run ID")
    val previous = deriveCurrent(
      documentId,
      textHash,
      modelVersion,
      textS3Uri,
      windowStartYear,
      windowEndYear
    )
    RunScopedPrefix + hashFields(Vector("scholarchain/vector/v3", previous, runId))

  /** Historical window-aware key retained for validating already indexed records. */
  def deriveCurrent(
      documentId: String,
      textHash: String,
      modelVersion: String,
      textS3Uri: String,
      windowStartYear: Int,
      windowEndYear: Int
  ): String =
    require(windowStartYear <= windowEndYear, "invalid window")
    val legacy = derive(documentId, textHash, modelVersion, textS3Uri)
    "vector:" + hashFields(
      Vector("scholarchain/vector/v2", legacy, windowStartYear.toString, windowEndYear.toString)
    )

  def derive(
      documentId: String,
      textHash: String,
      modelVersion: String,
      textS3Uri: String
  ): String =
    require(documentId != null && documentId.nonEmpty && ExportHashFields.valid(documentId))
    require(textHash != null && textHash.matches("sha256:[0-9a-f]{64}"))
    require(
      modelVersion != null && modelVersion.trim.nonEmpty && ExportHashFields.valid(modelVersion)
    )
    require(textS3Uri != null && ExportHashFields.valid(textS3Uri) && textS3Uri.nonEmpty)
    "vector:" + hashFields(Vector(documentId, textHash, modelVersion, textS3Uri))

  private def hashFields(fields: Vector[String]): String =
    val digest = MessageDigest.getInstance("SHA-256")
    fields.foreach { field =>
      val bytes = field.getBytes(StandardCharsets.UTF_8)
      digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array())
      digest.update(bytes)
    }
    java.util.HexFormat.of().formatHex(digest.digest())

final case class VectorInput(
    document: SemanticDocument,
    modelVersion: String,
    values: Vector[Float],
    attributes: Map[String, String]
):
  def key: String =
    VectorKey.deriveForRun(
      document.documentId,
      document.textHash,
      modelVersion,
      document.textS3Uri,
      document.windowStartYear,
      document.windowEndYear,
      document.provenance.runId
    )

final case class StoredVector(
    key: String,
    values: Vector[Float],
    metadata: Map[String, ujson.Value]
)
final case class VectorMatch(
    key: String,
    distance: Option[Float],
    metadata: Map[String, ujson.Value]
)
final case class VectorRejection(key: Option[String], reason: String, attempts: Int)
final case class VectorWriteResult(
    written: Vector[String],
    rejected: Vector[VectorRejection],
    unknown: Vector[VectorRejection],
    attempts: Map[String, Int] = Map.empty
)
final case class VectorQueryResult(matches: Vector[VectorMatch], rejected: Vector[VectorRejection])

trait VectorPort:
  def createBucket(name: String): Unit
  def createIndex(bucket: String, index: VectorIndex, dimension: Int, distance: String): Unit
  def put(bucket: String, index: VectorIndex, vectors: Vector[StoredVector]): Unit
  def query(
      bucket: String,
      index: VectorIndex,
      vector: Vector[Float],
      topK: Int,
      filters: Map[String, ujson.Value]
  ): VectorQueryResult

/** A port throws TransientVectorFailure only when the operation is retryable. */
final class TransientVectorFailure(message: String, cause: Throwable = null)
    extends RuntimeException(message, cause)

/** The service definitively rejected the request before any vectors were written. */
final class RejectedVectorWrite(message: String, cause: Throwable = null)
    extends RuntimeException(message, cause)

final class VectorStore(port: VectorPort, val bucket: String, policy: VectorPolicy):
  require(bucket != null && bucket.trim.nonEmpty)

  private val reserved = Set(
    "documentId",
    "vectorSchemaVersion",
    "documentType",
    "entityId",
    "windowStartYear",
    "windowEndYear",
    "textS3Uri",
    "textHash",
    "sourcePointersHash",
    "embeddingModel",
    "runId",
    "source",
    "policyVersion",
    "promptVersion"
  )
  private val selectors = VectorMetadata.selectors

  def supportsFilter(field: String): Boolean = policy.filterFields.contains(field)

  def dimension: Int = policy.dimension

  /** Validates explicit selectors without writing or reserving any work. */
  def validateSelectors(
      index: VectorIndex,
      document: SemanticDocument,
      attributes: Map[String, String]
  ): Unit =
    require(index != null && document != null && document.documentType == index.documentType)
    require(
      attributes != null && attributes.keySet.subsetOf(policy.filterFields),
      "unsupported metadata field"
    )
    require(attributes.keySet.subsetOf(selectors), "metadata field is not a compact selector")
    require(attributes.keys.forall(k => k != null && k.nonEmpty && !reserved(k)))
    require(attributes.forall((k, v) => VectorMetadata.selectorValid(k, v)), "invalid selector")
    VectorMetadata.identitySelector(index, document.entityId).foreach { selector =>
      require(
        !attributes.contains(selector) || attributes(selector) == document.entityId,
        "identity selector differs from entity ID"
      )
    }

  def createBucket(): Unit = port.createBucket(bucket)
  def createIndex(index: VectorIndex, distance: String): Unit =
    require(index != null && distance != null && distance.trim.nonEmpty)
    port.createIndex(bucket, index, policy.dimension, distance)

  private def prepare(index: VectorIndex, input: VectorInput): StoredVector =
    require(input != null && input.document != null && input.attributes != null)
    require(input.document.documentType == index.documentType, "document type does not match index")
    require(Validation.errors(input.document).isEmpty, "invalid semantic document")
    require(input.values != null && input.values.size == policy.dimension, "wrong dimension")
    require(input.values.forall(java.lang.Float.isFinite), "vector contains non-finite values")
    require(
      input.modelVersion != null && input.modelVersion.trim.nonEmpty &&
        ExportHashFields.valid(input.modelVersion),
      "invalid embedding model version"
    )
    validateSelectors(index, input.document, input.attributes)
    val document = input.document
    val canonical = VectorMetadata
      .identitySelector(index, document.entityId)
      .map(name => Map(name -> ujson.Str(document.entityId)))
      .getOrElse(Map.empty)
    val base: Map[String, ujson.Value] =
      canonical ++ input.attributes.map((k, v) => k -> ujson.Str(v)) ++ Map(
        "documentId" -> ujson.Str(document.documentId),
        "vectorSchemaVersion" -> ujson.Str("2"),
        "documentType" -> ujson.Str(document.documentType.wire),
        "entityId" -> ujson.Str(document.entityId),
        "windowStartYear" -> ujson.Num(document.windowStartYear),
        "windowEndYear" -> ujson.Num(document.windowEndYear),
        "textS3Uri" -> ujson.Str(document.textS3Uri),
        "textHash" -> ujson.Str(document.textHash),
        "sourcePointersHash" -> ujson.Str(
          VectorProvenance.sourcePointersHash(document.sourcePointers)
        ),
        "embeddingModel" -> ujson.Str(input.modelVersion),
        "runId" -> ujson.Str(document.provenance.runId),
        "source" -> ujson.Str(document.provenance.sourceType.wire)
      )
    val metadata =
      base ++ document.provenance.policyVersion.map(v => "policyVersion" -> ujson.Str(v)) ++
        document.provenance.promptVersion.map(v => "promptVersion" -> ujson.Str(v))
    VectorMetadata.validateContent(index, input.key, metadata)
    val metadataJson = ujson.write(ujson.Obj.from(metadata))
    require(metadataJson.getBytes(StandardCharsets.UTF_8).length <= policy.metadataBytes)
    StoredVector(input.key, input.values, metadata)

  def write(index: VectorIndex, inputs: Vector[VectorInput]): VectorWriteResult =
    require(index != null && inputs != null)
    val rejected = Vector.newBuilder[VectorRejection]
    val valid = inputs.flatMap { input =>
      try Some(prepare(index, input))
      catch
        case NonFatal(e) =>
          val candidate = try
            Option(input)
              .filter(i => i.document != null && Validation.errors(i.document).isEmpty)
              .map(_.key)
          catch case NonFatal(_) => None
          rejected += VectorRejection(
            candidate,
            Option(e.getMessage).getOrElse("invalid vector"),
            0
          )
          None
    }
    val unique = valid.groupBy(_.key).toVector.sortBy(_._1).flatMap { (key, entries) =>
      if entries.distinct.size == 1 then entries.headOption
      else
        rejected += VectorRejection(Some(key), "conflicting duplicate vector key", 0)
        None
    }
    val written = Vector.newBuilder[String]
    val unknown = Vector.newBuilder[VectorRejection]
    val attempts = scala.collection.mutable.Map.empty[String, Int]
    val batches = Vector.newBuilder[Vector[StoredVector]]
    var current = Vector.empty[StoredVector]
    var currentBytes = 2L
    unique.foreach { v =>
      val item = ujson.Obj(
        "key" -> ujson.Str(v.key),
        "data" -> ujson.Arr.from(v.values.map(x => ujson.Num(x.toDouble))),
        "metadata" -> ujson.Obj.from(v.metadata)
      )
      val itemBytes = ujson.write(item).getBytes(StandardCharsets.UTF_8).length.toLong
      if itemBytes + 2 > policy.maxRequestBytes then
        rejected += VectorRejection(Some(v.key), "request byte budget exceeded", 0)
      else
        if current.nonEmpty &&
          (current.size == policy.batchSize || currentBytes + itemBytes + 1 > policy.maxRequestBytes)
        then
          batches += current
          current = Vector.empty
          currentBytes = 2
        currentBytes += itemBytes + (if current.nonEmpty then 1 else 0)
        current :+= v
    }
    if current.nonEmpty then batches += current
    batches.result().foreach { batch =>
      var attempt = 0
      var done = false
      var earlierUnknown = false
      while !done && attempt < policy.maxAttempts do
        attempt += 1
        batch.foreach(v => attempts.update(v.key, attempt))
        try
          port.put(bucket, index, batch)
          written ++= batch.map(_.key)
          done = true
        catch
          case e: RejectedVectorWrite =>
            if earlierUnknown then
              batch.foreach(v => unknown += VectorRejection(Some(v.key), e.toString, attempt))
            else batch.foreach(v => rejected += VectorRejection(Some(v.key), e.toString, attempt))
            done = true
          case e: TransientVectorFailure if attempt < policy.maxAttempts => earlierUnknown = true
          case e: TransientVectorFailure                                 =>
            batch.foreach(v => unknown += VectorRejection(Some(v.key), e.toString, attempt))
            done = true
          case NonFatal(e) =>
            batch.foreach(v => unknown += VectorRejection(Some(v.key), e.toString, attempt))
            done = true
    }
    VectorWriteResult(written.result(), rejected.result(), unknown.result(), attempts.toMap)

  def query(
      index: VectorIndex,
      vector: Vector[Float],
      topK: Int,
      filters: Map[String, ujson.Value]
  ): VectorQueryResult =
    require(index != null && vector != null && vector.size == policy.dimension)
    require(vector.forall(java.lang.Float.isFinite) && topK > 0 && topK <= policy.maxTopK)
    require(filters != null && filters.keySet.subsetOf(policy.filterFields))
    require(
      filters.keySet.subsetOf(
        selectors ++ Set(
          "source",
          "documentType",
          "embeddingModel",
          "vectorSchemaVersion",
          "runId",
          "windowStartYear",
          "windowEndYear"
        )
      )
    )
    require(filters.forall((k, v) => VectorMetadata.filterValid(index, k, v)))
    val result = port.query(bucket, index, vector, topK, filters)
    val matches = Vector.newBuilder[VectorMatch]
    val rejected = Vector.newBuilder[VectorRejection]
    rejected ++= result.rejected
    result.matches.foreach { hit =>
      try
        VectorMetadata.validate(index, hit)
        require(
          filters.get("runId").forall(run => hit.metadata.get("runId").contains(run)),
          "query hit is outside the requested run"
        )
        matches += hit
      catch
        case NonFatal(e) =>
          rejected += VectorRejection(
            Option(hit).flatMap(h => Option(h.key)),
            Option(e.getMessage).getOrElse("invalid query hit"),
            0
          )
    }
    VectorQueryResult(matches.result(), rejected.result())
