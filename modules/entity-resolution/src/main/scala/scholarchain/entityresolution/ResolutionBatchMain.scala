package scholarchain.entityresolution

import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path}
import java.time.Instant
import java.util.zip.GZIPInputStream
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

  def lines(path: Path): Vector[String] =
    val files =
      if Files.isDirectory(path) then
        Using.resource(Files.list(path))(
          _.iterator().asScala
            .filter(file =>
              Files.isRegularFile(file) && file.getFileName.toString.startsWith("part-")
            )
            .toVector
            .sorted
        )
      else Vector(path)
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
    lines(path).zipWithIndex.map { (line, index) =>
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
    val file = job.resolve("_run-manifest.json")
    Option.when(Files.isRegularFile(file)) {
      require(
        Files.isRegularFile(job.resolve("_SUCCESS")),
        s"selected upstream run is incomplete: $file"
      )
      Wire
        .readValidated[RunManifest](Files.readString(file, UTF_8))
        .fold(error => throw IllegalArgumentException(s"$file: ${error.message}"), identity)
    }

  /** A directory selected as a complete J06 candidate partition must reconcile with the completed
    * run. A standalone file is an explicit selection and has no whole-run row claim.
    */
  def readCandidates(path: Path): (Vector[MatchCandidate], Option[RunManifest]) =
    val directory = Files.isDirectory(path)
    val input = if directory then path.toRealPath() else path
    val jobRoot = directory && (
      Option(input.getFileName).exists(_.toString == CandidateJoin) ||
        completedManifest(input).exists(_.jobName == CandidateJoin)
    )
    require(!jobRoot, s"select the J06 candidates partition: ${input.resolve("candidates")}")
    val manifest = upstreamManifest(input)
    val j06 = directory && (
      Option(input.getParent)
        .flatMap(p => Option(p.getFileName))
        .exists(_.toString == CandidateJoin) ||
        manifest.exists(_.jobName == CandidateJoin)
    )
    val rows = read[MatchCandidate](input)
    if j06 then
      require(
        input.getFileName.toString == "candidates",
        s"expected the J06 candidates partition: $input"
      )
      val completed = manifest
        .filter(_.jobName == CandidateJoin)
        .getOrElse(throw IllegalArgumentException(s"missing completed J06 manifest: $input"))
      val expected = expectedJ06Rows(input.getParent.resolve("_counters.json"))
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
    (rows, manifest)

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

/** Local bounded runner. The positional arguments pin the exact selected input partitions and
  * resolved scoring settings. A live model transport is intentionally absent from this entrypoint.
  */
object ResolutionBatchMain:
  private val JobName = "entity-resolution-batch"

  def main(args: Array[String]): Unit =
    require(
      args.length >= 11,
      "usage: ResolutionBatchMain <output-dir> <code-version> <policy-version> <accept> <reject> " +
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
      works.map(Wire.write(_)) ++ allKeys.map(Wire.write(_)) ++ candidates.map(Wire.write(_))
    )
    val run = ResolutionRun(manifest.runId, decidedAt)
    val result = ResolutionBatch
      .run(policy, run, works, candidates, workKeys)
      .fold(error => throw IllegalArgumentException(error), identity)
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
      "modelCalls" -> 0
    )
    val outputLines = MatchOutcome.values.toVector.map { outcome =>
      val name = outcome.wire.toLowerCase(java.util.Locale.ROOT) + ".jsonl"
      name -> partitions.getOrElse(outcome, Vector.empty).map(p => Wire.write(p.decision))
    } ++ Vector(
      "predictions.jsonl" -> result.predictions.map(p => ujson.write(p.json)),
      "review-queue.jsonl" -> result.reviewQueue.map(p => ujson.write(p.json)),
      "run-manifest.json" -> Vector(Wire.write(manifest)),
      "summary.json" -> Vector(ujson.write(summary))
    )
    publish(output, outputLines)
    println(ujson.write(summary))

  private def buildManifest(
      codeVersion: String,
      config: EntityResolutionConfig,
      decidedAt: Instant,
      provenance: Vector[Provenance],
      upstreamManifests: Vector[RunManifest],
      wireInputs: Vector[String]
  ): RunManifest =
    val configValues = VectorMap(
      "policyVersion" -> config.policyVersion,
      "acceptThreshold" -> config.acceptThreshold.toString,
      "rejectThreshold" -> config.rejectThreshold.toString,
      "llmBandMin" -> config.llmBandMin.toString,
      "llmBandMax" -> config.llmBandMax.toString,
      "adjudicationEnabled" -> "false"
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
    )
    val runId = StableIds.runId(JobName, codeVersion, 1, digest, 1, snapshots, upstream, parameters)
    RunManifest(runId, JobName, codeVersion, 1, digest, 1, snapshots, upstream, parameters)

  private def publish(output: Path, files: Vector[(String, Vector[String])]): Unit =
    val staging = Files.createTempDirectory(output.getParent, ".resolution-")
    try
      files.foreach { (name, rows) =>
        Using.resource(Files.newBufferedWriter(staging.resolve(name), UTF_8)) { writer =>
          rows.foreach { row =>
            writer.write(row)
            writer.newLine()
          }
        }
      }
      Files.move(staging, output)
    finally
      if Files.exists(staging) then
        files.foreach((name, _) => Files.deleteIfExists(staging.resolve(name)))
        Files.delete(staging)
