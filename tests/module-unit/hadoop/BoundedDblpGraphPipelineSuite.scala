package scholarchain.hadoop

import java.nio.file.{Files, Paths}
import java.security.MessageDigest
import java.util.HexFormat
import org.apache.hadoop.fs.Path
import scala.jdk.CollectionConverters.*
import scala.util.Using
import scholarchain.core.model.{CoauthorPairCandidateV3, RunManifest}
import scholarchain.core.wire.Wire
import scholarchain.hadoop.graphoutput.BoundedDblpGraphPipeline

class BoundedDblpGraphPipelineSuite extends munit.FunSuite:
  import HadoopTestSupport.*

  private val sampleSha256 = "60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f"

  private def sha256(bytes: Array[Byte]): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

  test("bounded DBLP XML runs J01, J07, J08 and J09 and reuses checked outputs") {
    val workspace = tempDir("bounded-dblp-graph")
    val conf = localConf(workspace)
    val spec = BoundedDblpGraphPipeline.Spec(
      new Path(sampleXml.toUri),
      sampleSha256,
      new Path(workspace.resolve("out").toUri),
      "sample",
      "test"
    )
    val result = BoundedDblpGraphPipeline.run(spec, conf)
    assertEquals(
      result.stages.map(_.manifest.jobName),
      Vector(
        "J01-dblp-extract",
        "J07-publication-team",
        "J08-coauthor-pair-expansion",
        "J09-graph-candidate-export"
      )
    )
    assert(result.stages.forall(!_.skipped))
    val dir = Paths.get(result.j09.path.toUri)
    val manifestFile = dir.resolve("_run-manifest.json")
    val manifest = Wire
      .readValidated[RunManifest](Files.readString(manifestFile))
      .fold(error => fail(error.message), identity)
    assertEquals(manifest.parameters("sourceInputSha256"), sampleSha256)
    assertEquals(manifest.inputRunIds, result.stages.dropRight(1).map(_.manifest.runId))
    assertEquals(manifest.inputSnapshotIds, Vector("snapshot:dblp:sample"))
    assertEquals(result.j09ManifestSha256, sha256(Files.readAllBytes(manifestFile)))
    val pairs = sortedPartLines(dir.resolve("pairs"))
    assertEquals(pairs.size, 107)
    assert(pairs.forall(line => Wire.readValidated[CoauthorPairCandidateV3](line).isRight))
    assert(sortedPartLines(dir.resolve("decisions")).isEmpty)
    val rerun = BoundedDblpGraphPipeline.run(spec, conf)
    assert(rerun.stages.forall(_.skipped))
    assertEquals(rerun.j09ManifestSha256, result.j09ManifestSha256)
    assertEquals(conf.get("mapreduce.framework.name"), "local")
  }

  test("the source pin rejects a mismatched XML file before creating Hadoop job outputs") {
    val workspace = tempDir("bounded-dblp-wrong-input")
    val output = workspace.resolve("out")
    val spec = BoundedDblpGraphPipeline.Spec(
      new Path(sampleXml.toUri),
      "0" * 64,
      new Path(output.toUri),
      "sample",
      "test"
    )
    val error = intercept[IllegalArgumentException] {
      BoundedDblpGraphPipeline.run(spec, localConf(workspace))
    }
    assert(error.getMessage.contains("source SHA-256 mismatch"))
    assert(!Files.exists(output.resolve("snapshot=dblp.sample")))
  }

  test("a URI-encoded Hadoop glob in the output base is rejected before staging") {
    val workspace = tempDir("bounded-dblp-glob-base")
    val output = workspace.resolve("run[1]")
    val spec = BoundedDblpGraphPipeline.Spec(
      new Path(sampleXml.toUri),
      sampleSha256,
      new Path(output.toUri),
      "sample",
      "test"
    )
    val error = intercept[IllegalArgumentException] {
      BoundedDblpGraphPipeline.run(spec, localConf(workspace))
    }
    assert(error.getMessage.contains("glob or path separator characters in output base"))
    assert(!Files.exists(output))
  }

  test("cached J09 rejects missing or changed pair parts and a missing receipt") {
    val workspace = tempDir("bounded-dblp-cached-pairs")
    val conf = localConf(workspace)
    val spec = BoundedDblpGraphPipeline.Spec(
      new Path(sampleXml.toUri),
      sampleSha256,
      new Path(workspace.resolve("out").toUri),
      "sample",
      "test"
    )
    def run() = BoundedDblpGraphPipeline.run(spec, conf)
    val dir = Paths.get(run().j09.path.toUri)
    val parts = Using.resource(Files.list(dir.resolve("pairs"))) { files =>
      files.iterator().asScala.filter(_.getFileName.toString.startsWith("part-")).toVector
    }
    assert(parts.size > 1, "one removal must leave the pairs partition nonempty")
    val part = parts.head
    val hidden = workspace.resolve(part.getFileName)
    Files.move(part, hidden)
    try
      val error = intercept[IllegalStateException](run())
      assert(error.getMessage.contains("checksum or layout mismatch"))
      assert(error.getMessage.contains(part.getFileName.toString))
    finally Files.move(hidden, part)

    val bytes = Files.readAllBytes(part)
    val changed = bytes.clone()
    changed(changed.length - 1) = (changed.last ^ 1).toByte
    val hadoopPart = new Path(part.toUri)
    val fs = hadoopPart.getFileSystem(conf)
    def write(content: Array[Byte]): Unit =
      Using.resource(fs.create(hadoopPart, true))(_.write(content))
    write(changed)
    try
      val error = intercept[IllegalStateException](run())
      assert(error.getMessage.contains("checksum or layout mismatch"))
    finally write(bytes)

    Files.delete(dir.resolve("_bounded-hadoop-receipt.json"))
    val error = intercept[IllegalStateException](run())
    assert(error.getMessage.contains("missing _bounded-hadoop-receipt.json"))
  }
