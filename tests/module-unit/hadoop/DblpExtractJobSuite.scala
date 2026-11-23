package scholarchain.hadoop

import java.nio.file.{Files, Path as JPath}
import org.apache.hadoop.fs.Path
import scholarchain.core.ids.IdHash
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.wire.Wire
import scholarchain.hadoop.dblp.DblpExtractJob

class DblpExtractJobSuite extends munit.FunSuite:
  import HadoopTestSupport.*

  private def input(xml: Option[String] = None): JPath =
    val d = tempDir("j01-in")
    xml match
      case None    => Files.copy(sampleXml, d.resolve("dblp.xml"))
      case Some(x) => Files.write(d.resolve("dblp.xml"), x.getBytes("ISO-8859-1"))
    d

  private def spec(in: JPath, out: JPath, reducers: Int = 2, split: Option[Long] = None) =
    DblpExtractJob.Spec(
      input = new Path(in.toUri),
      outputBase = new Path(out.toUri),
      datasetId = "dblp",
      snapshotLabel = "2026-11-01",
      codeVersion = "test",
      configVersion = 1,
      configDigest = IdHash.textHash("cfg"),
      reducers = reducers,
      maxSplitBytes = split
    )

  private def run(s: DblpExtractJob.Spec, work: JPath) = DblpExtractJob.run(s, localConf(work))

  private def dir(r: DblpExtractJob.Result, name: String): JPath = Paths_(r.jobDir).resolve(name)
  private def Paths_(p: Path): JPath = java.nio.file.Paths.get(p.toUri)

  private lazy val base =
    val work = tempDir("j01-work")
    val out = tempDir("j01-out")
    val r = run(spec(input(), out), work)
    (r, r.counters.toMap)

  test("J01 split comments and oversize closing tags are accounted for") {
    val comment = "<!--<article key=\"a/b/fake\"><title>Fake</title></article>-->"
    val oversized = "<article key=\"a/b/large\"><title>Big</title></article" +
      (" " * 8192) + ">"
    val valid = "<article key=\"a/b/real\"><title>Real</title></article>"
    val xml = "<dblp>" + comment + oversized + valid + "</dblp>"
    val s = spec(input(Some(xml)), tempDir("j01-comment-out"), split = Some(10))
      .copy(maxRecordBytes = 64)
    val result = run(s, tempDir("j01-comment-work"))
    val c = result.counters.toMap
    assertEquals(c("INPUT_RECORDS"), 2L)
    assertEquals(c("ACCEPTED_RECORDS"), 1L)
    assertEquals(c("REJECTED_RECORDS"), 1L)
    val works = sortedPartLines(dir(result, "works"))
    assertEquals(works.size, 1)
    assert(works.head.contains("a/b/real"))
    assertEquals(sortedPartLines(dir(result, "rejects")).size, 1)
  }

  test("J01 refuses compressed input before running a job") {
    val in = tempDir("j01-gzip")
    val stream =
      new java.util.zip.GZIPOutputStream(Files.newOutputStream(in.resolve("dblp.xml.gz")))
    try stream.write("<dblp/>".getBytes("UTF-8"))
    finally stream.close()
    val error = intercept[IllegalArgumentException] {
      run(spec(in, tempDir("j01-gzip-out")), tempDir("j01-gzip-work"))
    }
    assert(error.getMessage.contains("compressed DBLP input is not supported"))
  }

  test("J01 refuses gzip bytes under an XML filename before publishing results") {
    val in = tempDir("j01-aliased-gzip")
    val out = tempDir("alias-out")
    val stream = new java.util.zip.GZIPOutputStream(Files.newOutputStream(in.resolve("dblp.xml")))
    try
      stream.write(
        "<dblp><article key=\"a/b/10\"><title>Example</title></article></dblp>"
          .getBytes("UTF-8")
      )
    finally stream.close()
    val error = intercept[IllegalArgumentException] {
      run(spec(in, out), tempDir("alias-work"))
    }
    assert(error.getMessage.contains("compressed DBLP input is not supported"))
    val results = Files.list(out)
    try assertEquals(results.count(), 0L)
    finally results.close()
  }

  test("J01 on the sample: counters explain all 25 input records") {
    val (r, c) = base
    assert(!r.skipped)
    assertEquals(c("INPUT_RECORDS"), 25L)
    assertEquals(c("ACCEPTED_RECORDS"), 24L)
    assertEquals(c("REJECTED_RECORDS"), 1L)
    assertEquals(c("UNSUPPORTED_RECORDS"), 1L)
    assertEquals(c("WORKS_WRITTEN"), 24L)
    assertEquals(c("MENTIONS_WRITTEN"), 59L)
    assertEquals(c("DETAILS_WRITTEN"), 24L)
    assertEquals(c("WORKS_WITHOUT_AUTHORS"), 9L)
    assertEquals(c("EDITORS_SKIPPED"), 3L)
    assertEquals(c.getOrElse("FIELD_DROPS", 0L), 0L)
    assertEquals(c.getOrElse("REPEATED_AUTHORS", 0L), 0L)
    assertEquals(c("REJECTS_WRITTEN"), c("REJECTED_RECORDS") + c.getOrElse("FIELD_DROPS", 0L))
    assertEquals(c("ScholarChain.RecordTypes.inproceedings"), 15L)
    assertEquals(c("ScholarChain.RecordTypes.proceedings"), 8L)
    assertEquals(c("ScholarChain.RecordTypes.incollection"), 1L)
    assertEquals(c("ScholarChain.RecordTypes.data"), 1L)
  }

  test("J01 output: valid records with provenance, a reject for the data record, gzip files") {
    val (r, _) = base
    val works = sortedPartLines(dir(r, "works")).map(l =>
      Wire.readValidated[WorkRecord](l).fold(e => fail(e.message), identity)
    )
    assertEquals(works.size, 24)
    assert(works.forall(w => w.provenance.runId == r.runId && w.provenance.snapshotId.nonEmpty))
    assertEquals(works.map(_.authors.size).max, 8)
    val mentions = sortedPartLines(dir(r, "mentions")).map(l =>
      Wire.readValidated[AuthorMention](l).fold(e => fail(e.message), identity)
    )
    assertEquals(mentions.size, 59)
    assertEquals(mentions.map(_.mentionId).distinct.size, 59)
    val rejects = sortedPartLines(dir(r, "rejects")).map(l =>
      Wire.readValidated[RejectRecord](l).fold(e => fail(e.message), identity)
    )
    assert(
      rejects.exists(x =>
        x.reason == RejectReason.UnsupportedRecordType && x.provenance.sourceRecordIds == Vector(
          "data/13/WangB26a"
        )
      )
    )
    val details = sortedPartLines(dir(r, "details"))
    assertEquals(details.size, 24)
    assert(
      details.forall(_.startsWith("""{"recordType":"DblpWorkDetail","schemaVersion":1,""")),
      details.head
    )
    val parts = Files
      .list(dir(r, "works"))
      .toArray
      .map(p => p.asInstanceOf[JPath].getFileName.toString)
      .filter(_.startsWith("part-"))
    assert(parts.nonEmpty && parts.forall(_.endsWith(".gz")), parts.mkString(","))
    assert(
      r.jobDir.toString.contains("snapshot=dblp.2026-11-01/run_id=" + r.runId.stripPrefix("run:"))
    )
    assert(Files.exists(Paths_(r.jobDir).resolve("_run-manifest.json")))
    assert(Files.exists(Paths_(r.jobDir).resolve("_counters.json")))
  }

  test("J01 logical output does not depend on split size or reducer count") {
    val (r0, c0) = base
    val r1 = run(spec(input(), tempDir("o1"), reducers = 3, split = Some(1500)), tempDir("w1"))
    val r2 = run(spec(input(), tempDir("o2"), reducers = 1, split = Some(301)), tempDir("w2"))
    assertEquals(r1.runId, r0.runId)
    Seq("works", "mentions", "details", "rejects").foreach { n =>
      assertEquals(sortedPartLines(dir(r1, n)), sortedPartLines(dir(r0, n)), n)
      assertEquals(sortedPartLines(dir(r2, n)), sortedPartLines(dir(r0, n)), n)
    }
    assertEquals(r1.counters.toMap.filter(_._1 != "ScholarChain.RecordTypes.x"), c0)
    assertEquals(r2.counters.toMap, c0)
    assert(
      Files.list(dir(r1, "works")).toArray.count(_.toString.contains("part-r-")) >= 2,
      "3 reducers write several parts"
    )
  }

  test("J01 rerun with the same run ID is skipped; a partial directory is redone") {
    val out = tempDir("idem")
    val work = tempDir("idem-w")
    val s = spec(input(), out)
    val first = run(s, work)
    val again = run(s, work)
    assert(again.skipped)
    assertEquals(again.jobDir, first.jobDir)
    Files.delete(Paths_(first.jobDir).resolve("_run-manifest.json"))
    val redo = run(s, work)
    assert(!redo.skipped)
    assertEquals(redo.counters.toMap, first.counters.toMap)
    Files.writeString(Paths_(redo.jobDir).resolve("_run-manifest.json"), "")
    val interrupted = run(s, work)
    assert(!interrupted.skipped)
    assertEquals(interrupted.counters.toMap, first.counters.toMap)
  }

  test("J01 ignores inherited input paths") {
    val selected = input(Some("<dblp><article key=\"a/b/1\"><title>One</title></article></dblp>"))
    val extra = input(Some("<dblp><article key=\"a/b/2\"><title>Two</title></article></dblp>"))
    val conf = localConf(tempDir("isolated-input"))
    conf.set("mapreduce.input.fileinputformat.inputdir", new Path(extra.toUri).toString)
    val result = DblpExtractJob.run(spec(selected, tempDir("isolated-output")), conf)
    assertEquals(result.counters.toMap.apply("INPUT_RECORDS"), 1L)
  }

  test("J01 rejects malformed, duplicate and unsupported records into the reject output") {
    val xml = """<?xml version="1.0" encoding="ISO-8859-1"?>
<dblp>
<article key="a/b/1" mdate="2020-01-01"><author>A B</author><title>First.</title><year>2020</year></article>
<article key="a/b/1" mdate="2021-01-01"><author>A B</author><title>First again.</title><year>2020</year></article>
<article key="a/b/2"><title>Unclosed</title>
<article key="a/b/3"><title>&nosuch;</title></article>
<www key="homepages/x/y"><author>A B</author></www>
<article><title>No key</title></article>
<article key="a/b/4"><author orcid="0000-0001-2345-6780">C D</author><title>Bad orcid.</title></article>
</dblp>
"""
    val r = run(spec(input(Some(xml)), tempDir("o3")), tempDir("w3"))
    val c = r.counters.toMap
    assertEquals(c("INPUT_RECORDS"), 7L)
    assertEquals(c("ACCEPTED_RECORDS"), 2L) // a/b/1 (winner) and a/b/4
    assertEquals(c("DUPLICATE_RECORDS"), 1L)
    assertEquals(c("MALFORMED_RECORDS"), 2L)
    assertEquals(c("UNSUPPORTED_RECORDS"), 1L)
    assertEquals(c("MISSING_KEY_RECORDS"), 1L)
    assertEquals(c("FIELD_DROPS"), 1L)
    assertEquals(c("REJECTED_RECORDS"), 5L)
    assertEquals(c("INPUT_RECORDS"), c("ACCEPTED_RECORDS") + c("REJECTED_RECORDS"))
    val rejects = sortedPartLines(dir(r, "rejects")).map(l =>
      Wire.readValidated[RejectRecord](l).fold(e => fail(e.message), identity)
    )
    assertEquals(rejects.size, 6)
    val works = sortedPartLines(dir(r, "works")).map(l => Wire.read[WorkRecord](l).toOption.get)
    assertEquals(works.map(_.title).sorted, Vector("Bad orcid.", "First again."))
    assert(rejects.exists(_.detail.contains("duplicate DBLP key a/b/1")))
  }
