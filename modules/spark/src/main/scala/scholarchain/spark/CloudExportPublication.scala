package scholarchain.spark

import java.io.{BufferedReader, BufferedWriter, InputStreamReader, OutputStream, OutputStreamWriter}
import java.nio.charset.StandardCharsets.UTF_8
import java.security.{DigestInputStream, MessageDigest}
import java.util.{Arrays, Base64, HexFormat}
import java.util.concurrent.{Callable, ExecutionException, ExecutorService, Executors, TimeUnit}
import scala.collection.mutable.ArrayBuffer
import scala.util.Using

import org.apache.hadoop.fs.{FSDataOutputStream, FileSystem, Path}

import scholarchain.core.ids.ExportHashFields
import scholarchain.core.model.{LoadManifest, SemanticDocument}

private[spark] object CloudExportPublication:
  val LoadManifestsFile = "_load-manifests.ndjson"
  private val Index = "_publication-index.ndjson"
  private val Success = "_SUCCESS"
  private val CreateHeader = "fs.s3a.create.header"
  // Hadoop 3.4.2 implements these options. The local build uses an older client API.
  private val ConditionalCreate = "fs.option.create.conditional.overwrite"
  private val S3MetadataBytes = 2048
  private val MaxSourcesBytes = 1024 * 1024
  private val SourcesSuffix = ".sources.json"

  private enum Lineage:
    case Inline(encoded: String)
    case Companion(json: Array[Byte], digest: String)

    def metadata(hash: String): Map[String, String] = this match
      case Inline(encoded)      => Map("sha256" -> hash, "sources" -> encoded)
      case Companion(_, digest) => Map("sha256" -> hash, "sources-sha256" -> digest)

  def writeText(fs: FileSystem, path: Path, text: String): Unit =
    Using.resource(fs.create(path, false))(_.write(text.getBytes(UTF_8)))

  def readText(fs: FileSystem, path: Path): String =
    Using.resource(fs.open(path))(stream => String(stream.readAllBytes(), UTF_8))

  /** Concurrent copies in flight; each copy is a few S3 round trips, so the latency overlaps. */
  private[spark] val CopyThreads = 64
  private val CopyBatch = 512
  private val CopyBatchBytes = 32L * 1024 * 1024

  /** Runs queued copies in parallel batches and records their index rows in queue order. */
  private final class OrderedCopies(pool: ExecutorService, record: (String, String) => Unit):
    private val queued = ArrayBuffer.empty[Callable[Vector[(String, String)]]]
    private var weight = 0L

    def add(bytes: Long)(work: => Vector[(String, String)]): Unit =
      queued += new Callable[Vector[(String, String)]]:
        override def call(): Vector[(String, String)] = work
      weight += bytes
      if queued.size >= CopyBatch || weight >= CopyBatchBytes then flush()

    def flush(): Unit =
      val futures = queued.toVector.map(task => pool.submit(task))
      queued.clear()
      weight = 0L
      try
        futures.foreach { future =>
          val rows =
            try future.get()
            catch case failure: ExecutionException => throw failure.getCause
          rows.foreach(record.tupled)
        }
      catch
        case failure: Throwable =>
          futures.foreach(_.cancel(true))
          throw failure

  /** Copy and read back each payload without collecting data or a file inventory in memory.
    *
    * Copies run `CopyThreads` at a time. Index rows keep the order a sequential copy would give:
    * embedding companion and primary first, then listed files, then the required metadata.
    */
  def publish(
      stagingFs: FileSystem,
      stage: Path,
      outputFs: FileSystem,
      output: Path,
      required: Set[String],
      baseUri: String
  ): Unit =
    val native = nativeMetadata(outputFs, output)
    require(!outputFs.exists(output), s"cloud output already exists at $output")
    require(
      required.forall(name => stagingFs.getFileStatus(new Path(stage, name)).isFile),
      "missing required staged export metadata"
    )
    val stagePrefix = stagingFs.makeQualified(stage).toUri.getPath.stripSuffix("/") + "/"
    val inputIndex = new Path(stage, Index)
    val files = stagingFs.listFiles(stage, true)
    val pool = Executors.newFixedThreadPool(
      CopyThreads,
      (task: Runnable) =>
        val thread = new Thread(task, "export-publisher")
        thread.setDaemon(true)
        thread
    )
    try
      Using.resource(
        new BufferedWriter(new OutputStreamWriter(stagingFs.create(inputIndex, false), UTF_8))
      ) { index =>
        val copies = new OrderedCopies(
          pool,
          (name, hash) =>
            index.write(ujson.write(ujson.Obj("path" -> name, "sha256" -> hash)))
            index.newLine()
        )
        def copyFile(name: String, metadata: Map[String, String] = Map.empty): Unit =
          copies.add(0L)(
            Vector(
              name -> copyVerified(
                stagingFs,
                child(stage, name),
                outputFs,
                child(output, name),
                native,
                metadata
              )
            )
          )
        // Index companion and primary consecutively in wire-record order for streaming verification.
        val embeddingCount =
          if native then
            foreachEmbedding(stagingFs, stage, baseUri) { (name, hash, lineage) =>
              lineage match
                case Lineage.Companion(bytes, digest) =>
                  val companion = name + SourcesSuffix
                  val path = child(output, companion)
                  copies.add(bytes.length.toLong)(
                    Vector(
                      companion -> {
                        Using.resource(create(outputFs, path, true, Map("sha256" -> digest)))(
                          _.write(bytes)
                        )
                        verifyCompanion(outputFs, path, bytes, digest)
                        digest.stripPrefix("sha256:")
                      },
                      name -> copyVerified(
                        stagingFs,
                        child(stage, name),
                        outputFs,
                        child(output, name),
                        native,
                        lineage.metadata(hash)
                      )
                    )
                  )
                case Lineage.Inline(_) => copyFile(name, lineage.metadata(hash))
            }
          else 0L
        var skipped = 0L
        while files.hasNext do
          val source = files.next().getPath
          val fullPath = source.toUri.getPath
          require(fullPath.startsWith(stagePrefix), s"invalid staged export path $source")
          val name = fullPath.stripPrefix(stagePrefix)
          require(!native || !embeddingCompanion(name), s"unexpected staged lineage file $name")
          if native && embeddingArtifact(name) then skipped += 1
          else if name != Index && name != Success && !required(name) then copyFile(name)
        require(skipped == embeddingCount, "embedding artifacts do not match staged files")
        required.toVector.sorted.foreach(name => copyFile(name))
        copies.flush()
      }
    finally
      pool.shutdownNow()
      pool.awaitTermination(60, TimeUnit.SECONDS)
    val publishedHash =
      copyVerified(stagingFs, inputIndex, outputFs, new Path(output, Index), native, Map.empty)
    Using.resource(create(outputFs, new Path(output, Success), native, Map.empty))(
      _.write(s"sha256:$publishedHash\n".getBytes(UTF_8))
    )

  /** A prior run is reusable only when the marker binds a complete and intact inventory. */
  def verify(fs: FileSystem, output: Path, required: Set[String], baseUri: String): Unit =
    val native = nativeMetadata(fs, output)
    val marker = new Path(output, Success)
    val index = new Path(output, Index)
    require(fs.exists(marker) && fs.exists(index), s"incomplete cloud export at $output")
    require(fs.getFileStatus(marker).getLen == 72L, s"invalid cloud export marker at $output")
    require(
      readText(fs, marker) == s"sha256:${sha256(fs, index)}\n",
      s"cloud export index checksum mismatch at $output"
    )
    var missing = required
    withLines(fs, index) { lines =>
      val entries = lines.map { line =>
        val entry = ujson.read(line)
        require(entry.obj.keySet.toSet == Set("path", "sha256"), "invalid publication index row")
        entry("path").str -> entry("sha256").str
      }
      def verifyBytes(name: String, hash: String): Path =
        val path = child(output, name)
        require(
          fs.exists(path) && sha256(fs, path) == hash,
          s"cloud export file missing or checksum mismatch at $path"
        )
        path
      def verifyEntry(name: String, hash: String): Unit =
        require(
          entries.hasNext && entries.next() == (name -> hash.stripPrefix("sha256:")),
          s"cloud export inventory mismatch at $name"
        )
      if native then
        foreachEmbedding(fs, output, baseUri) { (name, hash, lineage) =>
          lineage match
            case Lineage.Companion(bytes, digest) =>
              val companion = name + SourcesSuffix
              verifyEntry(companion, digest)
              verifyCompanion(fs, child(output, companion), bytes, digest)
            case Lineage.Inline(_) => ()
          verifyEntry(name, hash)
          val path = verifyBytes(name, hash.stripPrefix("sha256:"))
          verifyMetadata(fs, path, lineage.metadata(hash))
        }
      entries.foreach { (name, hash) =>
        require(
          !native || !(embeddingArtifact(name) || embeddingCompanion(name)),
          s"unexpected embedding inventory entry $name"
        )
        verifyBytes(name, hash)
        missing -= name
      }
    }
    require(missing.isEmpty, s"incomplete cloud export metadata at $output")

  private def vectorShard(name: String): Boolean =
    !name.endsWith(SourcesSuffix) && name.matches("replay/vector-jobs/part-[^/]+")

  private def embeddingArtifact(name: String): Boolean =
    vectorShard(name) || name.matches("texts/[^/]+[.]txt")

  private def embeddingCompanion(name: String): Boolean =
    name.endsWith(SourcesSuffix) && embeddingArtifact(name.stripSuffix(SourcesSuffix))

  private def withLines[A](fs: FileSystem, path: Path)(read: Iterator[String] => A): A =
    Using.resource(
      new BufferedReader(new InputStreamReader(fs.open(path), UTF_8.newDecoder()))
    )(reader => read(Iterator.continually(reader.readLine()).takeWhile(_ != null)))

  private def foreachEmbedding(
      fs: FileSystem,
      root: Path,
      baseUri: String
  )(visit: (String, String, Lineage) => Unit): Long =
    val prefix = baseUri.stripSuffix("/") + "/"
    withLines(fs, child(root, LoadManifestsFile)) { records =>
      records
        .map(SparkRecords.decode[LoadManifest])
        .filter(_.destination == "S3_VECTORS")
        .foldLeft(0L) { (total, manifest) =>
          val name = manifest.artifactUri.stripPrefix(prefix)
          require(vectorShard(name), s"invalid vector shard URI ${manifest.artifactUri}")
          val shardLineage = lineage(name, manifest.contentHash, manifest.sourcePointers)
          visit(name, manifest.contentHash, shardLineage)
          val rows = withLines(fs, child(root, name)) { docs =>
            docs.foldLeft(0L) { (count, line) =>
              val doc = SparkRecords.decode[SemanticDocument](line)
              val text = s"texts/${LoadArtifacts.textFileName(doc.documentId)}.txt"
              require(doc.textS3Uri == prefix + text, s"invalid semantic text URI ${doc.textS3Uri}")
              visit(text, doc.textHash, lineage(text, doc.textHash, doc.sourcePointers))
              count + 1
            }
          }
          require(rows == manifest.recordCount, s"vector shard record count mismatch for $name")
          total + rows + 1
        }
    }

  private def lineage(name: String, hash: String, sources: Vector[String]): Lineage =
    val boundError = s"embedding source metadata exceeds $MaxSourcesBytes bytes for $name"
    // Quotes, commas and array brackets bound allocation before JSON escapes are added.
    require(sources.iterator.map(_.length.toLong + 3L).sum + 1L <= MaxSourcesBytes, boundError)
    require(
      sources.nonEmpty && sources.forall(s => s.trim.nonEmpty && ExportHashFields.valid(s)) &&
        sources.distinct == sources,
      s"invalid embedding source pointers for $name"
    )
    val json = ujson.write(ujson.Arr.from(sources)).getBytes(UTF_8)
    require(json.length <= MaxSourcesBytes, boundError)
    val base64Length = ((json.length + 2) / 3) * 4
    val inlineMetadataBytes =
      "x-amz-meta-sha256".length + hash.length + "x-amz-meta-sources".length + base64Length
    if inlineMetadataBytes <= S3MetadataBytes then
      Lineage.Inline(Base64.getEncoder.encodeToString(json))
    else
      Lineage.Companion(json, s"sha256:${hex(MessageDigest.getInstance("SHA-256").digest(json))}")

  private def nativeMetadata(fs: FileSystem, path: Path): Boolean =
    val native = fs.hasPathCapability(path, CreateHeader)
    val s3Schemes = Set("s3", "s3a", "s3n")
    val s3 = s3Schemes(path.toUri.getScheme) || s3Schemes(fs.getUri.getScheme)
    require(!s3 || native, s"S3 export requires $CreateHeader at $path")
    require(
      !native || fs.hasPathCapability(path, ConditionalCreate),
      s"S3 export requires $ConditionalCreate at $path"
    )
    native

  private def create(
      fs: FileSystem,
      path: Path,
      native: Boolean,
      metadata: Map[String, String]
  ): FSDataOutputStream =
    if !native then fs.create(path, false)
    else
      val builder = fs.createFile(path)
      builder.create()
      builder.recursive()
      builder.overwrite(false)
      builder.must(ConditionalCreate, true)
      metadata.foreach((key, value) => builder.must(s"$CreateHeader.$key", value))
      builder.build()

  private def verifyMetadata(fs: FileSystem, path: Path, expected: Map[String, String]): Unit =
    val attrs = fs.getXAttrs(path)
    val actual = Vector("sha256", "sources", "sources-sha256").flatMap { key =>
      Option(attrs.get(s"header.$key")).map(bytes => key -> String(bytes, UTF_8))
    }.toMap
    require(actual == expected, s"cloud export embedding metadata mismatch at $path")

  private def verifyCompanion(
      fs: FileSystem,
      path: Path,
      expected: Array[Byte],
      digest: String
  ): Unit =
    require(fs.exists(path), s"cloud export lineage file missing at $path")
    val actual = Using.resource(fs.open(path))(_.readNBytes(expected.length + 1))
    require(
      Arrays.equals(actual, expected),
      s"cloud export lineage file checksum mismatch at $path"
    )
    verifyMetadata(fs, path, Map("sha256" -> digest))

  private def child(root: Path, name: String): Path =
    val parts = name.split("/", -1)
    require(
      name.matches("[a-zA-Z0-9_./=-]+") && parts.forall(p => p.nonEmpty && p != "." && p != ".."),
      s"invalid relative export path $name"
    )
    new Path(root, name)

  private def copyVerified(
      sourceFs: FileSystem,
      source: Path,
      targetFs: FileSystem,
      target: Path,
      native: Boolean,
      metadata: Map[String, String]
  ): String =
    val expectedHash = metadata.get("sha256")
    expectedHash.foreach { expected =>
      require(
        s"sha256:${sha256(sourceFs, source)}" == expected,
        s"invalid staged hash at $source"
      )
    }
    val hash = Using.resource(create(targetFs, target, native, metadata)) { stream =>
      sha256(sourceFs, source, stream)
    }
    require(sha256(targetFs, target) == hash, s"cloud export checksum mismatch at $target")
    expectedHash.foreach { expected =>
      require(s"sha256:$hash" == expected, s"staged data changed at $source")
      verifyMetadata(targetFs, target, metadata)
    }
    hash

  private def sha256(
      fs: FileSystem,
      file: Path,
      target: OutputStream = OutputStream.nullOutputStream()
  ): String =
    val digest = MessageDigest.getInstance("SHA-256")
    Using.resource(new DigestInputStream(fs.open(file), digest))(_.transferTo(target))
    hex(digest.digest())

  private def hex(bytes: Array[Byte]): String = HexFormat.of().formatHex(bytes)
