package scholarchain.hadoop

import java.nio.charset.StandardCharsets.{ISO_8859_1, UTF_8}
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.wire.Wire
import scholarchain.hadoop.common.{JobCounter, RunContext}
import scholarchain.hadoop.dblp.{DblpExtractor, ExtractOutcome}

class DblpExtractorSuite extends munit.FunSuite:
  private val snapshot = StableIds.snapshotId("dblp", "2026-11-01").toOption.get
  private val runId = StableIds.runId(
    "J01-dblp-extract",
    "test",
    1,
    IdHash.textHash("cfg"),
    1,
    Seq(snapshot),
    Seq.empty,
    Map.empty
  )
  private val run = RunContext(runId, snapshot, "dblp-extract-v1", "J01-dblp-extract")
  private val extractor = new DblpExtractor(run, ISO_8859_1)

  private def go(xml: String, location: String = "f.xml@0"): ExtractOutcome =
    val b = xml.getBytes(ISO_8859_1)
    extractor.extract(b, b.length, location)

  private def accepted(xml: String) = go(xml) match
    case a: ExtractOutcome.Accepted => a
    case other                      => fail(s"expected Accepted, got $other")

  private def rejected(xml: String) = go(xml) match
    case r: ExtractOutcome.Rejected => r
    case other                      => fail(s"expected Rejected, got $other")

  test("a paper becomes a valid WorkRecord with ordered AuthorMentions and provenance") {
    val a = accepted(
      """<inproceedings mdate="2020-10-25" key="conf/dac/KeszoczeWHD14"><author orcid="0000-0003-2033-6153">Oliver Kesz&ouml;cze</author><author>Bing Li 0005</author><title>Exact One-pass
 Synthesis.</title><year>2014</year><booktitle>DAC</booktitle><ee>https://doi.org/10.1145/2593069.2593135</ee><ee>https://www.wikidata.org/entity/Q1</ee><url>db/conf/dac/dac2014.html#K</url></inproceedings>"""
    )
    val w = a.extraction.work
    assertEquals(w.workId, "work:dblp:conf/dac/KeszoczeWHD14")
    assertEquals(w.title, "Exact One-pass Synthesis.")
    assertEquals(w.normalizedTitle, "exact one pass synthesis")
    assertEquals(
      (w.year, w.venueId, w.doi),
      (Some(2014), Some("venue:dblp:conf/dac"), Some("10.1145/2593069.2593135"))
    )
    assertEquals(w.authors.map(_.position), Vector(0, 1))
    assertEquals(w.authors(0).normalizedName, "oliver keszocze")
    assertEquals(w.authors(0).orcid, Some("0000-0003-2033-6153"))
    assertEquals((w.authors(1).rawName, w.authors(1).normalizedName), ("Bing Li 0005", "bing li"))
    assertEquals(w.provenance.sourceRecordIds, Vector("conf/dac/KeszoczeWHD14"))
    assertEquals(w.provenance.snapshotId, Some(snapshot))
    assertEquals(w.provenance.runId, runId)
    assertEquals(w.provenance.policyVersion, Some("dblp-extract-v1"))
    assert(Validation.validate(w).isRight)
    w.authors.foreach(m => assert(Validation.validate(m).isRight))
    assertEquals(a.extraction.detail.ees.size, 2)
    assertEquals(a.extraction.detail.venueLabel, Some("DAC"))
    assertEquals(a.extraction.detail.url, Some("db/conf/dac/dac2014.html#K"))
    assertEquals(a.extraction.detail.dblpElement, "inproceedings")
    assertEquals(Wire.read[WorkRecord](Wire.write(w)), Right(w))
  }

  test("missing optional fields: no year, venue label, DOI or authors still gives a valid work") {
    val a = accepted("""<book key="books/x/Y01"><title>A Book</title></book>""")
    val w = a.extraction.work
    assertEquals(
      (w.year, w.doi, w.arxivId, w.authors, w.venueId),
      (None, None, None, Vector.empty, Some("venue:dblp:books/x"))
    )
    assertEquals(a.extraction.detail.venueLabel, None)
  }

  test("journal is the venue label when there is no booktitle; arXiv id comes from an arxiv ee") {
    val a = accepted(
      """<article key="journals/corr/abs-1706-03762"><title>Attention.</title><journal>CoRR</journal><year>2017</year><ee>https://arxiv.org/abs/1706.03762</ee></article>"""
    )
    assertEquals(a.extraction.detail.venueLabelField, Some("journal"))
    assertEquals(a.extraction.work.arxivId, Some("1706.03762"))
  }

  test("repeated authors keep both mentions and are counted") {
    val a = accepted(
      """<article key="journals/x/A1"><author>Jane Roe</author><author>Jane Roe</author><author>John Doe</author><title>T.</title></article>"""
    )
    assertEquals(a.extraction.work.authors.map(_.position), Vector(0, 1, 2))
    assertEquals(a.repeatedAuthors, 1L)
    assertEquals(a.extraction.work.authors.map(_.mentionId).distinct.size, 3)
  }

  test("editors are not authors and are counted") {
    val a = accepted(
      """<proceedings key="conf/dac/2010"><editor>Ed One</editor><editor>Ed Two</editor><title>Proc.</title></proceedings>"""
    )
    assertEquals(a.extraction.work.authors, Vector.empty)
    assertEquals(a.editorsSkipped, 2L)
    assertEquals(a.extraction.detail.editors, Vector("Ed One", "Ed Two"))
  }

  test("an invalid ORCID is dropped with a field reject; the record is kept") {
    val a = accepted(
      """<article key="journals/x/A1"><author orcid="0000-0001-2345-6780">A B</author><title>T.</title></article>"""
    )
    assertEquals(a.extraction.work.authors.head.orcid, None)
    assertEquals(a.fieldRejects.size, 1)
    val r = a.fieldRejects.head
    assertEquals(r.reason, RejectReason.InvalidIdentifier)
    assertEquals(r.inputLocation, "f.xml@0#author0")
    assert(Validation.validate(r).isRight)
  }

  test("a year that is not four digits is dropped with a field reject") {
    val a =
      accepted("""<article key="journals/x/A1"><title>T.</title><year>20x4</year></article>""")
    assertEquals(a.extraction.work.year, None)
    assertEquals(a.fieldRejects.map(_.reason), Vector(RejectReason.ContractViolation))
  }

  test("data and www records are unsupported types, rejected with their key") {
    val d = rejected("""<data key="data/13/WangB26a"><title>Codes</title></data>""")
    assertEquals(
      (d.reject.reason, d.counter),
      (RejectReason.UnsupportedRecordType, JobCounter.UnsupportedRecords)
    )
    assertEquals(d.reject.provenance.sourceRecordIds, Vector("data/13/WangB26a"))
    val w = rejected("""<www key="homepages/a/b"><author>A B</author></www>""")
    assertEquals(w.reject.reason, RejectReason.UnsupportedRecordType)
    assert(Validation.validate(w.reject).isRight)
  }

  test("missing key, invalid key, empty title and empty author name are rejected with counters") {
    assertEquals(
      rejected("""<article><title>T</title></article>""").counter,
      JobCounter.MissingKeyRecords
    )
    assertEquals(
      rejected("""<article key="homepages/x/y"><title>T</title></article>""").counter,
      JobCounter.InvalidIdentifierRecords
    )
    assertEquals(
      rejected("""<article key="a/b/1"><title>  </title></article>""").counter,
      JobCounter.MissingFieldRecords
    )
    assertEquals(
      rejected("""<article key="a/b/1"><title>!!!</title></article>""").counter,
      JobCounter.MissingFieldRecords
    )
    assertEquals(
      rejected("""<article key="a/b/1"><author> </author><title>T</title></article>""").counter,
      JobCounter.MissingFieldRecords
    )
  }

  test("malformed XML and an unclosed record are rejected as malformed with the raw excerpt") {
    val r = rejected("""<article key="a/b/1"><title>T</title>""")
    assertEquals(
      (r.reject.reason, r.counter),
      (RejectReason.MalformedRecord, JobCounter.MalformedRecords)
    )
    assert(r.reject.rawExcerpt.exists(_.startsWith("<article")))
    assertEquals(r.reject.provenance.sourceRecordIds, Vector("a/b/1"))
    val none = rejected("not xml")
    assertEquals(none.reject.provenance.sourceRecordIds, Vector("f.xml@0"))
  }

  test("the raw excerpt is cut at 1000 characters") {
    val r = rejected("<article key=\"a/b/1\"><title>" + ("x" * 5000))
    assertEquals(r.reject.rawExcerpt.map(_.length), Some(1000))
    assert(Validation.validate(r.reject).isRight)
  }

  test("output is deterministic: the same record twice gives equal results") {
    val xml = """<article key="a/b/1"><author>A B</author><title>T.</title></article>"""
    assertEquals(go(xml), go(xml))
  }

  test("a UTF-8 input charset is honoured") {
    val x = new DblpExtractor(run, UTF_8)
    val b = """<article key="a/b/1"><author>Jörg Müller</author><title>Größe.</title></article>"""
      .getBytes(UTF_8)
    x.extract(b, b.length, "f@0") match
      case ExtractOutcome.Accepted(e, _, _, _) =>
        assertEquals(e.work.authors.head.normalizedName, "jorg muller")
        assertEquals(e.work.title, "Größe.")
      case other => fail(other.toString)
  }
