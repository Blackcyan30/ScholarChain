package scholarchain.core.ids

import munit.FunSuite

class ExternalIdsSuite extends FunSuite:
  import ExternalIds.*

  test("DOI: resolver prefixes are stripped and the DOI is lowercased") {
    val expected = Right("10.1145/3292500.3330701")
    assertEquals(normalizeDoi("10.1145/3292500.3330701"), expected)
    assertEquals(normalizeDoi("https://doi.org/10.1145/3292500.3330701"), expected)
    assertEquals(normalizeDoi("http://dx.doi.org/10.1145/3292500.3330701"), expected)
    assertEquals(normalizeDoi("  DOI:10.1145/3292500.3330701 "), expected)
    assertEquals(normalizeDoi("HTTPS://DOI.ORG/10.1145/ABC.Def"), Right("10.1145/abc.def"))
    assertEquals(
      normalizeDoi("https://doi.org/10.1109/DAC18072.2020.9218722"),
      Right("10.1109/dac18072.2020.9218722")
    )
    assertEquals(
      normalizeDoi("10.1002/(SICI)1097-4571(199806)49:8<693::AID-ASI4>3.0.CO;2-O"),
      Right("10.1002/(sici)1097-4571(199806)49:8<693::aid-asi4>3.0.co;2-o")
    )
  }

  test("DOI: URL forms are percent-decoded, doi: forms are not; only ASCII is lowercased") {
    assertEquals(normalizeDoi("https://doi.org/10.1000/a%3Cb%3E"), Right("10.1000/a<b>"))
    assertEquals(normalizeDoi("doi:10.1000/a%3Cb"), Right("10.1000/a%3cb"))
    assertEquals(normalizeDoi("https://doi.org/10.1000/a+b"), Right("10.1000/a+b"))
    assertEquals(normalizeDoi("10.1000/ÄB"), Right("10.1000/Äb"))
    assert(normalizeDoi("https://doi.org/10.1000/a%3").isLeft, "truncated escape")
    assert(normalizeDoi("https://doi.org/10.1000/a%ZZ").isLeft, "non-hex escape")
    assert(normalizeDoi("https://doi.org/10.1000/a%FF").isLeft, "not UTF-8")
    assert(normalizeDoi("https://doi.org/INSPEC/IEEE%202005-015").isLeft, "observed non-DOI link")
    assert(normalizeDoi("doi.org/10.1000/x").isLeft, "scheme-less resolver is not accepted")
  }

  test("DOI: malformed values are rejected, not repaired") {
    List("", "10.12/x", "11.1234/x", "10.1234/", "10.1234/a b", "doi:", "1234/x").foreach(s =>
      assert(normalizeDoi(s).isLeft, s)
    )
    assert(isDoi("10.1234/abc"))
    assert(!isDoi("10.1234/ABC"), "uppercase is not normal form")
    assert(!isDoi("https://doi.org/10.1234/abc"), "a prefix is not normal form")
  }

  test("ORCID: ISO 7064 MOD 11-2 check character") {
    assertEquals(orcidCheckCharacter("000000021825009"), '7')
    assertEquals(orcidCheckCharacter("000000021694233"), 'X')
    assertEquals(orcidCheckCharacter("000000015109370"), '0')
  }

  test("ORCID: accepted spellings normalize to the hyphenated form with uppercase X") {
    val expected = Right("0000-0002-1825-0097")
    assertEquals(normalizeOrcid("0000-0002-1825-0097"), expected)
    assertEquals(normalizeOrcid("https://orcid.org/0000-0002-1825-0097"), expected)
    assertEquals(normalizeOrcid("http://orcid.org/0000-0002-1825-0097"), expected)
    assertEquals(normalizeOrcid("0000-0002-1694-233x"), Right("0000-0002-1694-233X"))
  }

  test("ORCID: a wrong check character or shape is rejected") {
    assert(normalizeOrcid("0000-0002-1825-0098").isLeft)
    assert(normalizeOrcid("0000-0002-1694-2330").isLeft)
    assert(normalizeOrcid("0000-0002-1825-009").isLeft)
    assert(normalizeOrcid("0000_0002_1825_0097").isLeft)
    assert(normalizeOrcid("X000-0002-1825-0097").isLeft)
    assert(normalizeOrcid("0000000218250097").isLeft, "no hyphens: rejected, not repaired")
    assert(normalizeOrcid("orcid.org/0000-0002-1825-0097").isLeft, "scheme-less URL")
    assert(!isOrcid("0000-0002-1694-233x"), "lowercase x is not normal form")
  }

  test("OpenAlex: URL and lowercase letter accepted; entity letter enforced") {
    val w = Set(OpenAlexWork)
    assertEquals(normalizeOpenAlex("https://openalex.org/W1234567890", w), Right("W1234567890"))
    assertEquals(normalizeOpenAlex("w1234567890", w), Right("W1234567890"))
    assert(normalizeOpenAlex("A1234567890", w).isLeft, "author ID where a work ID is required")
    assert(normalizeOpenAlex("W0123", w).isLeft, "leading zero")
    assert(normalizeOpenAlex("W", w).isLeft)
    assert(normalizeOpenAlex("https://api.openalex.org/works/W1", w).isLeft)
    assert(isOpenAlex("T10001", Set(OpenAlexTopic)))
    assertEquals(
      normalizeOpenAlex("https://openalex.org/works/W2064053341", w),
      Right("W2064053341")
    )
    assertEquals(
      normalizeOpenAlex("https://openalex.org/authors/A5062800747", Set(OpenAlexAuthor)),
      Right("A5062800747")
    )
    assert(normalizeOpenAlex("works/W1", w).isLeft, "entity path only after the URL prefix")
    assert(normalizeOpenAlex("C41008148", Set(OpenAlexTopic)).isLeft, "concepts are not accepted")
  }

  test("arXiv: new and old schemes, version suffix removed") {
    assertEquals(normalizeArxiv("arXiv:1706.03762v5"), Right("1706.03762"))
    assertEquals(normalizeArxiv("https://arxiv.org/abs/2101.00001"), Right("2101.00001"))
    assertEquals(normalizeArxiv("0704.0001"), Right("0704.0001"))
    assertEquals(normalizeArxiv("math.GT/0309136v2"), Right("math.GT/0309136"))
    assertEquals(normalizeArxiv("hep-th/9901001"), Right("hep-th/9901001"))
    assert(normalizeArxiv("1706.037").isLeft)
    assert(normalizeArxiv("10.48550/arXiv.1706.03762").isLeft)
    assert(!isArxiv("1706.03762v5"))
  }

  test("DBLP record key: bare key or rec URL, case kept") {
    assertEquals(normalizeDblpRecordKey("conf/kdd/SmithJ19"), Right("conf/kdd/SmithJ19"))
    assertEquals(
      normalizeDblpRecordKey("https://dblp.org/rec/journals/corr/abs-1706-03762.html"),
      Right("journals/corr/abs-1706-03762")
    )
    assertEquals(normalizeDblpRecordKey(" conf/kdd/SmithJ19.xml"), Right("conf/kdd/SmithJ19.xml"))
    for k <- Seq("ms/Ley2006", "ms/Brown92", "dblpnote/error", "dblpnote/neverpublished") do
      assertEquals(normalizeDblpRecordKey(k), Right(k))
      assertEquals(dblpStreamKeyOf(k), Right(None))
      assert(isDblpRecordKey(k))
    assertEquals(
      normalizeDblpRecordKey("https://dblp.org/rec/ms/Brown92.html"),
      Right("ms/Brown92")
    )
    assert(normalizeDblpRecordKey("conf").isLeft, "one segment")
    assert(normalizeDblpRecordKey("homepages/80").isLeft, "two-segment person key")
    assert(normalizeDblpRecordKey("MS/Brown92").isLeft, "case-sensitive lowercase type")
    assert(normalizeDblpRecordKey("homepages/80/1234").isLeft, "person keys are not records")
    assert(normalizeDblpRecordKey("Conf/kdd/X").isLeft, "type segment is lowercase")
    assert(normalizeDblpRecordKey("conf//X").isLeft)
    assert(normalizeDblpRecordKey("conf/kdd/Smith J19").isLeft)
  }

  test("DBLP person key: homepages key or PID URL") {
    assertEquals(normalizeDblpPersonKey("homepages/80/1234"), Right("homepages/80/1234"))
    assertEquals(normalizeDblpPersonKey("https://dblp.org/pid/80/1234"), Right("homepages/80/1234"))
    assertEquals(
      normalizeDblpPersonKey("https://dblp.org/pid/123/4567-1.xml"),
      Right("homepages/123/4567-1")
    )
    assertEquals(normalizeDblpPersonKey("homepages/s/JohnSmith"), Right("homepages/s/JohnSmith"))
    assert(normalizeDblpPersonKey("80/1234").isLeft, "a bare PID is ambiguous; use the URL")
    assert(normalizeDblpPersonKey("homepages/80").isLeft)
  }

  test("DBLP stream key and stream of a record key") {
    assertEquals(normalizeDblpStreamKey("conf/kdd"), Right("conf/kdd"))
    assert(normalizeDblpStreamKey("conf/kdd/X").isLeft)
    assertEquals(dblpStreamKeyOf("journals/tkde/Smith20"), Right(Some("journals/tkde")))
  }

  test("Semantic Scholar paper and author IDs") {
    val sha = "649def34f8be52c8b66281af98ae884c09aef38b"
    assertEquals(normalizeS2PaperId(sha.toUpperCase), Right(sha))
    assert(normalizeS2PaperId(sha.drop(1)).isLeft)
    assertEquals(normalizeS2AuthorId("1741101"), Right("1741101"))
    assert(normalizeS2AuthorId("01741101").isLeft)
  }

  test("ROR: prefix stripped, lowercased, Crockford alphabet enforced") {
    assertEquals(normalizeRor("https://ror.org/05ABCDE12"), Right("05abcde12"))
    assert(normalizeRor("05abcdi12").isLeft, "i is not in Crockford base32")
    assert(normalizeRor("15abcde12").isLeft, "must start with 0")
    assert(normalizeRor("05abcdeXY").isLeft)
  }

  test("prefix matching folds ASCII case only (dotless i, long s, Kelvin sign rejected)") {
    assert(ExternalIds.normalizeDoi("https://do\u0131.org/10.1234/ab").isLeft)
    assert(ExternalIds.normalizeDoi("http\u017F://doi.org/10.1234/ab").isLeft)
    assert(ExternalIds.normalizeOrcid("https://orc\u0131d.org/0000-0002-1825-0097").isLeft)
    assert(ExternalIds.normalizeOpenAlex("https://openalex.org/\u0131123", Set('I')).isLeft)
    assert(ExternalIds.normalizeRor("https://ror.org/03yrm5c26".replace("ror", "ror")).isRight)
    assert(ExternalIds.normalizeRor("\u212Aror.org/03yrm5c26").isLeft)
    assert(ExternalIds.normalizeRor("0\u212Aaaaaa00").isLeft)
    assert(ExternalIds.normalizeArxiv("ar\u212Aiv:1706.03762").isLeft)
    assert(ExternalIds.normalizeDoi("HTTPS://DOI.ORG/10.1234/AB") == Right("10.1234/ab"))
  }

  test("Unicode whitespace: stripped at the ends, rejected inside (matches Python)") {
    val nbsp = "\u00a0"
    val fig = "\u2007"
    val nnbsp = "\u202f"
    assertEquals(normalizeDoi(s"10.1234/ab$nbsp"), Right("10.1234/ab"))
    assertEquals(normalizeDoi(s"${fig}10.1234/ab$nnbsp"), Right("10.1234/ab"))
    assert(normalizeDoi(s"10.1234/a${nbsp}b").isLeft, "inner NBSP")
    assert(normalizeDoi(s"10.1234/a${fig}b").isLeft, "inner U+2007")
    assert(normalizeOrcid(s"https://orcid.org/${nbsp}0000-0002-1825-0097").isLeft)
    assertEquals(normalizeOrcid(s"${fig}0000-0002-1825-0097$fig"), Right("0000-0002-1825-0097"))
    assertEquals(normalizeRor(s"${nbsp}05abcde12$nbsp"), Right("05abcde12"))
    assert(normalizeRor(s"https://ror.org/${fig}05abcde12").isLeft)
    assert(normalizeDblpRecordKey(s"conf/kdd/a${nbsp}b").isLeft)
    assertEquals(normalizeArxiv(s"$nbsp" + "1706.03762"), Right("1706.03762"))
    assert(normalizeOpenAlex(s"W12${fig}3", Set('W')).isLeft)
    assert(normalizeS2AuthorId(s"1${nbsp}2").isLeft)
  }

  test("text normalization: NFKD, marks removed, lowercase, punctuation collapsed") {
    assertEquals(
      Normalization.text("  Efficient   Graph-Processing: Pregel!"),
      "efficient graph processing pregel"
    )
    assertEquals(Normalization.name("Renée  Doë"), "renee doe")
    assertEquals(Normalization.text("ﬁle Ⅸ"), "file ix")
    assertEquals(Normalization.text("!!!"), "")
  }
