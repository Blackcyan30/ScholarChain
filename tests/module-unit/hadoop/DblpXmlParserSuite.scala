package scholarchain.hadoop

import java.nio.file.Files
import scholarchain.hadoop.dblp.{DblpXmlInputFormat, DblpXmlParser, RawAuthor}

class DblpXmlParserSuite extends munit.FunSuite:
  import HadoopTestSupport.*

  private def parse(s: String) = new DblpXmlParser().parse(s)

  test("the bundled entity table equals the entities declared in the DBLP DTD") {
    val decl = """<!ENTITY\s+(\w+)\s+"&#(\d+);"""".r
    val declared = Files
      .readAllLines(sampleDtd, java.nio.charset.StandardCharsets.ISO_8859_1)
      .toArray
      .map(_.toString)
      .flatMap(l => decl.findFirstMatchIn(l).map(m => m.group(1) -> m.group(2).toInt))
      .toMap
    assertEquals(DblpXmlParser.Entities, declared)
    assertEquals(declared.size, 65)
  }

  test("the default record elements equal the content model of <dblp> in the DTD") {
    val dtd = new String(Files.readAllBytes(sampleDtd), "ISO-8859-1")
    val model = """<!ELEMENT dblp \(([^)]*)\)\*>""".r.findFirstMatchIn(dtd).get.group(1)
    val names = model.split('|').map(_.trim).toSet
    assertEquals(DblpXmlInputFormat.DefaultRecordElements.toSet, names)
  }

  test("DTD character entities resolve without any DTD") {
    val r = parse(
      """<article key="a/b/1"><author>Oliver Kesz&ouml;cze</author><title>A &amp; B &Ouml; &szlig; &#8727;</title></article>"""
    ).toOption.get
    assertEquals(r.authors.head.name, "Oliver Keszöcze")
    assertEquals(r.title, Some("A & B Ö ß ∗"))
  }

  test("multiline mixed-content titles are flattened and whitespace is collapsed") {
    val r = parse(
      "<article key=\"a/b/1\"><title>Line one\n   line <i>two</i> of <sub>x</sub>\ty.</title></article>"
    ).toOption.get
    assertEquals(r.title, Some("Line one line two of x y."))
  }

  test("an undefined entity makes the record malformed") {
    val r = parse("""<article key="a/b/1"><title>&nosuch;</title></article>""")
    assert(r.isLeft, r.toString)
  }

  test("a DOCTYPE or an entity declaration inside a record is rejected, never expanded (XXE)") {
    val secret = Files.createTempFile("secret", ".txt")
    Files.writeString(secret, "TOPSECRET")
    val xxe =
      s"""<!DOCTYPE article [<!ENTITY x SYSTEM "${secret.toUri}">]><article key="a/b/1"><title>&x;</title></article>"""
    val r = parse(xxe)
    assert(r.isLeft, r.toString)
    assert(!r.left.toOption.get.contains("TOPSECRET"))
    assert(parse("""<article key="a/b/1"><title>&x;</title></article>""").isLeft)
  }

  test("two records or trailing content are malformed, not silently merged") {
    assert(
      parse(
        """<article key="a/b/1"><title>T</title></article><article key="a/b/2"><title>U</title></article>"""
      ).isLeft
    )
  }

  test("missing optional fields stay absent; the first of repeated fields is kept") {
    val r = parse(
      """<article key="a/b/1"><title>T</title><ee>u1</ee><ee type="oa">u2</ee><url>x</url><url>y</url></article>"""
    ).toOption.get
    assertEquals(r.year, None)
    assertEquals(r.authors, Vector.empty)
    assertEquals(r.ees.map(_.url), Vector("u1", "u2"))
    assertEquals(r.ees(1).eeType, Some("oa"))
    assertEquals(r.url, Some("x"))
  }

  test("attributes of the record and ORCIDs of authors are read") {
    val r = parse(
      """<inproceedings mdate="2020-01-02" key="conf/x/Y1" publtype="informal"><author orcid="0000-0002-1825-0097">A B 0001</author><author>C</author><editor>E</editor></inproceedings>"""
    ).toOption.get
    assertEquals(
      (r.element, r.recordKey, r.mdate, r.publtype),
      ("inproceedings", Some("conf/x/Y1"), Some("2020-01-02"), Some("informal"))
    )
    assertEquals(
      r.authors,
      Vector(RawAuthor("A B 0001", Some("0000-0002-1825-0097")), RawAuthor("C", None))
    )
    assertEquals(r.editors, Vector("E"))
  }
