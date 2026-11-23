package scholarchain.hadoop

import java.nio.file.{Files, Paths}
import java.nio.charset.StandardCharsets.UTF_8
import java.util.zip.GZIPOutputStream
import scala.jdk.CollectionConverters.*
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import scholarchain.hadoop.common.LocalOutputReceipt
import scholarchain.hadoop.graphoutput.{GraphCandidateExportJob, LocalBoundedPipeline}
import scholarchain.core.ids.IdHash

class GraphExportSuite extends munit.FunSuite:
  import HadoopTestSupport.*

  private val chenWork = "work:dblp:conf/dac/ChenW97"

  private def partContaining(dir: java.nio.file.Path, text: String): java.nio.file.Path =
    val files = Files.list(dir)
    try
      files
        .iterator()
        .asScala
        .find { file =>
          file.getFileName.toString.startsWith("part-") && gunzip(file).contains(text)
        }
        .get
    finally files.close()

  private def writePart(file: java.nio.file.Path, rows: String, conf: Configuration): Unit =
    val path = new Path(file.toUri)
    val gzip = new GZIPOutputStream(path.getFileSystem(conf).create(path, true))
    try gzip.write(rows.getBytes(UTF_8))
    finally gzip.close()

  private def changeChenYear(
      stage: LocalBoundedPipeline.Stage,
      name: String,
      conf: Configuration
  ): Unit =
    val part = partContaining(Paths.get(stage.dir.toUri).resolve(name), chenWork)
    val text = gunzip(part)
    val rows = text.linesIterator
      .map { row =>
        val json = ujson.read(row)
        if json("workId").str == chenWork then
          assertEquals(json("year").num, 1997.0)
          json("year") = 1998
          ujson.write(json)
        else row
      }
      .mkString("", "\n", "\n")
    writePart(part, rows, conf)

  private def chenYear(exportStage: LocalBoundedPipeline.Stage, name: String): Double =
    val dir = Paths.get(exportStage.dir.toUri).resolve(name)
    val years = partLines(dir)
      .map(ujson.read(_))
      .filter(_("workId").str == chenWork)
      .map(_("year").num)
      .distinct
    assertEquals(years.size, 1, name)
    years.head

  test("J09 rejects malformed and unsupported inputs") {
    assert(GraphCandidateExportJob.classify("not-json").isLeft)
    assert(
      GraphCandidateExportJob.classify("{\"recordType\":\"unknown\",\"schemaVersion\":1}").isLeft
    )
  }

  test("J09 writes one versioned reject for every invalid line") {
    val work = tempDir("graph-reject").toRealPath()
    val input = work.resolve("input.jsonl")
    Files.writeString(input, "bad\n{\"recordType\":\"unknown\"}\n")
    val path = new Path(input.toUri)
    val spec = GraphCandidateExportJob.Spec(
      Vector(path),
      new Path(work.resolve("output").toUri),
      "sample",
      "test",
      IdHash.textHash("cfg"),
      Vector.empty,
      LocalBoundedPipeline.fingerprint(Vector(path)),
      Vector("snapshot:dblp:sample")
    )
    val result = GraphCandidateExportJob.run(spec, localConf(work))
    assertEquals(result.counters.toMap.apply("REJECTED_RECORDS"), 2L)
    assertEquals(result.counters.toMap.apply("REJECTS_WRITTEN"), 2L)
    assertEquals(partLines(Paths.get(result.jobDir.toUri).resolve("rejects")).size, 2)
  }

  test("input content, empty pairs, and explicit extra file identity survive local reruns") {
    val work = tempDir("bounded-identities").toRealPath()
    val input = work.resolve("input.xml")
    val out = new Path(work.resolve("output").toUri)
    val conf = localConf(work)
    def xml(title: String, author: String) =
      s"<dblp><article key=\"journals/x/a\"><author>$author</author>" +
        s"<title>$title</title><year>2020</year></article></dblp>"
    Files.writeString(input, xml("First", "A Person"))
    val first = LocalBoundedPipeline.run(new Path(input.toUri), out, conf)
    val firstDir = Paths.get(first.jobs.last._2.toUri)
    assertEquals(partLines(firstDir.resolve("pairs")).size, 0)
    assert(partLines(firstDir.resolve("works")).head.contains("First"))
    val repeated = LocalBoundedPipeline.run(new Path(input.toUri), out, conf)
    assertEquals(repeated.jobs.last._2, first.jobs.last._2)
    Files.writeString(input, xml("Second", "A Person"))
    val second = LocalBoundedPipeline.run(new Path(input.toUri), out, conf)
    assertNotEquals(first.jobs.head._2, second.jobs.head._2)
    assert(partLines(Paths.get(second.jobs.last._2.toUri).resolve("works")).head.contains("Second"))
    val a = work.resolve("a.jsonl"); val b = work.resolve("b.jsonl")
    Files.writeString(a, "bad\n"); Files.writeString(b, "bad\n")
    def withExtra(p: java.nio.file.Path) = LocalBoundedPipeline.run(
      new Path(input.toUri),
      out,
      conf,
      Vector(new Path(p.toUri)),
      Vector("snapshot:openalex:sample")
    )
    val ar = withExtra(a); val br = withExtra(b)
    assertNotEquals(ar.jobs.last._2, br.jobs.last._2)
    val rejectA = partLines(Paths.get(ar.jobs.last._2.toUri).resolve("rejects")).head
    val rejectB = partLines(Paths.get(br.jobs.last._2.toUri).resolve("rejects")).head
    assert(rejectA.contains("a.jsonl")); assert(rejectB.contains("b.jsonl"))
    val da = Files.createDirectory(work.resolve("dir-a"))
    val db = Files.createDirectory(work.resolve("dir-b"))
    Files.writeString(da.resolve("part"), "bad\n")
    Files.writeString(db.resolve("part"), "bad\n")
    assertNotEquals(
      LocalBoundedPipeline.fingerprint(Vector(new Path(da.toUri)), 0),
      LocalBoundedPipeline.fingerprint(Vector(new Path(db.toUri)), 0)
    )
  }

  test("J09 manifest declares the supplied OpenAlex input snapshot") {
    val work = tempDir("graph-snapshot").toRealPath()
    val fixture = repoRoot.resolve("tests/module-unit/core/resources/wire/Topic.v1.json")
    val input = work.resolve("topic.jsonl")
    Files.writeString(input, ujson.write(ujson.read(Files.readString(fixture))) + "\n")
    val path = new Path(input.toUri)
    val spec = GraphCandidateExportJob.Spec(
      Vector(path),
      new Path(work.resolve("out").toUri),
      "export",
      "test",
      IdHash.textHash("cfg"),
      Vector.empty,
      LocalBoundedPipeline.fingerprint(Vector(path)),
      Vector("snapshot:openalex:2026-10-14")
    )
    val result = GraphCandidateExportJob.run(spec, localConf(work))
    val manifest = Files.readString(Paths.get(result.jobDir.toUri).resolve("_run-manifest.json"))
    assertEquals(
      ujson.read(manifest)("inputSnapshotIds").arr.map(_.str).toVector,
      Vector("snapshot:openalex:2026-10-14")
    )
    assertEquals(partLines(Paths.get(result.jobDir.toUri).resolve("topics")).size, 1)
    val other = spec.copy(inputSnapshotIds = Vector("snapshot:openalex:another"))
    assertNotEquals(spec.runId, other.runId)
  }

  test("P04-B9 local input symlinks fail before any job is published") {
    val work = tempDir("bounded-symlink").toRealPath()
    val target = Files.createDirectory(work.resolve("target"))
    Files.writeString(target.resolve("input.xml"), "<dblp/>")
    val link = Files.createSymbolicLink(work.resolve("alias"), target)
    val out = work.resolve("out")
    val conf = localConf(work)
    val error = intercept[IllegalArgumentException] {
      LocalBoundedPipeline.run(new Path(link.toUri), new Path(out.toUri), conf)
    }
    assert(error.getMessage.contains("P04-B9"))
    assert(!Files.exists(out))
    val nested = Files.createDirectory(work.resolve("nested"))
    Files.createSymbolicLink(nested.resolve("input.xml"), target.resolve("input.xml"))
    val extraError = intercept[IllegalArgumentException] {
      LocalBoundedPipeline.run(
        new Path(sampleXml.toUri),
        new Path(out.toUri),
        conf,
        Vector(new Path(nested.toUri)),
        Vector("snapshot:openalex:sample")
      )
    }
    assert(extraError.getMessage.contains("P04-B9"))
    assert(!Files.exists(out))
    val ancestorError = intercept[IllegalArgumentException] {
      LocalBoundedPipeline.run(new Path(link.resolve("input.xml").toUri), new Path(out.toUri), conf)
    }
    assert(ancestorError.getMessage.contains("P04-B9"))
    assert(!Files.exists(out))
  }

  test("P04-B9 rejects a literal glob path before running local jobs") {
    val work = tempDir("bounded-glob").toRealPath()
    val literal = Files.createDirectory(work.resolve("[ab]"))
    val input = Files.writeString(literal.resolve("input.xml"), "<dblp/>")
    val target = Files.createDirectory(work.resolve("target"))
    Files.writeString(target.resolve("input.xml"), "<dblp/>")
    Files.createSymbolicLink(work.resolve("b"), target)
    val output = work.resolve("out")
    val error = intercept[IllegalArgumentException] {
      LocalBoundedPipeline.run(new Path(input.toUri), new Path(output.toUri), localConf(work))
    }
    assert(error.getMessage.contains("P04-B9"))
    assert(!Files.exists(output))
  }

  test("P04-B10 detects missing cached blocking part files") {
    val work = tempDir("bounded-missing-blocks").toRealPath()
    val input = new Path(sampleXml.toUri)
    val output = new Path(work.resolve("out").toUri)
    val conf = localConf(work)
    val first = LocalBoundedPipeline.run(input, output, conf)
    val blockJob = first.jobs.find(_._1 == "J05").get
    assert(blockJob._3.toMap.apply("BLOCK_ENTRIES_WRITTEN") > 0L)
    val blocks = Paths.get(blockJob._2.toUri).resolve("blocks")
    val files = Files.list(blocks)
    try
      files.forEach { file =>
        if file.getFileName.toString.startsWith("part-") then Files.delete(file)
      }
    finally files.close()
    val error = intercept[IllegalStateException] {
      LocalBoundedPipeline.run(input, output, conf)
    }
    assert(error.getMessage.contains("blocks"))
  }

  test("a cached positive J04 subject output cannot feed an empty identifier stage") {
    val work = tempDir("bounded-missing-subjects").toRealPath()
    val input = new Path(sampleXml.toUri)
    val output = new Path(work.resolve("out").toUri)
    val conf = localConf(work)
    val first = LocalBoundedPipeline.run(input, output, conf)
    val subjects = first.stages.find(_.name == "J04:subjects").get
    val clean = Paths.get(subjects.dir.toUri).resolve("clean")
    assert(partLines(clean).nonEmpty)
    val files = Files.list(clean)
    try
      files
        .iterator()
        .asScala
        .filter(_.getFileName.toString.startsWith("part-"))
        .foreach(Files.delete)
    finally files.close()
    val error = intercept[IllegalStateException] {
      LocalBoundedPipeline.run(input, output, conf)
    }
    assert(error.getMessage.contains("clean"))
  }

  test("cached J09 fails when final typed pairs or rejects are missing") {
    val work = tempDir("bounded-missing-final").toRealPath()
    val input = new Path(sampleXml.toUri)
    val output = new Path(work.resolve("out").toUri)
    val extra = Files.writeString(work.resolve("extra.jsonl"), "bad\n")
    val conf = localConf(work)
    def run() = LocalBoundedPipeline.run(
      input,
      output,
      conf,
      Vector(new Path(extra.toUri)),
      Vector("snapshot:openalex:sample")
    )
    val first = run().stages.last
    assertEquals(first.count("REJECTS_WRITTEN"), 1L)
    assert(run().stages.forall(_.skipped))
    val dir = Paths.get(first.dir.toUri)
    assertEquals(partLines(dir.resolve("pairs")).size, 107)
    Vector("pairs", "rejects").foreach { name =>
      val partition = dir.resolve(name)
      val hidden = Files.createDirectory(dir.resolve(s"_$name"))
      val files = Files.list(partition)
      val parts = try
        files.iterator().asScala.filter(_.getFileName.toString.startsWith("part-")).toVector
      finally files.close()
      parts.foreach(part => Files.move(part, hidden.resolve(part.getFileName)))
      try
        val error = intercept[IllegalStateException](run())
        assert(error.getMessage.contains("J09"))
        assert(error.getMessage.contains(s"$name/part-"), error.getMessage)
      finally parts.foreach(part => Files.move(hidden.resolve(part.getFileName), part))
    }
  }

  test("cached J09 refuses a valid duplicate work substituted for a ChangJC12 pair") {
    val root = tempDir("bounded-substituted-pair").toRealPath()
    val input = new Path(sampleXml.toUri)
    val output = new Path(root.resolve("out").toUri)
    val conf = localConf(root)
    val samples = repoRoot.resolve("datasets/samples")
    val sources = Vector(
      ("openalex/openalex-works.jsonl", "openalex", "work"),
      ("openalex/openalex-authors.jsonl", "openalex", "author"),
      ("crossref/crossref-works.jsonl", "crossref", "work"),
      ("orcid", "orcid", "author")
    ).map { (path, source, mode) =>
      LocalBoundedPipeline.SourceInput(
        new Path(samples.resolve(path).toUri),
        source,
        mode,
        "sample"
      )
    }
    def run() = LocalBoundedPipeline.run(input, output, conf, sources = sources)

    val first = run()
    assertEquals(first.stages.size, 15)
    assertEquals(first.stages.last.count("ACCEPTED_RECORDS"), 747L)
    val replay = run()
    assert(replay.stages.forall(_.skipped))
    assertEquals(replay.jobs, first.jobs)
    val dir = Paths.get(first.stages.last.dir.toUri)
    val pair = partContaining(dir.resolve("pairs"), "ChangJC12")
    val pairRows = gunzip(pair).linesIterator.toVector
    val removeAt = pairRows.indexWhere(_.contains("ChangJC12"))
    val work = partContaining(dir.resolve("works"), chenWork)
    val workRows = gunzip(work).linesIterator.toVector
    writePart(pair, pairRows.patch(removeAt, Nil, 1).mkString("", "\n", "\n"), conf)
    writePart(work, (workRows :+ workRows.head).mkString("", "\n", "\n"), conf)
    assertEquals(partLines(dir.resolve("pairs")).size, 106)
    assertEquals(partLines(dir.resolve("works")).size, 65)

    val error = intercept[IllegalStateException](run())
    assert(error.getMessage.contains("J09"), error.getMessage)
    assert(error.getMessage.contains("pairs"), error.getMessage)
  }

  test("a same-count cached J07 team edit cannot publish mixed graph years") {
    val work = tempDir("bounded-changed-team").toRealPath()
    val input = new Path(sampleXml.toUri)
    val output = new Path(work.resolve("out").toUri)
    val conf = localConf(work)
    val first = LocalBoundedPipeline.run(input, output, conf)
    changeChenYear(first.stages.find(_.name == "J07").get, "teams", conf)
    val error = intercept[IllegalStateException] {
      val replay = LocalBoundedPipeline.run(input, output, conf)
      val stage = replay.stages.last
      fail(
        s"published work/team/pair years ${chenYear(stage, "works")}/" +
          s"${chenYear(stage, "teams")}/${chenYear(stage, "pairs")}"
      )
    }
    assert(error.getMessage.contains("J07"), error.getMessage)
    assert(error.getMessage.contains("teams"), error.getMessage)
  }

  test("a same-count cached J01 work edit fails at its producer boundary") {
    val work = tempDir("bounded-changed-work").toRealPath()
    val input = new Path(sampleXml.toUri)
    val output = new Path(work.resolve("out").toUri)
    val conf = localConf(work)
    val first = LocalBoundedPipeline.run(input, output, conf)
    changeChenYear(first.stages.head, "works", conf)
    val error = intercept[IllegalStateException](LocalBoundedPipeline.run(input, output, conf))
    assert(error.getMessage.contains("J01"), error.getMessage)
    assert(error.getMessage.contains("works"), error.getMessage)
  }

  test("missing receipts or completion metadata fail without rewriting the cached stage") {
    val work = tempDir("bounded-incomplete-cache").toRealPath()
    val input = new Path(sampleXml.toUri)
    val output = new Path(work.resolve("out").toUri)
    val conf = localConf(work)
    def run() = LocalBoundedPipeline.run(input, output, conf)
    val first = run()
    val dir = Paths.get(first.stages.find(_.name == "J06").get.dir.toUri)
    val receipt = "_local-output-receipt.json"
    val manifest = Files.readString(dir.resolve("_run-manifest.json"))
    Vector(receipt, "_SUCCESS", "_run-manifest.json", "_counters.json").foreach { name =>
      val artifact = dir.resolve(name)
      val moved = Files.move(artifact, work.resolve(name))
      try
        val error = intercept[IllegalStateException](run())
        assert(error.getMessage.contains("J06"), error.getMessage)
        assert(error.getMessage.contains(name), error.getMessage)
        assert(!Files.exists(artifact), name)
      finally Files.move(moved, artifact)
    }
    val counters = dir.resolve("_counters.json")
    val original = Files.readAllBytes(counters)
    Files.writeString(counters, Files.readString(counters) + "\n")
    try
      val error = intercept[IllegalStateException](run())
      assert(error.getMessage.contains("_counters.json"), error.getMessage)
    finally Files.write(counters, original)
    assertEquals(Files.readString(dir.resolve("_run-manifest.json")), manifest)
    assert(run().stages.forall(_.skipped))
  }

  test("a concurrent bounded invocation cannot use the same local output base") {
    val work = tempDir("bounded-output-lock").toRealPath()
    val output = work.resolve("out")
    LocalOutputReceipt.withOutputLock(output) {
      val error = intercept[IllegalStateException] {
        LocalBoundedPipeline.run(new Path(sampleXml.toUri), new Path(output.toUri), localConf(work))
      }
      assert(error.getMessage.contains("already using"), error.getMessage)
      assert(!Files.exists(output.resolve("snapshot=dblp.sample")))
    }
    assertEquals(LocalOutputReceipt.withOutputLock(output)("acquired"), "acquired")
  }

  test("cached outputs reject extra visible files before export") {
    val work = tempDir("bounded-extra-file").toRealPath()
    val input = new Path(sampleXml.toUri)
    val output = new Path(work.resolve("out").toUri)
    val conf = localConf(work)
    val first = LocalBoundedPipeline.run(input, output, conf)
    val j01 = first.jobs.find(_._1 == "J01").get._2
    val mentions = Paths.get(j01.toUri).resolve("mentions")
    val files = Files.list(mentions)
    val part = try
      files.iterator().asScala.find(_.getFileName.toString.startsWith("part-")).get
    finally files.close()
    Files.copy(part, mentions.resolve("extra.gz"))
    val error = intercept[IllegalStateException] {
      LocalBoundedPipeline.run(input, output, conf)
    }
    assert(error.getMessage.contains("extra.gz"))
  }

  test("hidden descendants in completed outputs do not change the cached export") {
    val work = tempDir("bounded-hidden-output").toRealPath()
    val input = new Path(sampleXml.toUri)
    val output = new Path(work.resolve("out").toUri)
    val conf = localConf(work)
    val first = LocalBoundedPipeline.run(input, output, conf)
    val j01 = Paths.get(first.jobs.find(_._1 == "J01").get._2.toUri)
    val hidden = Files.createDirectory(j01.resolve("mentions/_scratch"))
    Files.writeString(hidden.resolve("part-r-00000.gz"), "not a Hadoop input")
    val replay = LocalBoundedPipeline.run(input, output, conf)
    assertEquals(replay.jobs.last._2, first.jobs.last._2)
  }

  test("overlapping local selectors fail before any job is published") {
    val work = tempDir("bounded-overlap").toRealPath()
    val extra = Files.createDirectory(work.resolve("extra"))
    val file = Files.writeString(extra.resolve("input.jsonl"), "bad\n")
    val output = work.resolve("out")
    intercept[IllegalArgumentException] {
      LocalBoundedPipeline.run(
        new Path(sampleXml.toUri),
        new Path(output.toUri),
        localConf(work),
        Vector(new Path(extra.toUri), new Path(file.toUri)),
        Vector("snapshot:openalex:sample")
      )
    }
    assert(!Files.exists(output))
  }

  test("the bounded CLI processes three external datasets and exports supported types") {
    val work = tempDir("bounded-external-sources").toRealPath()
    val samples = repoRoot.resolve("datasets/samples")
    val output = work.resolve("out")
    val log = new java.io.ByteArrayOutputStream()
    Console.withOut(log) {
      LocalBoundedPipeline.main(
        Array(
          "--input",
          sampleXml.toString,
          "--output-base",
          output.toString,
          "--openalex-works",
          samples.resolve("openalex/openalex-works.jsonl").toString,
          "--openalex-authors",
          samples.resolve("openalex/openalex-authors.jsonl").toString,
          "--crossref-works",
          samples.resolve("crossref/crossref-works.jsonl").toString,
          "--orcid-profiles",
          samples.resolve("orcid").toString
        )
      )
    }
    def onlyJob(name: String, snapshot: String): java.nio.file.Path =
      val scope = output.resolve(s"snapshot=$snapshot")
      val paths = Files.list(scope)
      try
        val jobs = paths.iterator().asScala.map(_.resolve(name)).filter(Files.isDirectory(_))
        val candidates = jobs.toVector
        assertEquals(candidates.size, 1, s"$snapshot/$name")
        candidates.head
      finally paths.close()
    val profiles = onlyJob("J02-source-normalize", "orcid.sample")
    val assertions = partLines(profiles.resolve("assertions"))
    assertEquals(partLines(profiles.resolve("authors")).size, 3)
    assert(assertions.nonEmpty)
    assert(assertions.forall(line => ujson.read(line)("recordType").str == "OrcidWorkAssertion"))
    val subject = onlyJob("J04-subject-conflicts", "dblp.sample")
    val manifest = ujson.read(Files.readString(subject.resolve("_run-manifest.json")))
    val snapshots = manifest("inputSnapshotIds").arr.map(_.str).toSet
    assertEquals(
      snapshots,
      Set("snapshot:dblp:sample", "snapshot:openalex:sample", "snapshot:crossref:sample")
    )
    assert(manifest("parameters").obj.contains("authorWorkInventoryVersion"))
    val counters = ujson.read(Files.readString(subject.resolve("_counters.json")))
    assert(counters("VERIFIED_MENTION_ASSERTIONS").num > 0)
    val exact = onlyJob("J04-exact-identifier-join", "dblp.sample")
    assert(partLines(exact.resolve("matches")).exists { line =>
      val value = ujson.read(line)
      value("leftSource").str != value("rightSource").str
    })
    val exported = onlyJob("J09-graph-candidate-export", "dblp.sample")
    val works = partLines(exported.resolve("works"))
    assertEquals(works.size, 64)
    assertEquals(
      works.map(line => ujson.read(line)("provenance")("snapshotId").str).toSet,
      snapshots
    )
    assertEquals(partLines(exported.resolve("pairs")).size, 107)
    assert(partLines(exported.resolve("metadata")).nonEmpty)
    assert(partLines(exported.resolve("topics")).nonEmpty)
    assertEquals(partLines(exported.resolve("decisions")).size, 0)
    assertEquals(partLines(exported.resolve("rejects")).size, 0)
    assert(log.toString.contains("elapsedMs="))
  }

  test("two bounded sample runs produce equal typed exports") {
    val work = tempDir("bounded-two-runs").toRealPath()
    val input = new Path(sampleXml.toUri)
    val runs = Vector("a", "b").map { name =>
      LocalBoundedPipeline.run(
        input,
        new Path(work.resolve(name).toUri),
        localConf(work.resolve(name))
      )
    }
    val outputs = runs.map(r => Paths.get(r.jobs.last._2.toUri))
    Vector("works", "mentions", "authorship", "teams", "pairs").foreach { name =>
      val left = sortedPartLines(outputs.head.resolve(name))
      val right = sortedPartLines(outputs.last.resolve(name))
      assert(left.nonEmpty, name)
      assertEquals(left, right, name)
      assert(left.forall(line => GraphCandidateExportJob.classify(line).isRight), name)
    }
    runs.foreach { r =>
      r.jobs.foreach { (name, path, counters) =>
        println(s"BOUNDED $name $path ${counters.mkString(",")}")
      }
      val c = r.jobs.last._3.toMap
      assertEquals(c.getOrElse("REJECTED_RECORDS", 0L), 0L)
      assertEquals(c("INPUT_RECORDS"), c("ACCEPTED_RECORDS"))
    }
    val pairDir = new Path(runs.head.jobs.find(_._1 == "J08").get._2, "pairs")
    assert(pairDir.getFileSystem(localConf(work.resolve("a"))).delete(pairDir, true))
    val error = intercept[IllegalStateException] {
      LocalBoundedPipeline.run(
        input,
        new Path(work.resolve("a").toUri),
        localConf(work.resolve("a"))
      )
    }
    assert(error.getMessage.contains("pairs"))
  }
