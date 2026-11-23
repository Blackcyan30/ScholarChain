package scholarchain.spark

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, StandardCopyOption}
import scala.jdk.CollectionConverters.*

import org.apache.hadoop.fs.{Path as HadoopPath}
import org.apache.spark.sql.SparkSession

import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.{LoadManifest, RunManifest}
import scholarchain.core.wire.Wire

object SparkExportMain:
  private val Job = "S01-temporal-collaboration-export"
  private val MaximumPartitions = 128
  private val MaximumDecisionOrigins = 64
  private val RunManifestFile = "_run-manifest.json"
  private val LoadManifestsFile = "_load-manifests.ndjson"
  private val CountersFile = "_counters.json"

  final case class Spec(
      j09Path: String,
      outputRoot: String,
      bucket: String,
      window: GraphWindow,
      partitions: Int,
      codeVersion: String,
      decisionPaths: Vector[String] = Vector.empty
  ):
    require(
      j09Path.nonEmpty && outputRoot.nonEmpty && codeVersion.trim.nonEmpty,
      "input, output and code version are required"
    )
    require(
      partitions >= 1 && partitions <= MaximumPartitions,
      s"partitions must be between 1 and $MaximumPartitions"
    )
    require(bucket.matches("[a-z0-9][a-z0-9-]{1,61}[a-z0-9]"), "invalid export bucket")
    require(
      decisionPaths.forall(_.nonEmpty) && decisionPaths.distinct == decisionPaths,
      "decision paths must be distinct and nonempty"
    )

  final case class Result(
      outputPath: String,
      baseUri: String,
      runManifest: RunManifest,
      manifests: Vector[LoadManifest],
      counters: Map[String, Long]
  )

  def main(args: Array[String]): Unit =
    val required = Set(
      "--j09",
      "--output-root",
      "--bucket",
      "--start-year",
      "--end-year",
      "--partitions",
      "--code-version"
    )
    val allowed = required ++ Set("--decisions", "--master", "--event-log-dir")
    require(args.length % 2 == 0, "expected --option value pairs")
    val pairs = args.grouped(2).map(pair => pair(0) -> pair(1)).toVector
    val options = pairs.toMap
    require(
      options.size == pairs.size && required.subsetOf(options.keySet) &&
        options.keySet.subsetOf(allowed),
      "missing, repeated or unknown export option"
    )
    val spec = Spec(
      options("--j09"),
      options("--output-root"),
      options("--bucket"),
      GraphWindow(options("--start-year").toInt, options("--end-year").toInt),
      options("--partitions").toInt,
      options("--code-version"),
      options.get("--decisions").toVector.flatMap(_.split(",", -1))
    )
    val builder = SparkSession.builder().appName(Job)
    options.get("--master").foreach(builder.master)
    options.get("--event-log-dir").foreach { directory =>
      builder.config("spark.eventLog.enabled", "true").config("spark.eventLog.dir", directory)
    }
    val spark = builder.getOrCreate()
    try
      spark.sparkContext.setLogLevel("WARN")
      val result = run(spark, spec)
      println(s"EXPORT_PATH=${result.outputPath}")
      println(s"EXPORT_BASE_URI=${result.baseUri}")
      println(s"RUN_ID=${result.runManifest.runId}")
      result.counters.toVector.sorted.foreach((key, count) => println(s"$key=$count"))
    finally spark.stop()

  /** Run on a shared POSIX filesystem and publish the complete result by atomic rename. */
  def run(spark: SparkSession, spec: Spec): Result =
    val input =
      SparkInputs.read(spark.sparkContext, spec.j09Path, spec.decisionPaths, spec.partitions)
    val run = runManifest(input, spec)
    val window = s"window=${spec.window.startYear}-${spec.window.endYear}"
    val runPath = s"run_id=${run.runId.stripPrefix("run:")}"
    val parent = Path.of(spec.outputRoot).toAbsolutePath.normalize().resolve(runPath)
    val output = parent.resolve(window)
    val uri = s"s3://${spec.bucket}/spark/$runPath/$window"
    if Files.exists(output) then return readResult(output, uri, run)

    Files.createDirectories(parent)
    val staging = Files.createTempDirectory(parent, ".staging-")
    try
      val (loads, counts) = build(spark, spec, input, staging, uri, run)
      Files.writeString(staging.resolve(RunManifestFile), Wire.write(run) + "\n", UTF_8)
      Files.writeString(
        staging.resolve(LoadManifestsFile),
        loads.map(Wire.write(_)).mkString("", "\n", "\n"),
        UTF_8
      )
      Files.writeString(
        staging.resolve(CountersFile),
        ujson.write(
          ujson.Obj.from(counts.toVector.sorted.map((k, v) => k -> ujson.Num(v.toDouble)))
        ) + "\n",
        UTF_8
      )
      Files.createFile(staging.resolve("_SUCCESS"))
      Files.move(staging, output, StandardCopyOption.ATOMIC_MOVE)
      Result(output.toString, uri, run, loads, counts)
    finally
      if Files.exists(staging) then
        val tree = Files.walk(staging)
        try tree.iterator.asScala.toVector.reverse.foreach(Files.delete)
        finally tree.close()

  private def build(
      spark: SparkSession,
      spec: Spec,
      input: SparkInputs,
      staging: Path,
      uri: String,
      run: RunManifest
  ): (Vector[LoadManifest], Map[String, Long]) =
    val root = new HadoopPath(staging.toUri)
    val graph = CanonicalGraph.build(input, spec.window, run.runId, spec.partitions)
    val temporal = TemporalGraph.compute(graph, spec.window, run.runId, spec.partitions)
    val records = GraphRecords.compute(graph, temporal, run.runId, spec.partitions)
    val evidence =
      InitialEvidence.compute(graph, temporal, spec.window, run.runId, uri, spec.partitions)
    try
      val tables = ParquetTables.writeData(spark, root, graph, temporal, records, evidence)
      val loads = LoadArtifacts.write(
        spark,
        root,
        uri,
        run,
        graph,
        temporal,
        records,
        evidence,
        tables,
        spec.partitions,
        records.nodes.count() + records.edges.count()
      )
      ParquetTables.writeManifests(spark, root, loads)
      val parquetCounts = tables.map { table =>
        val prefix = s"$uri/$table/"
        table.stripPrefix("parquet/") ->
          loads.iterator.filter(_.artifactUri.startsWith(prefix)).map(_.recordCount).sum
      }.toMap
      val counts = parquetCounts ++ Map(
        "hadoop-authorship" -> graph.hadoopAuthorshipCount,
        "hadoop-teams" -> graph.hadoopTeamCount,
        "hadoop-pair-candidates" -> graph.hadoopPairCount,
        "integrity-violations" -> 0L,
        "load-manifests" -> loads.size.toLong
      )
      (loads, counts)
    finally
      evidence.unpersist()
      records.unpersist()
      temporal.unpersist()
      graph.unpersist()

  private def runManifest(input: SparkInputs, spec: Spec): RunManifest =
    val origins = input.externalDecisions
      .map(d => (d.provenance.runId, d.provenance.snapshotId))
      .distinct(spec.partitions)
      .take(MaximumDecisionOrigins + 1)
      .toVector
    require(origins.size <= MaximumDecisionOrigins, "too many decision run/snapshot origins")
    val snapshots = (input.manifest.inputSnapshotIds ++ origins.flatMap(_._2)).distinct.sorted
    val sources = (input.manifest.runId +: origins.map(_._1)).distinct.sorted
    val decisionParams = if input.decisionArtifacts.isEmpty then Map.empty[String, String]
    else
      val inventory = ujson.write(ujson.Arr.from(input.decisionArtifacts.map { artifact =>
        ujson.Obj("uri" -> artifact.uri, "sha256" -> artifact.sha256)
      }))
      Map("decisionArtifacts" -> inventory, "decisionSelectionHash" -> IdHash.textHash(inventory))
    val params = Map(
      "graphPolicy" -> SparkRecords.Policy,
      "acceptedIdentityPolicy" -> AcceptedIdentity.Policy,
      "decisionComponentMaxRounds" -> AcceptedIdentity.MaxRounds.toString,
      "communityPolicy" -> InitialEvidence.CommunityPolicy,
      "pathPolicy" -> InitialEvidence.PathPolicy,
      "semanticPolicy" -> InitialEvidence.SemanticPolicy,
      "windowStartYear" -> spec.window.startYear.toString,
      "windowEndYear" -> spec.window.endYear.toString,
      "bucket" -> spec.bucket,
      "partitions" -> spec.partitions.toString
    ) ++ decisionParams
    val digest = IdHash.textHash(
      ujson.write(ujson.Obj.from(params.toVector.sorted.map((k, v) => k -> ujson.Str(v))))
    )
    val id = StableIds.runId(Job, spec.codeVersion, 1, digest, 1, snapshots, sources, params)
    SparkRecords.checked(
      RunManifest(id, Job, spec.codeVersion, 1, digest, 1, snapshots, sources, params)
    )

  private def readResult(output: Path, uri: String, expected: RunManifest): Result =
    require(Files.isRegularFile(output.resolve("_SUCCESS")), s"incomplete export at $output")
    val actual = SparkRecords.decode[RunManifest](Files.readString(output.resolve(RunManifestFile)))
    require(actual == expected, s"conflicting prior export at $output")
    val loads = Files
      .readAllLines(output.resolve(LoadManifestsFile), UTF_8)
      .asScala
      .toVector
      .map(SparkRecords.decode[LoadManifest])
    require(
      loads.forall(m => m.runId == actual.runId && m.artifactUri.startsWith(uri + "/")),
      s"prior load manifests disagree with the run at $output"
    )
    val counts = ujson
      .read(Files.readString(output.resolve(CountersFile)))
      .obj
      .toMap
      .map((k, value) => k -> value.num.toLong)
    Result(output.toString, uri, actual, loads, counts)
