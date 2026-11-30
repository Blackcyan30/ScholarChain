package scholarchain.spark

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, StandardCopyOption}
import java.util.UUID
import scala.jdk.CollectionConverters.*

import org.apache.hadoop.fs.{Path as HadoopPath}
import org.apache.hadoop.fs.permission.FsPermission
import org.apache.hadoop.util.VersionInfo
import org.apache.spark.HashPartitioner
import org.apache.spark.sql.SparkSession

import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.{LoadManifest, RunManifest}
import scholarchain.core.wire.Wire

object SparkExportMain:
  private val Job = "S01-temporal-collaboration-export"
  // Bump when the exported artifact format changes so sealed output keeps its identity.
  private val ExportFormatVersion = "4"
  private val MaximumPartitions = 128
  private val MaximumDecisionOrigins = 64
  private val MaximumPathPairs = 16
  private val MaximumPathHops = 32
  private val MaximumPathVisited = 10000000L
  private val MaximumRounds = 4096
  private val RunManifestFile = "_run-manifest.json"
  private val LoadManifestsFile = CloudExportPublication.LoadManifestsFile
  private val CountersFile = "_counters.json"
  private val MetadataFiles = Set(RunManifestFile, LoadManifestsFile, CountersFile)

  final case class Spec(
      j09Path: String,
      outputRoot: String,
      bucket: String,
      window: GraphWindow,
      partitions: Int,
      codeVersion: String,
      decisionPaths: Vector[String] = Vector.empty,
      pathPairs: Vector[(String, String)] = Vector.empty,
      pathMaxHops: Int = 8,
      pathMaxVisited: Long = 1000000L,
      comparisonWindow: Option[GraphWindow] = None,
      componentMaxRounds: Int = 128,
      coreMaxRounds: Int = 128,
      publishRoot: Option[String] = None,
      j09ManifestSha256: Option[String] = None,
      inputInventory: Option[String] = None,
      inputInventorySha256: Option[String] = None,
      maxInputBytes: Long = CloudInputStaging.Limits.CeilingBytes,
      maxInputObjects: Int = CloudInputStaging.Limits.CeilingObjects,
      maxVectorDocuments: Option[Int] = None
  ):
    private[spark] val inputLimits = CloudInputStaging.Limits(maxInputBytes, maxInputObjects)
    require(
      j09Path.nonEmpty && outputRoot.nonEmpty && codeVersion.trim.nonEmpty,
      "input, output and code version are required"
    )
    require(
      partitions >= 1 && partitions <= MaximumPartitions,
      s"partitions must be between 1 and $MaximumPartitions"
    )
    require(bucket.matches("[a-z0-9][a-z0-9-]{1,61}[a-z0-9]"), "invalid export bucket")
    require(j09ManifestSha256.forall(_.matches("[0-9a-f]{64}")), "invalid J09 manifest SHA-256")
    require(
      inputInventorySha256.forall(_.matches("[0-9a-f]{64}")),
      "invalid cloud input inventory SHA-256"
    )
    require(
      publishRoot.isDefined == inputInventory.isDefined && inputInventory.isDefined ==
        inputInventorySha256.isDefined,
      "cloud publication requires an input inventory URI and SHA-256"
    )
    publishRoot.foreach { uri =>
      require(
        uri.matches(s"s3://$bucket/pipeline-work/[a-z0-9][a-z0-9-]{0,47}/spark/?"),
        "cloud publication must use the bucket's pipeline-work workflow Spark prefix"
      )
      val stage = new HadoopPath(outputRoot).toUri
      require(stage.getScheme == "hdfs" && stage.getPath.startsWith("/"), "use HDFS staging")
      require(
        j09ManifestSha256.nonEmpty,
        "cloud publication requires the pinned J09 manifest SHA-256"
      )
    }
    require(
      publishRoot.isDefined ||
        (maxInputBytes == CloudInputStaging.Limits.CeilingBytes &&
          maxInputObjects == CloudInputStaging.Limits.CeilingObjects),
      CloudBoundsOnly
    )
    require(
      decisionPaths.forall(_.nonEmpty) && decisionPaths.distinct == decisionPaths,
      "decision paths must be distinct and nonempty"
    )
    require(
      pathPairs.size <= MaximumPathPairs &&
        pathPairs.forall((a, b) =>
          a != b && StableIds.isResearcherId(a) && StableIds.isResearcherId(b)
        ),
      s"path pairs must have distinct researcher IDs and number at most $MaximumPathPairs"
    )
    private[spark] val canonicalPathPairs = pathPairs.map(StableIds.canonicalPair).sorted
    require(canonicalPathPairs.distinct == canonicalPathPairs, "path pairs must be unique")
    require(
      pathMaxHops >= 1 && pathMaxHops <= MaximumPathHops,
      s"path hop limit must be 1-$MaximumPathHops"
    )
    require(
      pathMaxVisited >= 2 && pathMaxVisited <= MaximumPathVisited,
      s"path visited limit must be 2-$MaximumPathVisited"
    )
    require(
      componentMaxRounds >= 1 && componentMaxRounds <= MaximumRounds &&
        coreMaxRounds >= 1 && coreMaxRounds <= MaximumRounds,
      s"component and k-core round limits must be 1-$MaximumRounds"
    )
    require(maxVectorDocuments.forall(_ >= 1), "vector document cap must be at least 1")

  final case class Result(
      outputPath: String,
      baseUri: String,
      runManifest: RunManifest,
      manifests: Vector[LoadManifest],
      counters: Map[String, Long]
  ):
    def largestComponentFraction: Double =
      val researchers = counters("researcher-metrics")
      if researchers == 0L then 0.0
      else counters("largest-component-size").toDouble / researchers

  private val CloudBoundsOnly =
    "--max-input-bytes and --max-input-objects apply only to cloud publication (--publish-root)"

  /** Whole-number option value, or a usage error naming the option. */
  private def number[A](options: Map[String, String], name: String, what: String)(
      read: String => Option[A]
  ): Option[A] =
    options.get(name).map { text =>
      read(text).getOrElse(
        throw IllegalArgumentException(s"$name must be a whole number of $what, got '$text'")
      )
    }

  private[spark] def parse(args: Array[String]): (Spec, Map[String, String]) =
    val required = Set(
      "--j09",
      "--output-root",
      "--bucket",
      "--start-year",
      "--end-year",
      "--partitions",
      "--code-version"
    )
    val allowed = required ++ Set(
      "--decisions",
      "--master",
      "--event-log-dir",
      "--path-pairs",
      "--path-max-hops",
      "--path-max-visited",
      "--comparison-start-year",
      "--comparison-end-year",
      "--component-max-rounds",
      "--core-max-rounds",
      "--publish-root",
      "--j09-manifest-sha256",
      "--input-inventory",
      "--input-inventory-sha256",
      "--max-input-bytes",
      "--max-input-objects",
      "--max-vector-documents"
    )
    require(args.length % 2 == 0, "expected --option value pairs")
    val pairs = args.grouped(2).map(pair => pair(0) -> pair(1)).toVector
    val options = pairs.toMap
    require(
      options.size == pairs.size && required.subsetOf(options.keySet) &&
        options.keySet.subsetOf(allowed),
      "missing, repeated or unknown export option"
    )
    require(
      options.contains("--publish-root") ||
        !(options.contains("--max-input-bytes") || options.contains("--max-input-objects")),
      CloudBoundsOnly
    )
    val comparisonStart = options.get("--comparison-start-year")
    val comparisonEnd = options.get("--comparison-end-year")
    require(
      comparisonStart.isDefined == comparisonEnd.isDefined,
      "comparison window needs both inclusive years"
    )
    val pathPairs = options.get("--path-pairs").toVector.flatMap(_.split(";", -1)).map { pair =>
      pair.split(",", -1).toVector match
        case Vector(a, b) => a -> b
        case _            =>
          throw IllegalArgumentException(
            "path pairs must be delimited by semicolons, with comma-separated endpoints"
          )
    }
    val spec = Spec(
      options("--j09"),
      options("--output-root"),
      options("--bucket"),
      GraphWindow(options("--start-year").toInt, options("--end-year").toInt),
      options("--partitions").toInt,
      options("--code-version"),
      options.get("--decisions").toVector.flatMap(_.split(",", -1)),
      pathPairs = pathPairs,
      pathMaxHops = options.get("--path-max-hops").fold(8)(_.toInt),
      pathMaxVisited = options.get("--path-max-visited").fold(1000000L)(_.toLong),
      comparisonWindow =
        comparisonStart.zip(comparisonEnd).map((a, b) => GraphWindow(a.toInt, b.toInt)),
      componentMaxRounds = options.get("--component-max-rounds").fold(128)(_.toInt),
      coreMaxRounds = options.get("--core-max-rounds").fold(128)(_.toInt),
      publishRoot = options.get("--publish-root"),
      j09ManifestSha256 = options.get("--j09-manifest-sha256"),
      inputInventory = options.get("--input-inventory"),
      inputInventorySha256 = options.get("--input-inventory-sha256"),
      maxInputBytes = number(options, "--max-input-bytes", "bytes")(_.toLongOption)
        .getOrElse(CloudInputStaging.Limits.CeilingBytes),
      maxInputObjects = number(options, "--max-input-objects", "objects")(_.toIntOption)
        .getOrElse(CloudInputStaging.Limits.CeilingObjects),
      maxVectorDocuments = number(options, "--max-vector-documents", "documents")(_.toIntOption)
    )
    (spec, options)

  def main(args: Array[String]): Unit =
    val (spec, options) = parse(args)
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
      println(s"largest-component-fraction=${result.largestComponentFraction}")
    finally spark.stop()

  def run(spark: SparkSession, spec: Spec): Result =
    spec.publishRoot match
      case Some(uri) =>
        val inputs = Vector(spec.j09Path, spec.inputInventory.get) ++ spec.decisionPaths
        require(inputs.forall(_.startsWith("s3://")), "cloud publication requires S3 input URIs")
        runCloud(spark, spec, new HadoopPath(spec.outputRoot), new HadoopPath(uri))
      case None => runLocal(spark, spec)

  private def readInput(spark: SparkSession, spec: Spec): SparkInputs =
    SparkInputs.read(
      spark.sparkContext,
      spec.j09Path,
      spec.decisionPaths,
      spec.partitions,
      spec.j09ManifestSha256
    )

  private def windowPath(spec: Spec): String =
    s"window=${spec.window.startYear}-${spec.window.endYear}"

  private def runPath(run: RunManifest): String = s"run_id=${run.runId.stripPrefix("run:")}"

  /** Publish the complete local output by atomic rename on a shared POSIX filesystem. */
  private def runLocal(spark: SparkSession, spec: Spec): Result =
    val input = readInput(spark, spec)
    val run = runManifest(input, spec)
    val parent = Path.of(spec.outputRoot).toAbsolutePath.normalize().resolve(runPath(run))
    val output = parent.resolve(windowPath(spec))
    val uri = s"s3://${spec.bucket}/spark/${runPath(run)}/${windowPath(spec)}"
    if Files.exists(output) then
      require(Files.isRegularFile(output.resolve("_SUCCESS")), s"incomplete export at $output")
      return readResult(output.toString, uri, run, name => Files.readString(output.resolve(name)))

    Files.createDirectories(parent)
    val staging = Files.createTempDirectory(parent, ".staging-")
    try
      val (loads, counts) = build(spark, spec, input, new HadoopPath(staging.toUri), uri, run)
      metadata(run, loads, counts).foreach { (name, content) =>
        Files.writeString(staging.resolve(name), content, UTF_8)
      }
      Files.createFile(staging.resolve("_SUCCESS"))
      Files.move(staging, output, StandardCopyOption.ATOMIC_MOVE)
      Result(output.toString, uri, run, loads, counts)
    finally
      if Files.exists(staging) then
        val tree = Files.walk(staging)
        try tree.iterator.asScala.toVector.reverse.foreach(Files.delete)
        finally tree.close()

  private[spark] def runCloud(
      spark: SparkSession,
      spec: Spec,
      stagingRoot: HadoopPath,
      outputRoot: HadoopPath
  ): Result =
    val conf = spark.sparkContext.hadoopConfiguration
    val staging = new HadoopPath(stagingRoot, s".staging-${UUID.randomUUID()}")
    val stagingFs = staging.getFileSystem(conf)
    require(
      stagingFs.mkdirs(staging, new FsPermission("700")),
      s"cannot initialize Spark staging at $staging"
    )
    try
      val qualified = stagingFs.makeQualified(staging)
      val verified = CloudInputStaging.stage(
        conf,
        new HadoopPath(qualified, "inputs"),
        spec.j09Path,
        spec.decisionPaths,
        spec.j09ManifestSha256.get,
        spec.inputInventory.get,
        spec.inputInventorySha256.get,
        spec.inputLimits
      )
      val input = SparkInputs.read(
        spark.sparkContext,
        verified.j09.toString,
        Vector.empty,
        spec.partitions,
        spec.j09ManifestSha256,
        Some(verified.decisions)
      )
      val runtimeVersions = Map(
        "sparkVersion" -> spark.version,
        "scalaVersion" -> scala.util.Properties.versionNumberString,
        "javaVersion" -> System.getProperty("java.version"),
        "hadoopVersion" -> VersionInfo.getVersion
      )
      val run = runManifest(input, spec, runtimeVersions)
      val suffix = s"${runPath(run)}/${windowPath(spec)}"
      val output = new HadoopPath(outputRoot, suffix)
      val uri = s"${spec.publishRoot.get.stripSuffix("/")}/$suffix"
      val outputFs = output.getFileSystem(conf)
      val publisher = CloudExportPublication
      if outputFs.exists(output) then
        publisher.verify(outputFs, output, MetadataFiles, uri)
        return readResult(
          output.toString,
          uri,
          run,
          name => publisher.readText(outputFs, new HadoopPath(output, name))
        )

      val exportStage = new HadoopPath(qualified, "export")
      val (loads, counts) = build(spark, spec, input, exportStage, uri, run)
      metadata(run, loads, counts).foreach { (name, content) =>
        publisher.writeText(stagingFs, new HadoopPath(exportStage, name), content)
      }
      publisher.publish(stagingFs, exportStage, outputFs, output, MetadataFiles, uri)
      Result(output.toString, uri, run, loads, counts)
    finally stagingFs.delete(staging, true)

  private def metadata(
      run: RunManifest,
      loads: Vector[LoadManifest],
      counts: Map[String, Long]
  ): Vector[(String, String)] = Vector(
    RunManifestFile -> (Wire.write(run) + "\n"),
    LoadManifestsFile -> loads.map(Wire.write(_)).mkString("", "\n", "\n"),
    CountersFile -> (ujson.write(
      ujson.Obj.from(counts.toVector.sorted.map((k, v) => k -> ujson.Num(v.toDouble)))
    ) + "\n")
  )

  private def build(
      spark: SparkSession,
      spec: Spec,
      input: SparkInputs,
      root: HadoopPath,
      uri: String,
      run: RunManifest
  ): (Vector[LoadManifest], Map[String, Long]) =
    val hash = new HashPartitioner(spec.partitions)
    withWindow(input, spec.window, run.runId, spec, hash) { baseline =>
      val selected = SelectedPaths.compute(
        baseline.topology,
        spec.canonicalPathPairs,
        spec.pathMaxHops,
        spec.pathMaxVisited,
        spec.window,
        run.runId,
        uri,
        hash
      )
      val records =
        GraphRecords.compute(baseline.graph, baseline.temporal, run.runId, spec.partitions)
      val evidence = InitialEvidence.compute(
        baseline.graph,
        baseline.temporal,
        baseline.community,
        baseline.analytics,
        selected,
        spec.window,
        run.runId,
        uri,
        hash
      )
      try
        val vectors = spec.maxVectorDocuments.map(
          VectorSelection.select(evidence.documents, _, spec.partitions)
        )
        // A cap narrows every semantic output together: vector lines, texts and Parquet rows.
        val exported = vectors.fold(evidence)(v => evidence.copy(documents = v.documents))
        def write(
            comparisons: Option[org.apache.spark.rdd.RDD[TemporalComparison]]
        ): Vector[String] =
          ParquetTables.writeData(
            spark,
            root,
            baseline.graph,
            baseline.temporal,
            records,
            exported,
            baseline.analytics,
            selected,
            comparisons
          )
        val tables = spec.comparisonWindow match
          case None         => write(None)
          case Some(window) =>
            withWindow(input, window, run.runId, spec, hash) { comparison =>
              write(
                Some(
                  TemporalComparison.compute(
                    baseline.analytics,
                    comparison.analytics,
                    spec.window,
                    window,
                    run.runId,
                    hash
                  )
                )
              )
            }
        val loads = LoadArtifacts.write(
          spark,
          root,
          uri,
          run,
          baseline.graph,
          baseline.temporal,
          records,
          baseline.analytics.states.values.map(_.metrics),
          exported,
          tables,
          spec.partitions,
          records.nodes.count() + records.edges.count()
        )
        val parquetCounts = tables.map { table =>
          val prefix = s"$uri/$table/"
          table.stripPrefix("parquet/") ->
            loads.iterator.filter(_.artifactUri.startsWith(prefix)).map(_.recordCount).sum
        }.toMap
        val (members, singletons, largest) = baseline.analytics.componentSizes.values
          .map { item =>
            (item.memberCount, if item.memberCount == 1L then 1L else 0L, item.memberCount)
          }
          .fold((0L, 0L, 0L)) {
            case ((membersA, singletonsA, largestA), (membersB, singletonsB, largestB)) =>
              (membersA + membersB, singletonsA + singletonsB, largestA.max(largestB))
          }
        val membershipTables = Vector(
          "collaboration-metrics",
          "researcher-metrics",
          "components",
          "bridges",
          "k-core",
          "community-memberships"
        )
        require(
          membershipTables.forall(parquetCounts(_) == members),
          "researcher table counts disagree"
        )
        val runtimeMetricPrefix = s"$uri/${LoadArtifacts.RuntimeMetricsDirectory}/part-"
        val runtimeMetrics = loads.filter(_.artifactUri.startsWith(runtimeMetricPrefix))
        val runtimeMetricCount = runtimeMetrics.iterator.map(_.recordCount).sum
        require(
          runtimeMetrics.nonEmpty && runtimeMetricCount == members,
          "runtime researcher metric count disagrees"
        )
        require(
          parquetCounts("path-queries") == selected.queries.size.toLong,
          "path query count disagrees"
        )
        val semanticDocuments = parquetCounts("semantic-documents")
        val vectorLines = loads.iterator
          .filter(_.destination == "S3_VECTORS")
          .map(_.recordCount)
          .sum
        require(
          vectorLines == semanticDocuments && vectors.forall(_.kept == semanticDocuments),
          "vector job count disagrees with the semantic documents or the vector cap"
        )
        ParquetTables.writeManifests(spark, root, loads)
        val counts = parquetCounts ++ Map(
          "hadoop-authorship" -> baseline.graph.hadoopAuthorshipCount,
          "hadoop-teams" -> baseline.graph.hadoopTeamCount,
          "hadoop-pair-candidates" -> baseline.graph.hadoopPairCount,
          "component-rounds" -> baseline.topology.componentRounds.toLong,
          "core-rounds" -> baseline.topology.coreRounds.toLong,
          "singleton-researchers" -> singletons,
          "largest-component-size" -> largest,
          "path-queries-found" -> selected.evidence.size.toLong,
          "path-queries-disconnected" -> selected.queries.count(_.status == "DISCONNECTED").toLong,
          "integrity-violations" -> 0L,
          "runtime-metrics" -> runtimeMetricCount,
          "load-manifests" -> loads.size.toLong
        ) ++ vectors.fold(Map.empty[String, Long])(_.counters)
        (loads, counts)
      finally
        evidence.unpersist()
        records.unpersist()
    }

  private final case class WindowState(
      graph: CanonicalGraph,
      temporal: TemporalGraph,
      topology: CoauthorTopology,
      community: CommunityAnalysis,
      analytics: ResearcherAnalytics
  )

  private def withWindow[A](
      input: SparkInputs,
      window: GraphWindow,
      runId: String,
      spec: Spec,
      hash: HashPartitioner
  )(use: WindowState => A): A =
    val graph = CanonicalGraph.build(input, window, runId, spec.partitions)
    val temporal = TemporalGraph.compute(graph, window, runId, spec.partitions)
    val community = CommunityAnalysis.compute(temporal, window, runId, hash)
    try
      val topology = CoauthorTopology.compute(
        temporal,
        hash,
        spec.componentMaxRounds,
        spec.coreMaxRounds
      )
      try
        val analytics =
          ResearcherAnalytics.compute(temporal, topology, community, window, runId, hash)
        try use(WindowState(graph, temporal, topology, community, analytics))
        finally analytics.unpersist()
      finally topology.unpersist()
    finally
      community.unpersist()
      temporal.unpersist()
      graph.unpersist()

  private def runManifest(
      input: SparkInputs,
      spec: Spec,
      runtimeVersions: Map[String, String] = Map.empty
  ): RunManifest =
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
    val comparisonParams = spec.comparisonWindow.toVector.flatMap(w =>
      Vector(
        "comparisonWindowStartYear" -> w.startYear.toString,
        "comparisonWindowEndYear" -> w.endYear.toString
      )
    )
    val params = Map(
      "exportFormatVersion" -> ExportFormatVersion,
      "graphPolicy" -> SparkRecords.Policy,
      "acceptedIdentityPolicy" -> AcceptedIdentity.Policy,
      "decisionComponentMaxRounds" -> AcceptedIdentity.MaxRounds.toString,
      "communityPolicy" -> CommunityAnalysis.Policy,
      "pathPolicy" -> InitialEvidence.PathPolicy,
      "directPathSelectionPolicy" -> InitialEvidence.DirectPathSelectionPolicy,
      "selectedPathPolicy" -> SelectedPaths.Policy,
      "componentPolicy" -> CoauthorTopology.ComponentPolicy,
      "corePolicy" -> CoauthorTopology.CorePolicy,
      "bridgePolicy" -> ResearcherAnalytics.BridgePolicy,
      "researcherMetricsPolicy" -> ResearcherAnalytics.Policy,
      "temporalComparisonPolicy" -> TemporalComparison.Policy,
      "componentMaxRounds" -> spec.componentMaxRounds.toString,
      "coreMaxRounds" -> spec.coreMaxRounds.toString,
      "pathMaxHops" -> spec.pathMaxHops.toString,
      "pathMaxVisited" -> spec.pathMaxVisited.toString,
      "selectedPathPairs" -> spec.canonicalPathPairs.map((a, b) => s"$a,$b").mkString(";"),
      "checkpointMode" -> "executor-local-every-round",
      "semanticPolicy" -> InitialEvidence.SemanticPolicy,
      "windowStartYear" -> spec.window.startYear.toString,
      "windowEndYear" -> spec.window.endYear.toString,
      "bucket" -> spec.bucket,
      "partitions" -> spec.partitions.toString
    ) ++ comparisonParams ++ decisionParams ++
      spec.publishRoot.map(root => "publishRoot" -> root.stripSuffix("/")) ++
      spec.j09ManifestSha256.map("j09ManifestSha256" -> _) ++
      spec.inputInventory.map("inputInventory" -> _) ++
      spec.inputInventorySha256.map("inputInventorySha256" -> _) ++
      spec.publishRoot.toVector.flatMap(_ =>
        Vector(
          "maxInputBytes" -> spec.maxInputBytes.toString,
          "maxInputObjects" -> spec.maxInputObjects.toString
        )
      ) ++ spec.maxVectorDocuments.toVector.flatMap(VectorSelection.parameters) ++
      runtimeVersions
    val digest = IdHash.textHash(
      ujson.write(ujson.Obj.from(params.toVector.sorted.map((k, v) => k -> ujson.Str(v))))
    )
    val id = StableIds.runId(Job, spec.codeVersion, 1, digest, 1, snapshots, sources, params)
    SparkRecords.checked(
      RunManifest(id, Job, spec.codeVersion, 1, digest, 1, snapshots, sources, params)
    )

  private def readResult(
      output: String,
      uri: String,
      expected: RunManifest,
      read: String => String
  ): Result =
    val actual = SparkRecords.decode[RunManifest](read(RunManifestFile))
    require(actual == expected, s"conflicting prior export at $output")
    val loads = read(LoadManifestsFile).linesIterator.toVector
      .map(SparkRecords.decode[LoadManifest])
    require(
      loads.forall(m => m.runId == actual.runId && m.artifactUri.startsWith(uri + "/")),
      s"prior load manifests disagree with the run at $output"
    )
    val counts = ujson
      .read(read(CountersFile))
      .obj
      .toMap
      .map((k, value) => k -> value.num.toLong)
    Result(output, uri, actual, loads, counts)
