package scholarchain.hadoop

import java.net.URLClassLoader
import java.nio.file.{Files, Paths}
import java.security.MessageDigest
import java.util.HexFormat
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.fs.viewfs.ConfigUtil
import scala.jdk.CollectionConverters.*
import scala.util.Using
import scholarchain.core.model.{CoauthorPairCandidateV3, RunManifest}
import scholarchain.core.wire.Wire
import scholarchain.hadoop.graphoutput.BoundedDblpGraphPipeline

class BoundedDblpGraphPipelineSuite extends munit.FunSuite:
  import HadoopTestSupport.*

  // The generated 64 MiB stream runs four local Hadoop jobs.
  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(10, "min")

  private val sampleSha256 = "60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f"

  private def sha256(bytes: Array[Byte]): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

  private def cliArgs(
      input: java.nio.file.Path,
      output: String,
      codeVersion: String = "test"
  ): Array[String] =
    Array(
      "--input",
      input.toUri.toASCIIString,
      "--source-sha256",
      sha256(Files.readAllBytes(input)),
      "--output-base",
      output,
      "--snapshot-label",
      "sample",
      "--code-version",
      codeVersion
    )

  private def withCliConf(workspace: java.nio.file.Path, conf: Configuration)(test: => Unit): Unit =
    Using.resource(Files.newOutputStream(workspace.resolve("core-site.xml")))(conf.writeXml(_))
    val thread = Thread.currentThread()
    val context = thread.getContextClassLoader
    Using.resource(new URLClassLoader(Array(workspace.toUri.toURL), context)) { loader =>
      thread.setContextClassLoader(loader)
      try test
      finally thread.setContextClassLoader(context)
    }

  private def withFallbackStaging(test: (java.nio.file.Path, java.nio.file.Path) => Unit): Unit =
    val workspace = tempDir("bounded-dblp-viewfs-fallback")
    val fallback = Files.createDirectory(workspace.resolve("fallback"))
    val overlay = Files.createDirectory(workspace.resolve("overlay"))
    val output = Files.createDirectory(fallback.resolve("target"))
    val conf = localConf(workspace)
    conf.setBoolean("fs.viewfs.impl.disable.cache", true)
    ConfigUtil.addLinkFallback(conf, "receipt-fallback", fallback.toUri)
    ConfigUtil.addLink(conf, "receipt-fallback", "/target/overlay", overlay.toUri)
    withCliConf(workspace, conf)(test(workspace, output))

  test("the CLI writes a create-only receipt binding every reconciled Hadoop stage") {
    val workspace = tempDir("bounded-dblp-cli")
    val output = workspace.resolve("out")
    val receiptFile = workspace.resolve("driver result.json")
    val args = cliArgs(sampleXml, output.toUri.toASCIIString)
    BoundedDblpGraphPipeline.main(args ++ Array("--result-file", receiptFile.toString))

    val receipt = ujson.read(Files.readAllBytes(receiptFile))
    val stages = receipt("stages").arr.toVector
    val names = Vector(
      "J01-dblp-extract",
      "J07-publication-team",
      "J08-coauthor-pair-expansion",
      "J09-graph-candidate-export"
    )
    assertEquals(stages.map(_("jobName").str), names)
    val runIds = stages.map(_("runId").str)
    val parents = Vector(Vector.empty, Vector(runIds(0)), Vector(runIds(1)), runIds.take(3))
    val expectedStages = stages.indices.map { index =>
      val uri = java.net.URI.create(stages(index)("path").str)
      val dir = Paths.get(uri)
      val manifestBytes = Files.readAllBytes(dir.resolve("_run-manifest.json"))
      val receiptBytes = Files.readAllBytes(dir.resolve("_bounded-hadoop-receipt.json"))
      val manifest = Wire
        .readValidated[RunManifest](
          new String(manifestBytes, java.nio.charset.StandardCharsets.UTF_8)
        )
        .fold(error => fail(error.message), identity)
      assertEquals(
        dir,
        output
          .resolve("snapshot=dblp.sample")
          .resolve(s"run_id=${manifest.runId.stripPrefix("run:")}")
          .resolve(names(index))
      )
      assertEquals(manifest.inputRunIds, parents(index))
      assertEquals(manifest.codeVersion, "test")
      ujson.Obj(
        "jobName" -> names(index),
        "path" -> uri.toASCIIString,
        "runId" -> manifest.runId,
        "inputRunIds" -> ujson.Arr.from(parents(index)),
        "manifestSha256" -> sha256(manifestBytes),
        "receiptSha256" -> sha256(receiptBytes)
      )
    }
    assertEquals(
      receipt,
      ujson.Obj(
        "version" -> 1,
        "sourceSha256" -> sampleSha256,
        "codeVersion" -> "test",
        "j09ManifestSha256" -> expectedStages.last("manifestSha256"),
        "stages" -> ujson.Arr.from(expectedStages)
      )
    )
    val j09 = Paths.get(java.net.URI.create(stages.last("path").str))
    val counters = ujson.read(Files.readAllBytes(j09.resolve("_counters.json")))
    assertEquals(counters("ACCEPTED_RECORDS").num, 264.0)
    assertEquals(counters.obj.get("REJECTED_RECORDS").fold(0.0)(_.num), 0.0)
    assertEquals(sortedPartLines(j09.resolve("pairs")).size, 107)

    val replay = workspace.resolve("replay.json")
    BoundedDblpGraphPipeline.main(args ++ Array("--result-file", replay.toString))
    val receiptBytes = Files.readAllBytes(receiptFile).toVector
    assertEquals(Files.readAllBytes(replay).toVector, receiptBytes)
    BoundedDblpGraphPipeline.main(args)
    val existing = intercept[IllegalArgumentException] {
      BoundedDblpGraphPipeline.main(args ++ Array("--result-file", receiptFile.toString))
    }
    assert(existing.getMessage.contains("result file already exists"))
    assertEquals(Files.readAllBytes(receiptFile).toVector, receiptBytes)

    val stageReceipt = j09.resolve("_bounded-hadoop-receipt.json")
    val reformattedBytes = Files.readAllBytes(stageReceipt) ++ Array(10.toByte)
    val hadoopPath = new Path(stageReceipt.toUri)
    val fs = hadoopPath.getFileSystem(localConf(workspace))
    Using.resource(fs.create(hadoopPath, true))(_.write(reformattedBytes))
    val reformatted = workspace.resolve("reformatted.json")
    BoundedDblpGraphPipeline.main(args ++ Array("--result-file", reformatted.toString))
    val reencoded = ujson.read(Files.readAllBytes(reformatted))
    assertEquals(reencoded("stages").arr.last("receiptSha256").str, sha256(reformattedBytes))
    assertEquals(reencoded("j09ManifestSha256"), receipt("j09ManifestSha256"))

    Files.delete(stageReceipt)
    val failed = workspace.resolve("failed.json")
    val error = intercept[IllegalStateException] {
      BoundedDblpGraphPipeline.main(args ++ Array("--result-file", failed.toString))
    }
    assert(error.getMessage.contains("missing _bounded-hadoop-receipt.json"))
    assert(!Files.exists(failed))
  }

  test("the CLI keeps result files outside reserved local staging paths") {
    val workspace = tempDir("bounded-dblp-reserved-paths")
    val output = Files.createDirectory(workspace.resolve("out"))
    val sourceDir = Files.createDirectory(output.resolve("_bounded-source"))
    val args = cliArgs(sampleXml, output.toUri.toASCIIString)
    Vector(output.resolve("_bounded-dblp.lock"), sourceDir.resolve("input.pending")).foreach {
      destination =>
        val error = intercept[IllegalArgumentException] {
          BoundedDblpGraphPipeline.main(args ++ Array("--result-file", destination.toString))
        }
        assert(error.getMessage.contains("result file must be outside local Hadoop staging"))
        assert(!Files.exists(destination))
        assert(!Files.exists(output.resolve("snapshot=dblp.sample")))
    }
  }

  test("the CLI protects older stage inventories from a new code version") {
    val workspace = tempDir("bounded-dblp-previous-version")
    val output = workspace.resolve("out")
    val prior = BoundedDblpGraphPipeline.run(
      BoundedDblpGraphPipeline.Spec(
        new Path(sampleXml.toUri),
        sampleSha256,
        new Path(output.toUri),
        "sample",
        "old"
      ),
      localConf(workspace)
    )
    val priorJ09 = Paths.get(prior.j09.path.toUri)
    val alias = Files.createSymbolicLink(workspace.resolve("stage-alias"), priorJ09)
    val destination = alias.resolve("result.json")
    val args = cliArgs(sampleXml, output.toUri.toASCIIString, "new")
    val before = Using.resource(Files.list(priorJ09.getParent.getParent))(_.count())
    val error = intercept[IllegalArgumentException] {
      BoundedDblpGraphPipeline.main(args ++ Array("--result-file", destination.toString))
    }
    assert(error.getMessage.contains("result file must be outside local Hadoop staging"))
    assert(!Files.exists(destination))
    val after = Using.resource(Files.list(priorJ09.getParent.getParent))(_.count())
    assertEquals(after, before)
  }

  test("the CLI resolves effective local ViewFS staging before creating a receipt") {
    val workspace = tempDir("bounded-dblp-viewfs")
    val mountTarget = Files.createDirectory(workspace.resolve("backing"))
    val output = Files.createDirectory(mountTarget.resolve("out"))
    val conf = localConf(workspace)
    conf.setBoolean("fs.viewfs.impl.disable.cache", true)
    ConfigUtil.addLink(conf, "receipt-test", "/mount", mountTarget.toUri)
    withCliConf(workspace, conf) {
      val destination = output.resolve("result.json")
      val args = cliArgs(sampleXml, "viewfs://receipt-test/mount/out")
      val error = intercept[IllegalArgumentException] {
        BoundedDblpGraphPipeline.main(args ++ Array("--result-file", destination.toString))
      }
      assert(error.getMessage.contains("result file must be outside local Hadoop staging"))
      assert(!Files.exists(destination))
      assert(!Files.exists(output.resolve("_bounded-source")))

      val externalReceipt = workspace.resolve("result.json")
      BoundedDblpGraphPipeline.main(args ++ Array("--result-file", externalReceipt.toString))
      val receipt = ujson.read(Files.readAllBytes(externalReceipt))
      assertEquals(receipt("version").num, 1.0)
      assertEquals(receipt("stages").arr.size, 4)
      assert(receipt("stages").arr.forall(_("path").str.startsWith("viewfs://receipt-test/")))
    }
  }

  test("the CLI writes an external receipt when ViewFS falls back below a virtual staging root") {
    withFallbackStaging { (_, output) =>
      val staging = "viewfs://receipt-fallback/target"
      val destination = output.getParent.resolve("result.json")
      BoundedDblpGraphPipeline.main(
        cliArgs(sampleXml, staging, "old") ++ Array("--result-file", destination.toString)
      )
      val receipt = ujson.read(Files.readAllBytes(destination))
      val stages = receipt("stages").arr.toVector
      assertEquals(receipt("version").num, 1.0)
      assertEquals(stages.size, 4)
      assert(stages.forall(_("path").str.startsWith(staging + "/")))
      val relativeJ09 = stages.last("path").str.stripPrefix(staging + "/")
      val prior = output.resolve(relativeJ09)
      assertEquals(sortedPartLines(prior.resolve("pairs")).size, 107)

      val priorReceipt = Files.readAllBytes(prior.resolve("_bounded-hadoop-receipt.json")).toVector
      val priorRuns = prior.getParent.getParent
      val count = Using.resource(Files.list(priorRuns))(_.count())
      val rejected = prior.resolve("result.json")
      val error = intercept[IllegalArgumentException] {
        BoundedDblpGraphPipeline.main(
          cliArgs(sampleXml, staging, "new") ++ Array("--result-file", rejected.toString)
        )
      }
      assert(error.getMessage.contains("result file must be outside local Hadoop staging"))
      assert(!Files.exists(rejected))
      assertEquals(Using.resource(Files.list(priorRuns))(_.count()), count)
      assertEquals(
        Files.readAllBytes(prior.resolve("_bounded-hadoop-receipt.json")).toVector,
        priorReceipt
      )
    }
  }

  test("the CLI rejects ViewFS fallback lock and cache paths before staging") {
    withFallbackStaging { (_, output) =>
      val args = cliArgs(sampleXml, "viewfs://receipt-fallback/target")
      val lock = output.resolve("_bounded-dblp.lock")
      val source = output.resolve("_bounded-source")
      def reject(destination: java.nio.file.Path): Unit =
        val error = intercept[IllegalArgumentException] {
          BoundedDblpGraphPipeline.main(args ++ Array("--result-file", destination.toString))
        }
        assert(error.getMessage.contains("result file must be outside local Hadoop staging"))
        assert(!Files.exists(destination))
        assert(!Files.exists(lock))
        assert(!Files.exists(output.resolve("snapshot=dblp.sample")))

      reject(lock)
      assert(!Files.exists(source))
      Files.createDirectory(source)
      reject(source.resolve("input.pending"))
      assertEquals(Using.resource(Files.list(source))(_.count()), 0L)
    }
  }

  test("an empty DBLP input or result path cannot produce a driver receipt") {
    val workspace = tempDir("bounded-dblp-empty-cli")
    val empty = Files.createFile(workspace.resolve("empty.xml"))
    val output = workspace.resolve("out")
    val receipt = workspace.resolve("result.json")
    val emptyPath = intercept[IllegalArgumentException] {
      BoundedDblpGraphPipeline.main(
        cliArgs(sampleXml, output.toUri.toASCIIString) ++ Array("--result-file", "")
      )
    }
    assert(emptyPath.getMessage.contains("result file path is empty"))
    assert(!Files.exists(output))
    val emptyInput = intercept[IllegalArgumentException] {
      BoundedDblpGraphPipeline.main(
        cliArgs(empty, output.toUri.toASCIIString) ++ Array("--result-file", receipt.toString)
      )
    }
    assert(emptyInput.getMessage.contains("invalid bounded DBLP input"))
    assert(!Files.exists(receipt))
  }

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

  test("the input bound is the signed bytes, rejected above it and capped at 512 MiB") {
    val workspace = tempDir("bounded-dblp-bound")
    val size = Files.size(sampleXml)
    def spec(bound: Long) = BoundedDblpGraphPipeline.Spec(
      new Path(sampleXml.toUri),
      sampleSha256,
      new Path(workspace.resolve(s"out-$bound").toUri),
      "sample",
      "test",
      maxInputBytes = bound
    )
    val over = intercept[IllegalArgumentException] {
      BoundedDblpGraphPipeline.run(spec(size - 1), localConf(workspace))
    }
    assert(over.getMessage.contains(s"exceeds the ${size - 1} byte bound"))
    assert(!Files.exists(workspace.resolve(s"out-${size - 1}/snapshot=dblp.sample")))
    intercept[IllegalArgumentException](spec(0))
    intercept[IllegalArgumentException](spec(BoundedDblpGraphPipeline.MaxSourceLimit + 1))
    assertEquals(spec(BoundedDblpGraphPipeline.MaxSourceLimit).maxInputBytes, 512L << 20)
    val ok = BoundedDblpGraphPipeline.run(spec(size), localConf(workspace))
    assertEquals(ok.j09.count(scholarchain.hadoop.common.JobCounter.RejectedRecords), 0L)
  }

  test("a generated DBLP stream above 64 MiB runs through the streaming splits") {
    val workspace = tempDir("bounded-dblp-large")
    try
      val input = workspace.resolve("large.xml")
      val digest = MessageDigest.getInstance("SHA-256")
      val limit = BoundedDblpGraphPipeline.DefaultSourceLimit
      var works = 0L
      Using.resource(
        new java.security.DigestOutputStream(
          new java.io.BufferedOutputStream(Files.newOutputStream(input), 1 << 16),
          digest
        )
      ) { out =>
        def put(text: String): Unit =
          out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))
        put("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<dblp>\n")
        var bytes = 0L
        while bytes <= limit do
          val i = works
          val record =
            s"""<article mdate="2024-01-01" key="journals/syn/W$i" publtype="informal">
               |<author>Synthetic Author ${i % 5000}</author>
               |<author>Synthetic Author ${(i + 1) % 5000 + 5000}</author>
               |<title>Synthetic generated work number $i for the streaming reader test padding padding padding padding padding padding padding.</title>
               |<pages>1-10</pages><year>2020</year><volume>1</volume><journal>Syn J</journal>
               |<ee>https://doi.org/10.1000/syn.$i</ee><url>db/journals/syn/syn1.html#W$i</url>
               |</article>
               |""".stripMargin
          put(record)
          bytes += record.length
          works += 1
        put("</dblp>\n")
      }
      assert(Files.size(input) > limit)
      val sha = HexFormat.of().formatHex(digest.digest())
      val bound = Files.size(input)
      val tooSmall = intercept[IllegalArgumentException] {
        BoundedDblpGraphPipeline.run(
          BoundedDblpGraphPipeline.Spec(
            new Path(input.toUri),
            sha,
            new Path(workspace.resolve("rejected").toUri),
            "large",
            "test"
          ),
          localConf(workspace)
        )
      }
      assert(tooSmall.getMessage.contains("byte bound"))
      val result = BoundedDblpGraphPipeline.run(
        BoundedDblpGraphPipeline.Spec(
          new Path(input.toUri),
          sha,
          new Path(workspace.resolve("out").toUri),
          "large",
          "test",
          maxInputBytes = bound
        ),
        localConf(workspace)
      )
      val j01 = result.stages.head
      import scholarchain.hadoop.common.JobCounter.*
      assertEquals(j01.count(AcceptedRecords), works)
      assertEquals(j01.count(RejectedRecords), 0L)
      assertEquals(result.j09.count(RejectedRecords), 0L)
    finally
      Files.walk(workspace).sorted(java.util.Comparator.reverseOrder()).forEach(Files.delete(_))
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
