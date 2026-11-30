package scholarchain.spark

import java.io.IOException
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.util.Base64
import scala.collection.concurrent.TrieMap
import scala.jdk.CollectionConverters.*
import scala.util.Using

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{
  CreateFlag,
  FSDataOutputStream,
  FSDataOutputStreamBuilder,
  Path,
  RawLocalFileSystem
}

import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.{DocumentType, LoadManifest, SemanticDocument, SourceType}
import scholarchain.core.wire.Wire

object CloudExportPublicationSuite:
  private[spark] class MetadataFileSystem extends RawLocalFileSystem:
    val attributes = TrieMap.empty[Path, Map[String, String]]
    val header = "fs.s3a.create.header"
    val exclusive = "fs.option.create.conditional.overwrite"

    override def hasPathCapability(path: Path, capability: String): Boolean =
      Set(header, exclusive)(capability)

    override def getXAttrs(path: Path): java.util.Map[String, Array[Byte]] =
      attributes
        .getOrElse(path, Map.empty)
        .map((key, value) => s"header.$key" -> value.getBytes(UTF_8))
        .asJava

    override def createFile(path: Path): FSDataOutputStreamBuilder[?, ?] =
      new Builder(path)

    private class Builder(path: Path)
        extends FSDataOutputStreamBuilder[FSDataOutputStream, Builder](
          MetadataFileSystem.this,
          path
        ):
      override def getThisBuilder(): Builder = this

      override def build(): FSDataOutputStream =
        assert(getMandatoryKeys.contains(exclusive), s"missing create precondition for $path")
        assert(getOptions.getBoolean(exclusive, false), s"create is not conditional for $path")
        assert(!getFlags.contains(CreateFlag.OVERWRITE), s"overwrite enabled for $path")
        val stream = MetadataFileSystem.this.create(path, false)
        attributes(path) = getOptions
          .iterator()
          .asScala
          .collect {
            case option if option.getKey.startsWith(s"$header.") =>
              assert(getMandatoryKeys.contains(option.getKey))
              option.getKey.stripPrefix(s"$header.") -> option.getValue
          }
          .toMap
        stream

final class CloudExportPublicationSuite extends munit.FunSuite:
  import CloudExportPublicationSuite.MetadataFileSystem

  private val baseUri = "s3://fixture/pipeline-work/cloud-test/spark/window=2010-2012"
  private val manifestName = "_load-manifests.ndjson"
  private val shard = "replay/vector-jobs/part-00000"

  private def stageEmptyShard(
      fs: RawLocalFileSystem,
      stage: Path,
      sources: Vector[String],
      provenanceSources: Vector[String]
  ): LoadManifest =
    val run = "run:" + "1" * 32
    val manifest = LoadManifest(
      run,
      "S3_VECTORS",
      s"$baseUri/$shard",
      IdHash.textHash(""),
      0L,
      sources,
      SparkRecords.provenance(run, provenanceSources*)
    )
    CloudExportPublication.writeText(fs, new Path(stage, manifestName), Wire.write(manifest) + "\n")
    CloudExportPublication.writeText(fs, new Path(stage, shard), "")
    manifest

  test("cloud publication sends the actual vector shard and text integrity metadata on create") {
    val fs = new MetadataFileSystem
    fs.initialize(URI.create("file:///"), new Configuration())
    val root = new Path(Files.createTempDirectory("spark-cloud-metadata-").toUri)
    Using.resource(fs) { local =>
      try
        val stage = new Path(root, "staging")
        val output = new Path(root, "published")
        val run = "run:" + "1" * 32
        val inputRun = "run:" + "2" * 32
        val workId = StableIds.workId(SourceType.Dblp, "conf/test/PublishedPaper").toOption.get
        val title = "Collaborations in Zürich"
        val textHash = IdHash.textHash(title)
        val kind = DocumentType.PaperAbstract
        val version = "source-backed-semantic-text-v2:2010-2012"
        val id = SemanticDocument.stableId(workId, version, kind, None, textHash)
        val textName = s"texts/${LoadArtifacts.textFileName(id)}.txt"
        val sources = Vector(workId, inputRun)
        val doc = SemanticDocument(
          id,
          kind,
          workId,
          version,
          None,
          2010,
          2012,
          textHash,
          s"$baseUri/$textName",
          sources,
          SparkRecords.provenance(run, sources*)
        )
        val shardName = "replay/vector-jobs/part-00000"
        val shardText = Wire.write(doc) + "\n"
        val shardHash = "sha256:" + IdHash.sha256Hex(shardText)
        val manifest = LoadManifest(
          run,
          "S3_VECTORS",
          s"$baseUri/$shardName",
          shardHash,
          1L,
          Vector(inputRun),
          SparkRecords.provenance(run, inputRun)
        )
        CloudExportPublication.writeText(
          local,
          new Path(stage, manifestName),
          Wire.write(manifest) + "\n"
        )
        CloudExportPublication.writeText(local, new Path(stage, shardName), shardText)
        CloudExportPublication.writeText(local, new Path(stage, textName), title)
        CloudExportPublication.publish(local, stage, local, output, Set(manifestName), baseUri)

        def assertObject(name: String, hash: String, expected: Vector[String]): Unit =
          val path = new Path(output, name)
          val headers = local.attributes.getOrElse(path, Map.empty)
          assertEquals(headers.get("sha256"), Some(hash), name)
          val raw = Base64.getDecoder.decode(headers("sources"))
          assertEquals(ujson.read(String(raw, UTF_8)).arr.map(_.str).toVector, expected)
          assertEquals(
            "sha256:" + IdHash.sha256Hex(CloudExportPublication.readText(local, path)),
            hash
          )
        assertObject(shardName, shardHash, manifest.sourcePointers)
        assertObject(textName, textHash, doc.sourcePointers)
        CloudExportPublication
          .readText(local, new Path(output, "_publication-index.ndjson"))
          .linesIterator
          .foreach(line => assertEquals(ujson.read(line).obj.keySet.toSet, Set("path", "sha256")))
        CloudExportPublication.verify(local, output, Set(manifestName), baseUri)

        val retry = intercept[IllegalArgumentException] {
          CloudExportPublication.publish(local, stage, local, output, Set(manifestName), baseUri)
        }
        assert(retry.getMessage.contains("cloud output already exists"))
        assertObject(textName, textHash, doc.sourcePointers)

        val publishedText = new Path(output, textName)
        local.attributes.update(publishedText, local.attributes(publishedText) - "sources")
        val missingSources = intercept[IllegalArgumentException] {
          CloudExportPublication.verify(local, output, Set(manifestName), baseUri)
        }
        assert(missingSources.getMessage.contains(s"embedding metadata mismatch at $publishedText"))
      finally local.delete(root, true)
    }
  }

  test("S3 publication stores 38 ordered run IDs in an indexed lineage companion") {
    val fs = new MetadataFileSystem
    fs.initialize(URI.create("file:///"), new Configuration())
    val root = new Path(Files.createTempDirectory("spark-cloud-large-sources-").toUri)
    Using.resource(fs) { local =>
      try
        val stage = new Path(root, "staging")
        val output = new Path(root, "published")
        val inputRuns = Vector.tabulate(38)(n => f"run:$n%032x").reverse
        val manifest = stageEmptyShard(local, stage, inputRuns, inputRuns)
        CloudExportPublication.publish(local, stage, local, output, Set(manifestName), baseUri)
        val shardPath = new Path(output, shard)
        val companionName = s"$shard.sources.json"
        val companionPath = new Path(output, companionName)
        val json = CloudExportPublication.readText(local, companionPath)
        val digest = "sha256:" + IdHash.sha256Hex(json)
        assertEquals(ujson.read(json).arr.map(_.str).toVector, inputRuns)
        assertEquals(
          local.attributes(shardPath),
          Map("sha256" -> manifest.contentHash, "sources-sha256" -> digest)
        )
        assertEquals(local.attributes(companionPath), Map("sha256" -> digest))
        val rows = CloudExportPublication
          .readText(local, new Path(output, "_publication-index.ndjson"))
          .linesIterator
          .map(ujson.read(_))
          .toVector
        assert(rows.forall(_.obj.keySet.toSet == Set("path", "sha256")))
        assertEquals(
          rows.filter(_("path").str == companionName).map(_("sha256").str),
          Vector(digest.stripPrefix("sha256:"))
        )
        CloudExportPublication.verify(local, output, Set(manifestName), baseUri)

        val replaced = Vector("different") ++ inputRuns.tail
        def overwrite(value: String): Unit =
          Using.resource(local.create(companionPath, true))(_.write(value.getBytes(UTF_8)))
        for invalid <- Vector(ujson.write(ujson.Arr.from(replaced)), "{", "x" * (1024 * 1024 + 1))
        do
          overwrite(invalid)
          val error = intercept[IllegalArgumentException] {
            CloudExportPublication.verify(local, output, Set(manifestName), baseUri)
          }
          assert(error.getMessage.contains(companionName))
        assert(local.delete(companionPath, false))
        val missing = intercept[IllegalArgumentException] {
          CloudExportPublication.verify(local, output, Set(manifestName), baseUri)
        }
        assert(missing.getMessage.contains(companionName))
      finally local.delete(root, true)
    }
  }

  test("publication fails closed for invalid lineage or lineage above one MiB") {
    val fs = new MetadataFileSystem
    fs.initialize(URI.create("file:///"), new Configuration())
    val root = new Path(Files.createTempDirectory("spark-cloud-invalid-source-").toUri)
    Using.resource(fs) { local =>
      try
        val cases = Vector(
          ("invalid", "malformed\u001fsource", "invalid embedding source pointers"),
          ("oversized", "ü" * (1024 * 512), "embedding source metadata exceeds 1048576 bytes")
        )
        for (name, source, expected) <- cases do
          val stage = new Path(root, s"staging-$name")
          val output = new Path(root, s"published-$name")
          stageEmptyShard(local, stage, Vector(source), Vector("run:" + "2" * 32))
          val error = intercept[IllegalArgumentException] {
            CloudExportPublication.publish(local, stage, local, output, Set(manifestName), baseUri)
          }
          assert(error.getMessage.contains(expected), error.getMessage)
          assert(!local.exists(output))
      finally local.delete(root, true)
    }
  }

  test("publication leaves no success marker when companion metadata readback fails") {
    val fs = new MetadataFileSystem:
      override def getXAttrs(path: Path): java.util.Map[String, Array[Byte]] =
        if path.getName.endsWith(".sources.json") then java.util.Map.of()
        else super.getXAttrs(path)
    fs.initialize(URI.create("file:///"), new Configuration())
    val root = new Path(Files.createTempDirectory("spark-cloud-lineage-readback-").toUri)
    Using.resource(fs) { local =>
      try
        val stage = new Path(root, "staging")
        val output = new Path(root, "published")
        val inputRuns = Vector.tabulate(38)(n => f"run:$n%032x")
        stageEmptyShard(local, stage, inputRuns, inputRuns)
        val error = intercept[IllegalArgumentException] {
          CloudExportPublication.publish(local, stage, local, output, Set(manifestName), baseUri)
        }
        assert(
          error.getMessage.contains(
            s"embedding metadata mismatch at ${new Path(output, s"$shard.sources.json")}"
          )
        )
        assert(!local.exists(new Path(output, "_SUCCESS")))
      finally local.delete(root, true)
    }
  }

  test("cloud publication rejects S3 or a metadata connector without conditional create support") {
    val unsupported = new RawLocalFileSystem:
      override def getUri: URI = URI.create("s3a://fixture/")
      override def hasPathCapability(path: Path, capability: String): Boolean = false
    val nonexclusive = new MetadataFileSystem:
      override def hasPathCapability(path: Path, capability: String): Boolean = capability == header
    val path = new Path("s3a://fixture/export")
    for (fs, option) <- Vector(
        unsupported -> "fs.s3a.create.header",
        nonexclusive -> "fs.option.create.conditional.overwrite"
      )
    do
      Using.resource(fs) { target =>
        val error = intercept[IllegalArgumentException] {
          CloudExportPublication.publish(target, path, target, path, Set.empty, "s3://fixture")
        }
        assert(error.getMessage.contains(s"S3 export requires $option"))
      }
  }

  test("a failed inventory upload leaves copied payloads without a success marker") {
    val fs = new RawLocalFileSystem:
      override def create(path: Path, overwrite: Boolean): FSDataOutputStream =
        if path.getName == "_publication-index.ndjson" && path.getParent.getName == "published"
        then throw IOException("fixture inventory write failure")
        super.create(path, overwrite)
    fs.initialize(URI.create("file:///"), new Configuration())
    val root = new Path(Files.createTempDirectory("spark-cloud-publication-").toUri)
    Using.resource(fs) { local =>
      try
        val stage = new Path(root, "staging")
        val output = new Path(root, "published")
        val metadata = "_run-manifest.json"
        val required = Set(metadata)
        CloudExportPublication.writeText(local, new Path(stage, metadata), "manifest")
        CloudExportPublication.writeText(local, new Path(stage, "parquet/part-00000"), "payload")
        val failure = intercept[IOException] {
          CloudExportPublication.publish(local, stage, local, output, required, "s3://fixture")
        }
        assertEquals(failure.getMessage, "fixture inventory write failure")
        assert(local.exists(new Path(output, "parquet/part-00000")))
        assert(!local.exists(new Path(output, "_SUCCESS")))
        val incomplete = intercept[IllegalArgumentException] {
          CloudExportPublication.verify(local, output, required, "s3://fixture")
        }
        assert(incomplete.getMessage.contains("incomplete cloud export"))
      finally local.delete(root, true)
    }
  }
