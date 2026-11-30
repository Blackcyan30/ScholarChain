package scholarchain.spark

import java.io.IOException
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import scala.util.Using

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{FSDataOutputStream, Path, RawLocalFileSystem}
import org.apache.hadoop.io.Text

import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.{DocumentType, LoadManifest, SemanticDocument, SourceType}
import scholarchain.core.wire.Wire

/** Pins the cost model of the per-file export steps: round trips overlap, bytes do not change.
  *
  * Every selected file create blocks until `Overlap` creates are in flight at once. A sequential
  * writer never reaches that point, so it fails within seconds; a concurrent one passes. No
  * assertion measures wall-clock time.
  */
final class ExportThroughputSuite extends munit.FunSuite:
  // The count and byte batch cases stage over a thousand local files; the limit only ends a hang.
  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(3, "min")

  private val Overlap = 8
  private val Count = 200

  private final class OverlappingFileSystem(selected: Path => Boolean) extends RawLocalFileSystem:
    private val gate = new CountDownLatch(Overlap)
    private val active = new AtomicInteger(0)
    val peak = new AtomicInteger(0)

    override def create(path: Path, overwrite: Boolean): FSDataOutputStream =
      if selected(path) then
        peak.accumulateAndGet(active.incrementAndGet(), (a, b) => Math.max(a, b))
        try
          gate.countDown()
          if !gate.await(5, TimeUnit.SECONDS) then
            throw IOException(s"creates are not overlapping: peak ${peak.get} of $Overlap")
        finally active.decrementAndGet()
      super.create(path, overwrite)

  private def name(i: Int): String = f"doc-$i%032x"

  test("text writer overlaps file creates and writes the same bytes as a sequential writer") {
    val fs = new OverlappingFileSystem(_.getName.endsWith(".txt"))
    fs.initialize(URI.create("file:///"), new Configuration())
    val root = new Path(Files.createTempDirectory("spark-text-writer-").toUri)
    Using.resource(fs) { local =>
      try
        val writer = new ConcurrentTextWriter(local, root, 16)
        val reused = new Text()
        val key = new Text()
        (0 until Count).foreach { i =>
          key.set(name(i))
          reused.set(s"text-$i-ü") // Hadoop reuses one Text instance for every record
          writer.write(key, reused)
        }
        writer.close(null)
        assert(fs.peak.get >= Overlap, s"peak overlap ${fs.peak.get}")
        (0 until Count).foreach { i =>
          val file = java.nio.file.Path.of(root.toUri).resolve(s"${name(i)}.txt")
          assertEquals(String(Files.readAllBytes(file), UTF_8), s"text-$i-ü")
        }
      finally local.delete(root, true)
    }
  }

  test("text writer rethrows the first failed create and rejects invalid names") {
    val fs = new RawLocalFileSystem:
      override def create(path: Path, overwrite: Boolean): FSDataOutputStream =
        if path.getName == s"${name(3)}.txt" then throw IOException("fixture create failure")
        super.create(path, overwrite)
    fs.initialize(URI.create("file:///"), new Configuration())
    val root = new Path(Files.createTempDirectory("spark-text-writer-fail-").toUri)
    Using.resource(fs) { local =>
      try
        val writer = new ConcurrentTextWriter(local, root, 4)
        intercept[IllegalArgumentException](writer.write(new Text("bad name"), new Text("x")))
        val failure = intercept[IOException] {
          (0 until 10).foreach(i => writer.write(new Text(name(i)), new Text("x")))
          writer.close(null)
        }
        assertEquals(failure.getMessage, "fixture create failure")
      finally local.delete(root, true)
    }
  }

  test("publication overlaps copies and keeps the sequential index order and hashes") {
    val fs = new OverlappingFileSystem(path =>
      path.getName.startsWith("part-") && path.getParent.getParent.getName == "published"
    )
    fs.initialize(URI.create("file:///"), new Configuration())
    val root = new Path(Files.createTempDirectory("spark-publish-overlap-").toUri)
    Using.resource(fs) { local =>
      try
        val stage = new Path(root, "staging")
        val output = new Path(root, "published")
        val required = Set("_run-manifest.json")
        CloudExportPublication.writeText(local, new Path(stage, "_run-manifest.json"), "manifest")
        (0 until Count).foreach { i =>
          CloudExportPublication.writeText(
            local,
            new Path(stage, f"dir/part-$i%05d"),
            s"payload $i"
          )
        }
        val staged = local.listFiles(stage, true)
        val order = Iterator
          .continually(staged)
          .takeWhile(_.hasNext)
          .map(_.next().getPath.toUri.getPath.split("/staging/").last)
          .filter(_.startsWith("dir/"))
          .toVector
        CloudExportPublication.publish(local, stage, local, output, required, "s3://fixture")
        assert(fs.peak.get >= Overlap, s"peak overlap ${fs.peak.get}")
        val rows = CloudExportPublication
          .readText(local, new Path(output, "_publication-index.ndjson"))
          .linesIterator
          .map(ujson.read(_))
          .toVector
        assertEquals(rows.map(_("path").str), order :+ "_run-manifest.json")
        rows.foreach { row =>
          val copied = CloudExportPublication.readText(local, new Path(output, row("path").str))
          assertEquals(row("sha256").str, IdHash.sha256Hex(copied))
        }
        CloudExportPublication.verify(local, output, required, "s3://fixture")
      finally local.delete(root, true)
    }
  }

  test("publication across several count batches has no duplicate rows and keeps listing order") {
    // More than two full batches of 512, so the count flush inside `add` runs twice.
    val total = 1100
    // Creates finish out of submission order: a deterministic jitter, never asserted on.
    val fs = new RawLocalFileSystem:
      override def create(path: Path, overwrite: Boolean): FSDataOutputStream =
        if path.getName.startsWith("part-") && path.getParent.getParent.getName == "published"
        then Thread.sleep(Math.floorMod(path.getName.hashCode, 3).toLong)
        super.create(path, overwrite)
    fs.initialize(URI.create("file:///"), new Configuration())
    val root = new Path(Files.createTempDirectory("spark-publish-batches-").toUri)
    Using.resource(fs) { local =>
      try
        val stage = new Path(root, "staging")
        val output = new Path(root, "published")
        val required = Set("_run-manifest.json")
        CloudExportPublication.writeText(local, new Path(stage, "_run-manifest.json"), "manifest")
        (0 until total).foreach { i =>
          CloudExportPublication.writeText(
            local,
            new Path(stage, f"dir/part-$i%05d"),
            s"payload $i"
          )
        }
        val staged = local.listFiles(stage, true)
        val order = Iterator
          .continually(staged)
          .takeWhile(_.hasNext)
          .map(_.next().getPath.toUri.getPath.split("/staging/").last)
          .filter(_.startsWith("dir/"))
          .toVector
        assertEquals(order.size, total)
        CloudExportPublication.publish(local, stage, local, output, required, "s3://fixture")
        val paths = CloudExportPublication
          .readText(local, new Path(output, "_publication-index.ndjson"))
          .linesIterator
          .map(ujson.read(_)("path").str)
          .toVector
        // A batch queued twice would repeat its rows.
        assertEquals(paths.distinct.size, paths.size)
        assertEquals(paths, order :+ "_run-manifest.json")
        CloudExportPublication.verify(local, output, required, "s3://fixture")
      finally local.delete(root, true)
    }
  }

  test("lineage companions flush a batch by bytes before the count limit, in manifest order") {
    val docs = 40
    val baseUri = "s3://fixture/pipeline-work/batches/spark/window=2010-2012"
    val manifestName = "_load-manifests.ndjson"
    val shardName = "replay/vector-jobs/part-00000"
    val run = "run:" + "1" * 32
    val inputRun = "run:" + "2" * 32
    // About 1 MB of lineage per document, so 32 MiB is crossed with the 34th of the 40 documents.
    val bulk = Vector.tabulate(26000)(k => f"run:$k%032x")
    val untilFlush = 35
    val companionStarted = new AtomicInteger(0)
    val earlyStart = new AtomicBoolean(false)
    @volatile var firstText = ""
    val fs = new CloudExportPublicationSuite.MetadataFileSystem:
      override def create(path: Path, overwrite: Boolean): FSDataOutputStream =
        val name = path.getName
        if path.getParent.getName == "texts" && name.endsWith(".sources.json") then
          companionStarted.incrementAndGet()
        // Hold the first text of the first batch. Its batch is flushed before any later
        // companion starts; only a missing byte flush lets one start while it waits.
        if path.getParent.getName == "texts" && name == firstText then
          val deadline = System.nanoTime + TimeUnit.SECONDS.toNanos(2)
          while companionStarted.get < untilFlush && System.nanoTime < deadline do Thread.sleep(5)
          if companionStarted.get >= untilFlush then earlyStart.set(true)
        super.create(path, overwrite)
    fs.initialize(URI.create("file:///"), new Configuration())
    val root = new Path(Files.createTempDirectory("spark-publish-bytes-").toUri)
    Using.resource(fs) { local =>
      try
        val stage = new Path(root, "staging")
        val output = new Path(root, "published")
        val lines = (0 until docs).map { i =>
          val workId = StableIds.workId(SourceType.Dblp, s"conf/test/Batch$i").toOption.get
          val title = s"Batch paper $i"
          val textHash = IdHash.textHash(title)
          val version = "source-backed-semantic-text-v2:2010-2012"
          val kind = DocumentType.PaperAbstract
          val id = SemanticDocument.stableId(workId, version, kind, None, textHash)
          val file = s"texts/${LoadArtifacts.textFileName(id)}.txt"
          val sources = (workId +: bulk).sorted
          val doc = SemanticDocument(
            id,
            kind,
            workId,
            version,
            None,
            2010,
            2012,
            textHash,
            s"$baseUri/$file",
            sources,
            SparkRecords.provenance(run, sources*)
          )
          CloudExportPublication.writeText(local, new Path(stage, file), title)
          file -> Wire.write(doc)
        }
        firstText = lines.head._1.stripPrefix("texts/")
        val shardText = lines.map(_._2 + "\n").mkString
        val manifest = LoadManifest(
          run,
          "S3_VECTORS",
          s"$baseUri/$shardName",
          "sha256:" + IdHash.sha256Hex(shardText),
          docs.toLong,
          Vector(inputRun),
          SparkRecords.provenance(run, inputRun)
        )
        CloudExportPublication.writeText(
          local,
          new Path(stage, manifestName),
          Wire.write(manifest) + "\n"
        )
        CloudExportPublication.writeText(local, new Path(stage, shardName), shardText)
        CloudExportPublication.publish(local, stage, local, output, Set(manifestName), baseUri)
        assert(!earlyStart.get, "a later companion started before the first byte batch finished")
        val paths = CloudExportPublication
          .readText(local, new Path(output, "_publication-index.ndjson"))
          .linesIterator
          .map(ujson.read(_)("path").str)
          .toVector
        assertEquals(paths.distinct.size, paths.size)
        val expected = shardName +: lines.flatMap((file, _) => Vector(s"$file.sources.json", file))
        assertEquals(paths, expected :+ manifestName)
        CloudExportPublication.verify(local, output, Set(manifestName), baseUri)
      finally local.delete(root, true)
    }
  }
