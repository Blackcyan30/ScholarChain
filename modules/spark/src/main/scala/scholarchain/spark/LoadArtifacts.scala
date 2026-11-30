package scholarchain.spark

import java.io.{BufferedInputStream, InputStream}
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.{ArrayDeque, Arrays, HexFormat}
import java.util.concurrent.{Callable, ExecutionException, Executors, Future}

import org.apache.hadoop.fs.{FSDataOutputStream, FileSystem, Path}
import org.apache.hadoop.io.{NullWritable, Text}
import org.apache.hadoop.mapreduce.{RecordWriter, TaskAttemptContext}
import org.apache.hadoop.mapreduce.lib.output.FileOutputFormat
import org.apache.parquet.hadoop.ParquetFileReader
import org.apache.parquet.hadoop.util.HadoopInputFile
import org.apache.spark.HashPartitioner
import org.apache.spark.rdd.RDD
import org.apache.spark.sql.SparkSession
import org.apache.spark.util.SerializableConfiguration

import scholarchain.core.ids.ExportHashFields
import scholarchain.core.model.*
import scholarchain.core.wire.{StrictJson, Wire}

/** The Hadoop committer publishes each executor's immutable, exact UTF-8 document bytes.
  *
  * One HDFS file is created per record and each create-write-close costs a round trip to the name
  * node and data node, so a task writes its files from `scholarchain.export.text-writers` threads
  * (default `ExportTextOutputFormat.DefaultWriters`). Output files and bytes do not depend on that
  * setting.
  */
final class ExportTextOutputFormat extends FileOutputFormat[Text, Text]:
  override def getRecordWriter(context: TaskAttemptContext): RecordWriter[Text, Text] =
    val directory = getDefaultWorkFile(context, "").getParent
    val fs = directory.getFileSystem(context.getConfiguration)
    val writers = context.getConfiguration
      .getInt(ExportTextOutputFormat.WritersKey, ExportTextOutputFormat.DefaultWriters)
    new ConcurrentTextWriter(fs, directory, writers)

object ExportTextOutputFormat:
  val WritersKey = "scholarchain.export.text-writers"
  val DefaultWriters = 32

/** Writes each text file on a bounded pool; `close` waits for every file and rethrows a failure. */
private[spark] final class ConcurrentTextWriter(fs: FileSystem, directory: Path, writers: Int)
    extends RecordWriter[Text, Text]:
  require(writers >= 1, "text writer threads must be at least 1")
  private val pool = Executors.newFixedThreadPool(
    writers,
    (task: Runnable) =>
      val thread = new Thread(task, "export-text-writer")
      thread.setDaemon(true)
      thread
  )
  private val pending = new ArrayDeque[Future[Unit]]()
  // Bounds the buffered document bytes to a small multiple of the pool size.
  private val window = writers * 4

  private def await(file: Future[Unit]): Unit =
    try file.get()
    catch
      case failure: ExecutionException =>
        pool.shutdownNow()
        pending.clear()
        throw failure.getCause
      case failure: Throwable =>
        pool.shutdownNow()
        pending.clear()
        throw failure

  override def write(name: Text, text: Text): Unit =
    require(name.toString.matches("[a-z]+-[0-9a-f]{32}"), "invalid text output name")
    val file = new Path(directory, s"$name.txt")
    // Hadoop reuses the Text instance, so the asynchronous write needs its own bytes.
    val bytes = Arrays.copyOfRange(text.getBytes, 0, text.getLength)
    pending.add(pool.submit(new Callable[Unit]:
      override def call(): Unit =
        val stream = fs.create(file, false)
        try stream.write(bytes, 0, bytes.length)
        finally stream.close()))
    while pending.size >= window do await(pending.poll())

  override def close(context: TaskAttemptContext): Unit =
    try while !pending.isEmpty do await(pending.poll())
    finally pool.shutdownNow()

/** Commit the numbered NDJSON chunks with their parent Hadoop task attempt. */
final class BoundedVectorShardOutputFormat extends FileOutputFormat[NullWritable, Text]:
  override def getRecordWriter(context: TaskAttemptContext): RecordWriter[NullWritable, Text] =
    val part = getDefaultWorkFile(context, "")
    val fs = part.getFileSystem(context.getConfiguration)
    new RecordWriter[NullWritable, Text]:
      private val maxRows = 1024
      private val maxBytes = 8L * 1024 * 1024
      private var nextChunk = 0L
      private var rows = 0
      private var bytes = 0L
      private var stream = Option.empty[FSDataOutputStream]

      private def closeChunk(): Unit =
        val current = stream
        stream = None
        current.foreach(_.close())

      override def write(key: NullWritable, line: Text): Unit =
        val lineBytes = line.getLength.toLong + 1L
        require(lineBytes <= maxBytes, s"single vector job exceeds $maxBytes UTF-8 bytes")
        if stream.isEmpty || rows == maxRows || bytes + lineBytes > maxBytes then
          closeChunk()
          stream = Some(fs.create(part.suffix(f"-$nextChunk%08d"), false))
          nextChunk += 1L
          rows = 0
          bytes = 0L
        val output = stream.get
        output.write(line.getBytes, 0, line.getLength)
        output.write('\n')
        rows += 1
        bytes += lineBytes

      override def close(context: TaskAttemptContext): Unit = closeChunk()

private[spark] object LoadArtifacts extends Serializable:
  import SparkRecords.{checked, provenance}

  val RuntimeMetricsDirectory = "replay/runtime-metrics"
  private val diagnosticGraph = "replay/graph"
  private val vectorJobs = "replay/vector-jobs"
  private val dynamo = "replay/dynamodb"
  private val neptune = "replay/neptune"
  private val neptuneIndex = "replay/neptune-files.ndjson"

  private val provenanceFields =
    Vector("policyVersion", "promptVersion", "runId", "snapshotId", "sourceRecordIds", "sourceType")
  private val vertexProperties = Vector("identityStatus", "year", GraphRecords.GraphRunIdProperty)
  private val edgeProperties = Vector(
    "coauthorEdgeId",
    "firstCollaborationYear",
    "influenceWeight",
    "jointPublicationCount",
    "lastCollaborationYear",
    "matchConfidence",
    "mentionId",
    "position",
    "windowEndYear",
    "windowStartYear"
  )
  private val dataTypes = Map(
    "firstCollaborationYear" -> "Int",
    "jointPublicationCount" -> "Long",
    "lastCollaborationYear" -> "Int",
    "windowEndYear" -> "Int",
    "windowStartYear" -> "Int"
  )

  def textFileName(id: String): String = id.replace(':', '-')

  private def quote(value: String): String =
    require(ExportHashFields.valid(value), "invalid Neptune CSV value")
    "\"" + value.replace("\"", "\"\"") + "\""

  private def withHeaders(rows: RDD[String], header: String): RDD[String] =
    rows.mapPartitions(values => Iterator.single(header) ++ values)

  private def csvProvenance(p: Provenance): Map[String, String] =
    Map(
      "runId" -> p.runId,
      "sourceRecordIds" -> StrictJson.write(p.sourceRecordIds),
      "sourceType" -> p.sourceType.wire
    ) ++ p.snapshotId.map("snapshotId" -> _) ++
      p.policyVersion.map("policyVersion" -> _) ++ p.promptVersion.map("promptVersion" -> _)

  private def writeCsv(root: Path, fs: FileSystem, graph: GraphRecords): Unit =
    val vertexColumns = provenanceFields ++ vertexProperties
    val edgeColumns = provenanceFields ++ edgeProperties
    val vertexHeader = Vector("~id", "~label", "displayName:String(single)") ++
      vertexColumns.map(p => s"$p:String(single)")
    val edgeHeader = Vector("~id", "~from", "~to", "~label") ++
      edgeColumns.map(p => s"$p:${dataTypes.getOrElse(p, "String")}")
    val nodes = graph.nodes.values.map { n =>
      val values = csvProvenance(n.provenance) ++ n.properties
      (Vector(n.nodeId, n.nodeClass.wire, n.label) ++ vertexColumns.map(values.getOrElse(_, "")))
        .map(quote)
        .mkString(",")
    }
    val edges = graph.edges.values.map { e =>
      val values = csvProvenance(e.provenance) ++ e.properties
      (Vector(e.edgeId, e.fromId, e.toId, e.edgeType.wire) ++ edgeColumns.map(
        values.getOrElse(_, "")
      ))
        .map(quote)
        .mkString(",")
    }
    for (kind, rows, header) <- Vector(
        ("vertices", nodes, vertexHeader),
        ("edges", edges, edgeHeader)
      )
    do
      val staging = new Path(root, s"replay/$kind")
      withHeaders(rows, header.mkString(",")).saveAsTextFile(staging.toString)
      val target = new Path(root, neptune)
      fs.mkdirs(target)
      parts(fs, staging).foreach { file =>
        val output = new Path(target, s"$kind-${file.getName}.csv")
        require(fs.rename(file, output), s"failed to publish $output")
      }
      fs.delete(staging, true)

  private final case class Artifact(destination: String, key: String, format: String)
  private final case class Inspected(artifact: Artifact, hash: String, rows: Long)

  def write(
      spark: SparkSession,
      root: Path,
      baseUri: String,
      manifest: RunManifest,
      canonical: CanonicalGraph,
      temporal: TemporalGraph,
      graph: GraphRecords,
      researcherMetrics: RDD[ResearcherMetrics],
      evidence: InitialEvidence,
      tables: Vector[String],
      partitions: Int,
      graphRecordCount: Long
  ): Vector[LoadManifest] =
    val sc = spark.sparkContext
    val fs = root.getFileSystem(sc.hadoopConfiguration)
    def save(rows: RDD[String], directory: String): Unit =
      rows.coalesce(partitions).saveAsTextFile(new Path(root, directory).toString)

    save(
      sc.union(
        Seq(
          graph.nodes.values.map(Wire.write(_)),
          graph.edges.values.map(Wire.write(_)),
          temporal.pairs.values.map(row => Wire.write(row.edge)),
          canonical.works.values.map(Wire.write(_))
        )
      ),
      diagnosticGraph
    )
    save(researcherMetrics.map(Wire.write(_)), RuntimeMetricsDirectory)
    evidence.documents
      .map(row => row.document.documentId -> row.document)
      .repartitionAndSortWithinPartitions(new HashPartitioner(partitions))
      .values
      .map(doc => NullWritable.get() -> new Text(Wire.write(doc)))
      .saveAsNewAPIHadoopFile(
        new Path(root, vectorJobs).toString,
        classOf[NullWritable],
        classOf[Text],
        classOf[BoundedVectorShardOutputFormat]
      )
    save(
      sc.union(
        Seq(
          evidence.memberships.map(Wire.write(_)),
          evidence.sizes.map(Wire.write(_)),
          evidence.crossEdges.values.map(Wire.write(_)),
          evidence.paths.map(Wire.write(_))
        )
      ),
      dynamo
    )

    def text(rows: RDD[(String, String)], directory: String): Unit =
      rows
        .map { (id, content) => new Text(textFileName(id)) -> new Text(content) }
        .saveAsNewAPIHadoopFile(
          new Path(root, directory).toString,
          classOf[Text],
          classOf[Text],
          classOf[ExportTextOutputFormat]
        )
    text(evidence.documents.map(row => row.document.documentId -> row.text), "texts")
    text(
      evidence.pathSupport.map(edge => edge.edgeId -> Wire.write(edge)),
      "replay/coauthor-support"
    )
    evidence.multiHopSupport.foreach(text(_, "replay/path-support"))
    writeCsv(root, fs, graph)

    def files(destination: String, directory: String, format: String): Vector[Artifact] =
      parts(fs, new Path(root, directory)).map(f =>
        Artifact(destination, s"$directory/${f.getName}", format)
      )
    val data = tables.flatMap(t => files("S3", t, "parquet")) ++
      files("S3", diagnosticGraph, "ndjson") ++ files("S3", RuntimeMetricsDirectory, "ndjson") ++
      files("S3_VECTORS", vectorJobs, "ndjson") ++
      files("DYNAMODB", dynamo, "ndjson")
    val csv = fs
      .listStatus(new Path(root, neptune))
      .iterator
      .filter(_.isFile)
      .map(_.getPath.getName)
      .filter(_.endsWith(".csv"))
      .toVector
      .sorted
      .map(n => Artifact("NEPTUNE", s"$neptune/$n", "csv"))
    val verification = new SerializableConfiguration(sc.hadoopConfiguration)
    // Only filesystem descriptors go to the driver, one per emitted artifact.
    val verified = sc
      .parallelize(data ++ csv, partitions)
      .map(inspect(root, _, verification))
      .collect()
      .toVector
      .sortBy(_.artifact.key)
    val indexLines = verified
      .filter(_.artifact.format == "csv")
      .map { file =>
        ujson.write(
          ujson.Obj("artifactUri" -> s"$baseUri/${file.artifact.key}", "contentHash" -> file.hash)
        )
      }
      .mkString("", "\n", "\n")
    val indexBytes = indexLines.getBytes(UTF_8)
    val index = fs.create(new Path(root, neptuneIndex), false)
    try index.write(indexBytes)
    finally index.close()

    val sources = manifest.inputRunIds.distinct.sorted
    val p = provenance(manifest.runId, sources*)
    val ordinary = verified.filter(_.artifact.format != "csv").map { file =>
      checked(
        LoadManifest(
          manifest.runId,
          file.artifact.destination,
          s"$baseUri/${file.artifact.key}",
          file.hash,
          file.rows,
          sources,
          p
        )
      )
    }
    val neptuneManifest = checked(
      LoadManifest(
        manifest.runId,
        "NEPTUNE",
        s"$baseUri/$neptune/",
        "sha256:" + HexFormat
          .of()
          .formatHex(MessageDigest.getInstance("SHA-256").digest(indexBytes)),
        graphRecordCount,
        s"$baseUri/$neptuneIndex" +: sources,
        p
      )
    )
    ordinary :+ neptuneManifest

  private def parts(fs: FileSystem, path: Path): Vector[Path] =
    fs.listStatus(path)
      .iterator
      .filter(_.isFile)
      .map(_.getPath)
      .filter(_.getName.startsWith("part-"))
      .toVector
      .sortBy(_.getName)

  private def inspect(
      root: Path,
      artifact: Artifact,
      conf: SerializableConfiguration
  ): Inspected =
    val path = new Path(root, artifact.key)
    val file = path.getFileSystem(conf.value).open(path)
    val (hash, lines) = try hashAndLines(file, artifact.format == "ndjson")
    finally file.close()
    val rows = if artifact.format == "parquet" then
      val reader = ParquetFileReader.open(HadoopInputFile.fromPath(path, conf.value))
      try reader.getRecordCount
      finally reader.close()
    else lines
    Inspected(artifact, hash, rows)

  private def hashAndLines(file: InputStream, countLines: Boolean): (String, Long) =
    val digest = MessageDigest.getInstance("SHA-256")
    val buffered = new BufferedInputStream(file)
    val bytes = new Array[Byte](64 * 1024)
    var count = 0L
    var size = buffered.read(bytes)
    while size >= 0 do
      digest.update(bytes, 0, size)
      if countLines then
        var i = 0
        while i < size do
          if bytes(i) == '\n'.toByte then count += 1L
          i += 1
      size = buffered.read(bytes)
    ("sha256:" + HexFormat.of().formatHex(digest.digest()), count)
