package scholarchain.entityresolution

import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path}
import java.time.Instant
import java.util.UUID
import java.util.zip.GZIPInputStream
import software.amazon.awssdk.retries.StandardRetryStrategy
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient
import scala.collection.immutable.VectorMap
import scala.jdk.CollectionConverters.*
import scala.util.Using
import scholarchain.core.config.EntityResolutionConfig
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.Validator
import scholarchain.core.wire.{RecordCodec, StrictJson, Wire}

private[entityresolution] object LocalRecords:
  private val MaxRecords = 50000
  private val CandidateJoin = "J06-candidate-join"
  private val CandidatePartition = "candidates"
  private val ManifestFile = "_run-manifest.json"
  private val CountersFile = "_counters.json"
  private val SuccessMarker = "_SUCCESS"
  private val JobRootArtifacts = Vector(
    ManifestFile,
    s"$ManifestFile.pending",
    "_manifest.json",
    CountersFile,
    "oversize",
    "rejects"
  )

  def lines(path: Path): Vector[String] =
    readLines(path, if Files.isDirectory(path) then partFiles(entries(path)) else Vector(path))

  private def entries(path: Path): Vector[Path] =
    Using.resource(Files.list(path))(_.iterator().asScala.toVector)

  private def partFiles(entries: Vector[Path]): Vector[Path] =
    entries
      .filter(file => Files.isRegularFile(file) && file.getFileName.toString.startsWith("part-"))
      .sorted

  private def readLines(path: Path, files: Vector[Path]): Vector[String] =
    val result = Vector.newBuilder[String]
    var count = 0
    files.foreach { file =>
      Using.Manager { session =>
        val raw = session(Files.newInputStream(file))
        val stream =
          if file.toString.endsWith(".gz") then session(new GZIPInputStream(raw)) else raw
        val reader = session(new BufferedReader(new InputStreamReader(stream, UTF_8.newDecoder())))
        reader.lines().iterator().asScala.foreach { line =>
          count += 1
          require(count <= MaxRecords, s"bounded local input exceeds $MaxRecords lines: $path")
          result += line
        }
      }.get
    }
    result.result()

  def read[T: RecordCodec: Validator](path: Path): Vector[T] =
    decode(path, lines(path))

  private def decode[T: RecordCodec: Validator](path: Path, rows: Vector[String]): Vector[T] =
    rows.zipWithIndex.map { (line, index) =>
      Wire
        .readValidated[T](line)
        .fold(
          e => throw IllegalArgumentException(s"$path input line ${index + 1}: ${e.message}"),
          identity
        )
    }

  def upstreamManifest(path: Path): Option[RunManifest] =
    val partition =
      if Files.isDirectory(path) then Some(path)
      else Option.when(path.getFileName.toString.startsWith("part-"))(path.getParent)
    partition
      .flatMap(p => Option(p.getParent))
      .flatMap(completedManifest)

  private def completedManifest(job: Path): Option[RunManifest] =
    val file = job.resolve(ManifestFile)
    Option.when(Files.isRegularFile(file)) {
      require(
        Files.isRegularFile(job.resolve(SuccessMarker)),
        s"selected upstream run is incomplete: $file"
      )
      Wire
        .readValidated[RunManifest](Files.readString(file, UTF_8))
        .fold(error => throw IllegalArgumentException(s"$file: ${error.message}"), identity)
    }

  /** A directory selected as a complete J06 candidate partition must reconcile with the completed
    * run, whether selected by job root or by partition. A standalone file is an explicit selection
    * and has no whole-run row claim.
    */
  def readCandidates(path: Path): (Vector[MatchCandidate], Option[RunManifest]) =
    val regularFile = Files.isRegularFile(path)
    // Real-path resolution can skip the enclosing job of an intermediate directory link.
    require(
      regularFile || !Files.isSymbolicLink(path),
      s"candidate symlink must select a regular file: $path"
    )
    if regularFile then
      (decode[MatchCandidate](path, readLines(path, Vector(path))), upstreamManifest(path))
    else
      val selected = selectedJ06Partition(path)
      val directory = Option.when(selected.isEmpty && Files.isDirectory(path))(path.toRealPath())
      selected.orElse(directory.flatMap(selectedJ06Partition)) match
        case Some(partition) => readJ06Partition(partition)
        case None            =>
          directory match
            case Some(input) => readFlatCandidates(input)
            case None        => (read[MatchCandidate](path), upstreamManifest(path))

  private def selectedJ06Partition(input: Path): Option[Path] =
    val parent = Option(input.getParent)
    // A success marker can also belong to a flat export. At the parent of `candidates`, it
    // describes the enclosing job instead of the selected part files.
    val selectedPartition = Option(input.getFileName).exists(_.toString == CandidatePartition)
    if selectedPartition && parent.exists(job =>
        namedCandidateJoin(job) || hasJobArtifacts(job) || hasEntry(job, SuccessMarker)
      )
    then Some(input)
    else if Files.isDirectory(input) then
      if namedCandidateJoin(input) || hasJobArtifacts(input) || hasEntry(input, CandidatePartition)
      then Some(input.resolve(CandidatePartition))
      else Option.when(parent.exists(namedCandidateJoin))(input)
    else None

  private def namedCandidateJoin(path: Path): Boolean =
    Option(path.getFileName).exists(_.toString == CandidateJoin)

  private def hasJobArtifacts(path: Path): Boolean =
    JobRootArtifacts.exists(hasEntry(path, _))

  private def hasEntry(path: Path, name: String): Boolean =
    Files.exists(path.resolve(name), LinkOption.NOFOLLOW_LINKS)

  private def readFlatCandidates(input: Path): (Vector[MatchCandidate], Option[RunManifest]) =
    val manifest = upstreamManifest(input)
    require(
      !manifest.exists(_.jobName == CandidateJoin),
      s"expected the J06 candidates partition: $input"
    )
    val children = entries(input)
    val files = partFiles(children)
    require(
      files.nonEmpty && !children.exists(Files.isDirectory(_)),
      s"expected flat candidate part files or a completed J06 output: $input"
    )
    (decode[MatchCandidate](input, readLines(input, files)), manifest)

  private def readJ06Partition(input: Path): (Vector[MatchCandidate], Option[RunManifest]) =
    require(
      input.getFileName.toString == CandidatePartition,
      s"expected the J06 candidates partition: $input"
    )
    require(
      Files.isDirectory(input, LinkOption.NOFOLLOW_LINKS),
      s"missing J06 candidates partition: $input"
    )
    val job = input.getParent
    val completed = completedManifest(job)
      .filter(_.jobName == CandidateJoin)
      .getOrElse(throw IllegalArgumentException(s"missing completed J06 manifest: $input"))
    val expected = expectedJ06Rows(job.resolve(CountersFile))
    val rows = read[MatchCandidate](input)
    require(
      rows.size.toLong == expected,
      s"incomplete J06 candidates partition $input: expected $expected rows, read ${rows.size}"
    )
    require(
      rows.forall(_.provenance.runId == completed.runId),
      s"J06 candidates contain a different run ID: $input"
    )
    require(
      rows.map(_.candidateId).distinct.size == rows.size,
      s"duplicate candidate IDs in J06 partition: $input"
    )
    (rows, Some(completed))

  private def expectedJ06Rows(path: Path): Long =
    val counts = ujson.read(Files.readString(path, UTF_8)).obj
    def count(name: String): Long =
      counts
        .get(name)
        .flatMap(_.numOpt)
        .filter(n => n.isFinite && n >= 0 && n.isWhole && n <= StrictJson.MaxSafeLong.toDouble)
        .fold(throw IllegalArgumentException(s"invalid or missing J06 counter $name: $path"))(
          _.toLong
        )
    val input = count("INPUT_RECORDS")
    val accepted = count("ACCEPTED_RECORDS")
    val rejected = count("REJECTED_RECORDS")
    val drops = count("FIELD_DROPS")
    val rejectsWritten = count("REJECTS_WRITTEN")
    require(
      input == accepted + rejected && rejectsWritten == rejected + drops,
      s"J06 counters do not reconcile: $path"
    )
    // The producer first creates this counter when a candidate is emitted.
    if counts.contains("CANDIDATES_WRITTEN") then count("CANDIDATES_WRITTEN") else 0L

/** Bounded runner. The positional arguments pin the selected inputs and scoring settings. The
  * optional leading Bedrock flag enables a capped live transport.
  */
object ResolutionBatchMain:
  private val JobName = "entity-resolution-batch"
  private val MaxBedrockCalls = 20

  private final case class BedrockMode(modelId: String, callLimit: Int):
    require(
      modelId.nonEmpty && modelId.length <= 2048 &&
        modelId.forall(char => !char.isWhitespace && !char.isControl),
      "Bedrock model ID must be nonempty and contain no whitespace or control characters"
    )
    require(
      callLimit >= 1 && callLimit <= MaxBedrockCalls,
      s"Bedrock call limit must be between 1 and $MaxBedrockCalls"
    )
    val prompt: AdjudicationPrompt = AdjudicationPrompt.bundled

  def main(args: Array[String]): Unit =
    run(
      args,
      () =>
        BedrockRuntimeClient
          .builder()
          .overrideConfiguration(config =>
            config.retryStrategy(
              StandardRetryStrategy.builder().maxAttempts(1).build()
            )
          )
          .build()
    )

  private[entityresolution] def run(
      inputArgs: Array[String],
      openBedrockClient: () => BedrockRuntimeClient
  ): Unit =
    val (mode, args) =
      if inputArgs.headOption.contains("--bedrock") then
        require(inputArgs.length >= 3, "--bedrock requires a model ID and call limit")
        val limit = inputArgs(2).toIntOption.getOrElse(
          throw IllegalArgumentException("Bedrock call limit must be an integer")
        )
        (Some(BedrockMode(inputArgs(1), limit)), inputArgs.drop(3))
      else (None, inputArgs)
    require(
      args.length >= 11,
      "usage: ResolutionBatchMain [--bedrock <model-id> <call-limit>] " +
        "<output-dir> <code-version> <policy-version> <accept> <reject> " +
        "<llm-min> <llm-max> <decided-at> <works> <exact-keys-or-dash> <candidates> [candidates ...]"
    )
    val output = Path.of(args(0)).toAbsolutePath.normalize()
    require(!Files.exists(output, LinkOption.NOFOLLOW_LINKS), s"output already exists: $output")
    val config = EntityResolutionConfig(
      args(2),
      args(3).toDouble,
      args(4).toDouble,
      args(5).toDouble,
      args(6).toDouble
    )
    val policy = ResolutionPolicy(config)
    val decidedAt = Instant.parse(args(7))
    val worksPath = Path.of(args(8)).toAbsolutePath.normalize()
    val keyPath = Option.when(args(9) != "-")(Path.of(args(9)).toAbsolutePath.normalize())
    val candidatePaths = args.drop(10).toVector.map(s => Path.of(s).toAbsolutePath.normalize())
    val candidateInputs = candidatePaths.map(LocalRecords.readCandidates)
    val upstream = ((Vector(worksPath) ++ keyPath).flatMap(LocalRecords.upstreamManifest) ++
      candidateInputs.flatMap(_._2)).distinct
    val works = LocalRecords.read[WorkRecord](worksPath)
    val allKeys = keyPath.toVector.flatMap(LocalRecords.read[ExactIdentifierKey])
    val workKeys = allKeys.filter(_.idType.subjectIsWork)
    val candidates = candidateInputs.flatMap(_._1)
    val selected =
      candidates.map(_.provenance) ++ works.map(_.provenance) ++ allKeys.map(_.provenance)
    val manifest = buildManifest(
      args(1),
      config,
      decidedAt,
      selected,
      upstream,
      works.map(Wire.write(_)) ++ allKeys.map(Wire.write(_)) ++ candidates.map(Wire.write(_)),
      mode
    )
    val run = ResolutionRun(manifest.runId, decidedAt)
    def resolve(adjudicator: Option[Adjudicator]): ResolutionBatchResult =
      ResolutionBatch
        .run(policy, run, works, candidates, workKeys, adjudicator, mode.nonEmpty)
        .fold(error => throw IllegalArgumentException(error), identity)

    val renderedSummary = publish(output) {
      var modelCalls = 0
      var modelCallsSkipped = 0
      val result = mode match
        case None          => resolve(None)
        case Some(bedrock) =>
          Using.resource(openBedrockClient()) { client =>
            val transport = BedrockAdjudicationPort(bedrock.modelId, client)
            val capped: AdjudicationPort = (prompt, evidenceJson) =>
              if modelCalls == bedrock.callLimit then
                modelCallsSkipped += 1
                Left("Bedrock call limit reached")
              else
                modelCalls += 1
                transport.complete(prompt, evidenceJson)
            resolve(
              Some(
                Adjudicator(
                  bedrock.prompt,
                  bedrock.modelId,
                  capped,
                  AdjudicationCache.inMemory()
                )
              )
            )
          }
      val partitions = result.predictions.groupBy(_.decision.decision)
      val counts = ujson.Obj.from(MatchOutcome.values.toVector.map { outcome =>
        outcome.wire -> ujson.Num(partitions.getOrElse(outcome, Vector.empty).size)
      })
      val summary = ujson.Obj(
        "runId" -> manifest.runId,
        "workRecords" -> works.size,
        "workKeyRows" -> workKeys.size,
        "deferredAuthorKeyRows" -> (allKeys.size - workKeys.size),
        "inputCandidateRows" -> candidates.size,
        "distinctPredictions" -> result.predictions.size,
        "outcomes" -> counts,
        "reviewQueue" -> result.reviewQueue.size,
        "eligibleForAdjudication" -> result.predictions.count(_.adjudicationEligible),
        "modelCalls" -> modelCalls
      )
      mode.foreach { bedrock =>
        summary("modelId") = bedrock.modelId
        summary("promptVersion") = bedrock.prompt.version
        summary("policyVersion") = config.policyVersion
        summary("modelCallLimit") = bedrock.callLimit
        summary("modelCallsSkipped") = modelCallsSkipped
      }
      val rendered = ujson.write(summary)
      val outputLines = MatchOutcome.values.toVector.map { outcome =>
        val name = outcome.wire.toLowerCase(java.util.Locale.ROOT) + ".jsonl"
        name -> partitions.getOrElse(outcome, Vector.empty).map(p => Wire.write(p.decision))
      } ++ Vector(
        "predictions.jsonl" -> result.predictions.map(p => ujson.write(p.json)),
        "review-queue.jsonl" -> result.reviewQueue.map(p => ujson.write(p.json)),
        "run-manifest.json" -> Vector(Wire.write(manifest)),
        "summary.json" -> Vector(rendered)
      )
      (outputLines, rendered)
    }
    println(renderedSummary)

  private def buildManifest(
      codeVersion: String,
      config: EntityResolutionConfig,
      decidedAt: Instant,
      provenance: Vector[Provenance],
      upstreamManifests: Vector[RunManifest],
      wireInputs: Vector[String],
      mode: Option[BedrockMode]
  ): RunManifest =
    val configValues = VectorMap(
      "policyVersion" -> config.policyVersion,
      "acceptThreshold" -> config.acceptThreshold.toString,
      "rejectThreshold" -> config.rejectThreshold.toString,
      "llmBandMin" -> config.llmBandMin.toString,
      "llmBandMax" -> config.llmBandMax.toString,
      "adjudicationEnabled" -> mode.nonEmpty.toString
    ) ++ mode.iterator.flatMap(bedrock =>
      Vector(
        "modelId" -> bedrock.modelId,
        "promptVersion" -> bedrock.prompt.version,
        "modelCallLimit" -> bedrock.callLimit.toString
      )
    )
    val digest = IdHash.textHash(
      ujson.write(ujson.Obj.from(configValues.toVector.map((k, value) => k -> ujson.Str(value))))
    )
    val snapshots = (provenance.flatMap(_.snapshotId) ++
      upstreamManifests.flatMap(_.inputSnapshotIds)).distinct.sorted
    val upstream = (provenance.map(_.runId) ++ upstreamManifests.map(_.runId)).distinct.sorted
    val selection =
      IdHash.sha256Hex((wireInputs ++ upstreamManifests.map(Wire.write(_))).sorted.mkString("\n"))
    val parameters = configValues ++ VectorMap(
      "decidedAt" -> decidedAt.toString,
      "inputDigest" -> s"sha256:$selection"
    ) ++ mode.iterator.map(_ => "modelExecutionId" -> UUID.randomUUID().toString)
    val runId = StableIds.runId(JobName, codeVersion, 1, digest, 1, snapshots, upstream, parameters)
    RunManifest(runId, JobName, codeVersion, 1, digest, 1, snapshots, upstream, parameters)

  private def publish(output: Path)(
      prepare: => (Vector[(String, Vector[String])], String)
  ): String =
    // Reserve staging in the destination directory before preparation can make model calls.
    val staging = Files.createTempDirectory(output.getParent, ".resolution-")
    try
      val (files, renderedSummary) = prepare
      files.foreach { (name, rows) =>
        Using.resource(Files.newBufferedWriter(staging.resolve(name), UTF_8)) { writer =>
          rows.foreach { row =>
            writer.write(row)
            writer.newLine()
          }
        }
      }
      Files.move(staging, output)
      renderedSummary
    finally
      if Files.isDirectory(staging, LinkOption.NOFOLLOW_LINKS) then
        Using.resource(Files.newDirectoryStream(staging)) { entries =>
          entries.iterator().asScala.foreach(Files.deleteIfExists)
        }
      Files.deleteIfExists(staging)
