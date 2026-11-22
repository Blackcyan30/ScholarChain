package scholarchain.contracts

import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.text.Normalizer
import java.util.concurrent.TimeUnit

import scala.util.{Failure, Success, Try}

import scholarchain.core.ids.{ExternalIds, Normalization}

/** Cross-language agreement (P04-T4): the core normalizers (modules/core/MODULE.md, "Text
  * normalization" and "External identifier normal forms") and the dataset-side executable rules in
  * datasets/scripts/linkage_keys.py must give the same normal form, or both reject, for the same
  * input. Spec: "Normalization for Unicode, punctuation, whitespace, title markup, initials, name
  * order, and DOI prefixes".
  *
  * Mechanism: the suite runs `python3 -I -B tests/contracts/python/normalizer_oracle.py` once,
  * feeding every input from this file, and compares case by case. A live call (not a committed
  * fixture) is used so that any later edit to linkage_keys.py is compared at once, with no
  * regeneration step that could go stale. It is deterministic (fixed inputs, standard library only,
  * `-I` ignores PYTHON* variables and the user site, `-B` writes no bytecode into datasets/) and
  * needs no network.
  *
  * linkage_keys.py has no name or title normalizer, so names and titles are compared against a
  * Python reference of the documented core text rule kept in the oracle; a guard test checks that
  * both runtimes classify every code point used the same way, so a Unicode table version skew is
  * told apart from a normalizer defect.
  */
class NormalizerAgreementContractSuite extends munit.FunSuite {
  import NormalizerAgreementContractSuite.*

  // Inputs ---------------------------------------------------------------------------

  private val doiInputs: Vector[String] = Vector(
    "10.1109/DAC18072.2020.9218722",
    "https://doi.org/10.1109/DAC18072.2020.9218722",
    "http://doi.org/10.1145/1065579.1065734",
    "https://dx.doi.org/10.1000/ABC",
    "http://dx.doi.org/10.1000/abc",
    "HTTPS://DOI.ORG/10.1000/ABC",
    "Https://Dx.Doi.Org/10.1000/AbC",
    "doi:10.1000/XYZ",
    "DOI:10.1000/xyz",
    "doi: 10.1000/xyz",
    "doi:doi:10.1000/xyz",
    "https://doi.org/doi:10.1000/xyz",
    "doi:https://doi.org/10.1000/xyz",
    "https://doi.org/https://doi.org/10.1000/x",
    "https://www.doi.org/10.1000/x",
    "doi.org/10.1000/x",
    "https://doi.org/10.1000/abc%2Fdef",
    "https://doi.org/10.1000/%41BC",
    "https://doi.org/10.1000/caf%C3%A9",
    "https://doi.org/10.1000/caf%c3%a9",
    "https://doi.org/10.1000/a+b",
    "https://doi.org/10.1000/a%2Bb",
    "https://doi.org/10.1000/a%20b",
    "https://doi.org/10.1000/a%zzb",
    "https://doi.org/10.1000/ab%4",
    "https://doi.org/10.1000/ab%",
    "https://doi.org/10.1000/%FF",
    "https://doi.org/10.1000/%C3",
    "https://doi.org/10.1000/%E2%80%A8",
    "https://doi.org/10.1000/%C2%A0x",
    "https://doi.org/10%2E1000/x",
    "https://doi.org/%31%30.1000/x",
    "doi:10.1000/abc%41",
    "10.1000/abc%zz",
    "10.1000/\u00c4BC",
    "10.1000/\u03a3\u0391\u03a3",
    "10.1000/\u212aelvin",
    "10.1000/\u0130",
    "10.1000/x\u0000",
    "\uff11\uff10.1000/x",
    "10.\uff11\uff10\uff10\uff10/x",
    "10.123/x",
    "10.1234567890/x",
    "10.123456789/x",
    "10.1000.5.6/x",
    "10.1000./x",
    "10.1000/",
    "10.1000",
    "10.1000//",
    "11.1000/x",
    "  10.1000/X  ",
    "\t10.1000/X\n",
    "\u00a010.1000/X\u00a0",
    "\u300010.1000/X\u3000",
    "\u200310.1000/X",
    "\u008510.1000/X",
    "\u001f10.1000/X\u001c",
    "\u200b10.1000/X",
    "\ufeff10.1000/X",
    "\u180e10.1000/X",
    "10.1000/a b",
    "10.1000/a\u00a0b",
    "10.1000/a\u2003b",
    "10.1000/a\u0085b",
    "10.1000/a\u001fb",
    "10.1000/a\u200bb",
    "https://doi.org/ 10.1000/x",
    "https://do\u0131.org/10.1000/x",
    "https://DO\u0130.ORG/10.1000/x",
    "http\u017f://doi.org/10.1000/x",
    "\uff48\uff54\uff54\uff50\uff53://doi.org/10.1000/x",
    "DO\u0130:10.1000/x",
    "do\u0131:10.1000/x",
    "",
    "   "
  )

  private val orcidInputs: Vector[String] = Vector(
    "0000-0002-1825-0097",
    "0000-0001-5109-3700",
    "0000-0002-1694-233X",
    "0000-0002-1694-233x",
    "https://orcid.org/0000-0002-1825-0097",
    "http://orcid.org/0000-0002-1825-0097",
    "HTTPS://ORCID.ORG/0000-0002-1825-0097",
    "https://www.orcid.org/0000-0002-1825-0097",
    "https://orcid.org/0000-0002-1825-0097/",
    "orcid.org/0000-0002-1825-0097",
    "https://orcid.org/https://orcid.org/0000-0002-1825-0097",
    "0000000218250097",
    "0000-0002-1825-0098",
    "0000-0002-1825-009",
    "0000-0002-1825-00977",
    "0000-0002-1825-009X",
    "0000 0002 1825 0097",
    "0000\u20130002\u20131825\u20130097",
    "\uff100000-0002-1825-0097",
    "\u0660\u0660\u0660\u0660-\u0660\u0660\u0660\u0662-\u0661\u0668\u0662\u0665-\u0660\u0660\u0669\u0667",
    "  0000-0002-1825-0097\n",
    "\u00a00000-0002-1825-0097\u00a0",
    "\u30000000-0002-1825-0097",
    "\u001f0000-0002-1825-0097",
    "\u00850000-0002-1825-0097",
    "\ufeff0000-0002-1825-0097",
    "0000-0002-1825-0097\u200b",
    "https://orcid.org/ 0000-0002-1825-0097",
    "https://orc\u0131d.org/0000-0002-1825-0097",
    "HTTPS://ORC\u0130D.ORG/0000-0002-1825-0097",
    "http\u017f://orcid.org/0000-0002-1825-0097",
    "0000-0002-1694-233\uff38",
    ""
  )

  private val openAlexWorkInputs: Vector[String] = Vector(
    "W2064053341",
    "w2064053341",
    "https://openalex.org/W2064053341",
    "http://openalex.org/W2064053341",
    "https://openalex.org/works/W2064053341",
    "HTTPS://OPENALEX.ORG/WORKS/w2064053341",
    "https://openalex.org/WORKS/W1",
    "https://openalex.org/w1",
    "https://openalex.org/works/works/W1",
    "https://openalex.org/people/W1",
    "https://api.openalex.org/works/W1",
    "works/W2064053341",
    "A5062800747",
    "W0",
    "W0123",
    "W",
    "W1",
    "W" + "9" * 25,
    "W-1",
    "W1.0",
    "W 1",
    "\uff37123",
    "W\uff11\uff12\uff13",
    "W\u0661\u0662\u0663",
    " W2064053341 ",
    "\u00a0W1\u00a0",
    "W1\u3000",
    "https://openalex.org/ W1",
    "https://openalex.org/works/ W1",
    "https://openalex.org/works/A1",
    "https://openalex.org/sources/S1",
    "https://openalex.org/W2064053341?foo",
    "https://openalex.org/W2064053341/",
    "https://openalex.org/wor\u212as/W1",
    ""
  )

  private val openAlexAuthorInputs: Vector[String] = Vector(
    "A5062800747",
    "a5062800747",
    "https://openalex.org/A5062800747",
    "https://openalex.org/authors/A5062800747",
    "https://openalex.org/works/A1",
    "W2064053341",
    "A0",
    "A05062800747",
    "\u00c05062800747"
  )

  private val openAlexAnyInputs: Vector[String] = Vector(
    "W1",
    "A1",
    "S1",
    "I1",
    "P1",
    "F1",
    "G1",
    "T1",
    "s123",
    "i123",
    "t123",
    "g9",
    "X1",
    "C1",
    "\u0131123",
    "\u0130123",
    "\u017f123",
    "https://openalex.org/institutions/I123",
    "https://openalex.org/topics/T10017",
    "https://openalex.org/concepts/C1",
    "https://openalex.org/awards/G1",
    "https://openalex.org/funders/F4320332161",
    "https://openalex.org/publishers/P4310319965",
    "https://openalex.org/sources/S4306400194",
    "https://openalex.org/worKs/W1"
  )

  private val dblpKeyInputs: Vector[String] = Vector(
    "conf/dac/TsengLHS15",
    "journals/corr/abs-2001-00001",
    "ms/Ley2006",
    "dblpnote/neverpublished",
    "conf/kdd/M\u00fcller19",
    "conf/kdd/SmithJ19",
    "homepages/12/3456",
    "homepagesx/y",
    "Conf/kdd/x",
    "conf",
    "conf/",
    "conf//x",
    "conf/x/",
    "/conf/x",
    "conf1/x/y",
    "\u00e7onf/x/y",
    "\uff43onf/x/y",
    "conf/kdd/a b",
    "conf/kdd/a\u00a0b",
    "conf/kdd/a\u2003b",
    "conf/kdd/a\u0085b",
    "conf/kdd/a\u001fb",
    "conf/kdd/a\u200bb",
    "conf/kdd/x\u0000",
    " conf/kdd/x ",
    "\u00a0conf/kdd/x\u00a0",
    "\u3000conf/kdd/x"
  )

  /** Names and titles: Unicode, punctuation and whitespace. */
  private val textInputs: Vector[String] = Vector(
    "Graph-Processing at Scale: An Example!",
    "Josiah Carberry",
    "Jos\u00e9 M\u00fcller",
    "Jose\u0301 Mu\u0308ller",
    "Bing Li 0005",
    "D. F. Wong 0001",
    "Martin D. F. Wong",
    "O'Brien, Se\u00e1n",
    "Jean-Luc  Picard\t\n",
    "  leading and trailing  ",
    "",
    "   ",
    "!!!---???",
    "Stra\u00dfe",
    "STRASSE",
    "\u1e9e",
    "Stra\u017f\u017fe",
    "\u0130stanbul",
    "ISTANBUL",
    "\u0131iI\u0130",
    "I\u011fd\u0131r",
    "\u0131\u0307",
    "I\u0307",
    "\uff21\uff22\uff23\u3000\uff11\uff12\uff13\uff01",
    "\uff76\uff80\uff76\uff85",
    "\uff76\uff9e\uff78\uff7e\uff72",
    "\ufb01nite \ufb00",
    "\u212a\u2126\u212b",
    "x\u00b2 + y\u2083 = \u00bd",
    "\u2160\u2161\u216b",
    "\u2460\u2461",
    "\u24b6\u24d1",
    "\u0661\u0662\u0663 \u06f4",
    "\u1f48\u03b4\u03c5\u03c3\u03c3\u03b5\u03cd\u03c2",
    "\u039f\u0394\u03a5\u03a3\u03a3\u0395\u03a5\u03a3",
    "\u03a3\u0391\u03a3 \u03a3\u0391\u03a3.",
    "\u0391\u03a3'\u0392",
    "\u03a3",
    "\u0386\u03bb\u03c6\u03b1 \u0392\u03ae\u03c4\u03b1",
    "\u041c\u043e\u0441\u043a\u0432\u0430 \u0401\u043b\u043a\u0430",
    "\u0419\u043e\u0448\u043a\u0430\u0440-\u041e\u043b\u0430",
    "\u5317\u4eac\u5927\u5b66 \u6e05\u534e\u5927\u5b66",
    "\u6771\u4eac\u5927\u5b66\uff08\u3068\u3046\u304d\u3087\u3046\uff09",
    "\u3060\u3044\u304c\u304f",
    "\ud55c\uad6d\uc5b4 \ub17c\ubb38",
    "\u1112\u1161\u11ab\u1100\u116e\u11a8\u110b\u1165",
    "\u0939\u093f\u0928\u094d\u0926\u0940 \u0936\u094b\u0927",
    "\u0627\u0644\u0639\u0631\u0628\u064a\u0629\u064e",
    "\u05e2\u05b4\u05d1\u05b0\u05e8\u05b4\u05d9\u05ea",
    "\u0e20\u0e32\u0e29\u0e32\u0e44\u0e17\u0e22",
    "Nguy\u1ec5n \u0110\u1eb7ng",
    "\u0141ukasz S\u00f8ren \u00c6sir \u0152uvre",
    "\u01c5emal \u01c8 \u01cb",
    "\u13a0 \u13e3",
    "\u1c90",
    "\ud835\udc00\ud835\udc01\ud835\udc02 \ud835\udfd8\ud835\udfd9",
    "\ud801\udc00\ud801\udc01",
    "\ud83d\udc4d\ud83c\udffd Graph \ud83d\ude80",
    "M\u00fcl\u00adler",
    "Zero\u200bwidth\u200djoiner\ufeff",
    "tab\tnbsp\u00a0nel\u0085ls\u2028em\u2003end",
    "a\u0000b",
    "e\u0301\u0301\u0301",
    "\u0301leading mark",
    "\u20ddcircle",
    "C++ & C#: 100% (approx.)",
    "na\u00efve caf\u00e9 r\u00e9sum\u00e9 co\u00f6perate",
    "\u00c5ngstr\u00f6m",
    "A\u030angstro\u0308m",
    "\u210c\ud835\udd22\ud835\udd29\ud835\udd29\ud835\udd2c",
    "\u01f0",
    "\u0149",
    "\ufdfa",
    "\u337f",
    "<i>Title</i> with <sup>markup</sup> &amp; entities"
  )

  /** Hand-derived expectations from the documented rules: they pin both sides to the documents, so
    * a defect shared by core and Python cannot pass as agreement.
    */
  private val anchors: Vector[(String, String, Option[String])] = Vector(
    ("doi", "https://doi.org/10.1109/DAC18072.2020.9218722", Some("10.1109/dac18072.2020.9218722")),
    ("doi", "doi:10.1000/XYZ", Some("10.1000/xyz")),
    ("doi", "https://doi.org/10.1000/abc%2Fdef", Some("10.1000/abc/def")),
    ("doi", "https://doi.org/10.1000/a+b", Some("10.1000/a+b")),
    ("doi", "10.1000/\u00c4BC", Some("10.1000/\u00c4bc")),
    ("doi", "https://doi.org/10.1000/a%zzb", None),
    ("doi", "https://www.doi.org/10.1000/x", None),
    ("doi", "10.1000/a b", None),
    ("orcid", "0000-0002-1694-233x", Some("0000-0002-1694-233X")),
    ("orcid", "http://orcid.org/0000-0002-1825-0097", Some("0000-0002-1825-0097")),
    ("orcid", "0000000218250097", None),
    ("orcid", "0000-0002-1825-0098", None),
    ("openalex_W", "https://openalex.org/works/W2064053341", Some("W2064053341")),
    ("openalex_W", "w2064053341", Some("W2064053341")),
    ("openalex_W", "W0123", None),
    ("openalex_W", "A5062800747", None),
    ("openalex_any", "\u017f123", None),
    ("dblp_key", "conf/dac/TsengLHS15", Some("conf/dac/TsengLHS15")),
    ("dblp_key", "homepages/12/3456", None),
    (
      "text",
      "Graph-Processing at Scale: An Example!",
      Some("graph processing at scale an example")
    ),
    ("text", "Jose\u0301 Mu\u0308ller", Some("jose muller")),
    ("text", "Stra\u00dfe", Some("stra\u00dfe")),
    ("text", "\u0130stanbul", Some("istanbul")),
    ("text", "\u0131iI\u0130", Some("\u0131iii")),
    ("text", "\uff21\uff22\uff23\u3000\uff11\uff12\uff13\uff01", Some("abc 123")),
    ("text", "\u212a\u2126\u212b", Some("k\u03c9a")),
    ("text", "x\u00b2 + y\u2083 = \u00bd", Some("x2 y3 1 2")),
    (
      "text",
      "\u039f\u0394\u03a5\u03a3\u03a3\u0395\u03a5\u03a3",
      Some("\u03bf\u03b4\u03c5\u03c3\u03c3\u03b5\u03c5\u03c2")
    ),
    ("text", "Jean-Luc  Picard\t\n", Some("jean luc picard")),
    ("text", "!!!---???", Some(""))
  )

  /** DBLP record URLs core accepts (MODULE.md); linkage_keys.py takes the bare key only. */
  private val dblpUrls: Vector[(String, String)] = Vector(
    "https://dblp.org/rec/conf/kdd/SmithJ19" -> "conf/kdd/SmithJ19",
    "http://dblp.org/rec/conf/kdd/SmithJ19.html" -> "conf/kdd/SmithJ19",
    "https://dblp.org/rec/journals/corr/abs-2001-00001.xml" -> "journals/corr/abs-2001-00001",
    "https://dblp.org/rec/ms/Ley2006.bib" -> "ms/Ley2006"
  )

  // Core side ------------------------------------------------------------------------

  private val allOpenAlexLetters = Set('W', 'A', 'S', 'I', 'P', 'F', 'G', 'T')

  private def core(kind: String, s: String): Option[String] = kind match {
    case "doi"          => ExternalIds.normalizeDoi(s).toOption
    case "orcid"        => ExternalIds.normalizeOrcid(s).toOption
    case "openalex_W"   => ExternalIds.normalizeOpenAlex(s, Set('W')).toOption
    case "openalex_A"   => ExternalIds.normalizeOpenAlex(s, Set('A')).toOption
    case "openalex_any" => ExternalIds.normalizeOpenAlex(s, allOpenAlexLetters).toOption
    case "dblp_key"     => ExternalIds.normalizeDblpRecordKey(s).toOption
    case "text"         => Some(Normalization.text(s))
    case other          => throw new AssertionError(s"unknown kind $other")
  }

  private val textFunctions: Vector[(String, String => String)] = Vector(
    "Normalization.text" -> Normalization.text,
    "Normalization.title" -> Normalization.title,
    "Normalization.name" -> Normalization.name,
    "Normalization.label" -> Normalization.label
  )

  // The Python run -------------------------------------------------------------------

  private val idCases: Vector[Case] =
    doiInputs.map(Case("doi", _)) ++ orcidInputs.map(Case("orcid", _)) ++
      openAlexWorkInputs.map(Case("openalex_W", _)) ++
      openAlexAuthorInputs.map(Case("openalex_A", _)) ++
      openAlexAnyInputs.map(Case("openalex_any", _)) ++ dblpKeyInputs.map(Case("dblp_key", _))

  private val textCases: Vector[Case] = textInputs.map(Case("text", _))

  /** Every code point used by the text cases, their Java NFKD forms and their lowercase forms. */
  private val codePoints: Vector[Int] =
    textInputs
      .flatMap { s =>
        val d = Normalizer.normalize(s, Normalizer.Form.NFKD)
        Seq(s, d, d.toLowerCase(java.util.Locale.ROOT))
      }
      .flatMap(_.codePoints().toArray.toVector)
      .distinct
      .sorted

  private val categoryCases: Vector[Case] =
    codePoints.map(cp => Case("category", new String(Character.toChars(cp))))

  private val anchorCases: Vector[Case] = anchors.map((k, i, _) => Case(k, i))
  private val urlCases: Vector[Case] = dblpUrls.map((u, k) => Case("dblp_key", k))

  private val allCases: Vector[Case] =
    (idCases ++ textCases ++ categoryCases ++ anchorCases ++ urlCases).distinct

  private lazy val oracle: Try[Oracle] = Try(runOracle(allCases))

  private def python(c: Case): PyResult = oracle match {
    case Success(o) =>
      o.results.getOrElse(c, throw new AssertionError(s"oracle returned no result for $c"))
    case Failure(e) => throw new AssertionError(s"Python oracle unavailable: ${e.getMessage}", e)
  }

  private def versions: String = oracle match {
    case Success(o) =>
      s"python ${o.pythonVersion} unicodedata ${o.unidataVersion}; java " +
        s"${System.getProperty("java.version")}"
    case Failure(_) => "python unavailable"
  }

  // Tests ----------------------------------------------------------------------------

  test("python3 runs the oracle with -I -B and answers every case") {
    oracle match {
      case Success(o) => assertEquals(o.results.size, allCases.size)
      case Failure(e) => fail(e.getMessage)
    }
  }

  test("both runtimes give every code point of the text cases the same general category") {
    val skew = codePoints.flatMap { cp =>
      val c = Case("category", new String(Character.toChars(cp)))
      val py = python(c).value.getOrElse("<error>")
      val java = javaCategory(cp)
      if (py == java) None else Some(f"U+$cp%04X java $java python $py")
    }
    assert(
      skew.isEmpty,
      s"Unicode table skew ($versions); text disagreements on these code points are " +
        s"version skew, not normalizer defects:\n${skew.mkString("\n")}"
    )
  }

  for (c <- idCases) {
    test(s"${c.kind} agrees: ${show(c.input)}") {
      val py = python(c).value
      val sc = core(c.kind, c.input)
      assert(
        py == sc,
        s"""disagreement on ${c.kind}
           |  input:  ${show(c.input)}
           |  core:   ${shown(sc)}
           |  python: ${python(c).describe}""".stripMargin
      )
    }
  }

  for (c <- textCases) {
    test(s"text rule agrees: ${show(c.input)}") {
      val py = python(c).value
      val diffs = textFunctions.flatMap { (name, f) =>
        val sc = Try(f(c.input)).fold(e => s"threw $e", show)
        if (py.map(show).contains(sc)) None else Some(s"  $name: $sc")
      }
      assert(
        diffs.isEmpty,
        s"""disagreement with the documented text rule ($versions)
           |  input:  ${show(c.input)}
           |  python: ${python(c).describe}
           |${diffs.mkString("\n")}""".stripMargin
      )
    }
  }

  for ((kind, input, expected) <- anchors) {
    test(s"$kind matches its hand-derived normal form: ${show(input)}") {
      val c = Case(kind, input)
      val py = python(c).value
      val sc = core(kind, input)
      assert(
        py == expected && sc == expected,
        s"""expected ${shown(expected)}
           |  input:  ${show(input)}
           |  core:   ${shown(sc)}
           |  python: ${python(c).describe}""".stripMargin
      )
    }
  }

  test("a DBLP record URL core accepts reduces to the key linkage_keys.py gives for the bare key") {
    val diffs = dblpUrls.flatMap { (url, key) =>
      val sc = ExternalIds.normalizeDblpRecordKey(url).toOption
      val py = python(Case("dblp_key", key)).value
      if (sc.isDefined && sc == py) None
      else Some(s"  ${show(url)}: core ${shown(sc)}, python(bare key) ${shown(py)}")
    }
    assert(diffs.isEmpty, diffs.mkString("\n"))
  }

  // Runner ---------------------------------------------------------------------------

  private def runOracle(cases: Vector[Case]): Oracle = {
    val root = repoRoot()
    val script = root.resolve("tests/contracts/python/normalizer_oracle.py")
    val linkageKeys = root.resolve("datasets/scripts/linkage_keys.py")
    val dir = Files.createTempDirectory("normalizer-oracle")
    val in = dir.resolve("in.json")
    val out = dir.resolve("out.json")
    val err = dir.resolve("err.txt")
    try {
      val request =
        ujson.Obj(
          "cases" -> ujson.Arr.from(cases.map(c => ujson.Obj("kind" -> c.kind, "input" -> c.input)))
        )
      Files.write(in, ujson.write(request).getBytes(StandardCharsets.UTF_8))
      val pb = new ProcessBuilder(
        "python3",
        "-I",
        "-B",
        script.toString,
        linkageKeys.toString,
        in.toString,
        out.toString
      ).directory(dir.toFile)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(err.toFile)
      val process =
        try pb.start()
        catch {
          case e: IOException =>
            throw new IllegalStateException(
              "python3 is required by this contract test and was not found on PATH " +
                s"(${e.getMessage}); install Python 3.8 or later",
              e
            )
        }
      if (!process.waitFor(120, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        throw new IllegalStateException("python3 oracle did not finish within 120 s")
      }
      val stderr = new String(Files.readAllBytes(err), StandardCharsets.UTF_8)
      if (process.exitValue() != 0)
        throw new IllegalStateException(
          s"python3 oracle exited with ${process.exitValue()}:\n$stderr"
        )
      val response = ujson.read(new String(Files.readAllBytes(out), StandardCharsets.UTF_8))
      val results = response("results").arr.toVector.map { r =>
        if (r("ok").bool) PyResult(Some(r("value").str), None)
        else PyResult(None, Some(r("error").str))
      }
      if (results.size != cases.size)
        throw new IllegalStateException(s"oracle answered ${results.size} of ${cases.size}")
      Oracle(response("python").str, response("unidata").str, cases.zip(results).toMap)
    } finally {
      Seq(in, out, err).foreach(Files.deleteIfExists)
      Files.deleteIfExists(dir)
    }
  }

  private def repoRoot(): Path = {
    val start = Paths.get(System.getProperty("user.dir")).toAbsolutePath
    Iterator
      .iterate(start)(_.getParent)
      .takeWhile(_ != null)
      .find(p => Files.isRegularFile(p.resolve("datasets/scripts/linkage_keys.py")))
      .getOrElse(
        throw new IllegalStateException(s"no datasets/scripts/linkage_keys.py above $start")
      )
  }
}

object NormalizerAgreementContractSuite {

  final case class Case(kind: String, input: String)

  final case class PyResult(value: Option[String], error: Option[String]) {
    def describe: String = value match {
      case Some(v) => show(v)
      case None    => s"rejected (${error.getOrElse("")})"
    }
  }

  final case class Oracle(
      pythonVersion: String,
      unidataVersion: String,
      results: Map[Case, PyResult]
  )

  /** Printable ASCII kept, everything else as U+XXXX, so invisible inputs stay readable. */
  def show(s: String): String =
    "\"" + s
      .codePoints()
      .toArray
      .map { cp =>
        if (cp >= 0x20 && cp < 0x7f && cp != '\\'.toInt) cp.toChar.toString
        else f"\\u{$cp%04X}"
      }
      .mkString + "\""

  def shown(o: Option[String]): String = o.fold("rejected")(show)

  def javaCategory(cp: Int): String = Character.getType(cp) match {
    case Character.UPPERCASE_LETTER          => "Lu"
    case Character.LOWERCASE_LETTER          => "Ll"
    case Character.TITLECASE_LETTER          => "Lt"
    case Character.MODIFIER_LETTER           => "Lm"
    case Character.OTHER_LETTER              => "Lo"
    case Character.NON_SPACING_MARK          => "Mn"
    case Character.ENCLOSING_MARK            => "Me"
    case Character.COMBINING_SPACING_MARK    => "Mc"
    case Character.DECIMAL_DIGIT_NUMBER      => "Nd"
    case Character.LETTER_NUMBER             => "Nl"
    case Character.OTHER_NUMBER              => "No"
    case Character.SPACE_SEPARATOR           => "Zs"
    case Character.LINE_SEPARATOR            => "Zl"
    case Character.PARAGRAPH_SEPARATOR       => "Zp"
    case Character.CONTROL                   => "Cc"
    case Character.FORMAT                    => "Cf"
    case Character.PRIVATE_USE               => "Co"
    case Character.SURROGATE                 => "Cs"
    case Character.UNASSIGNED                => "Cn"
    case Character.DASH_PUNCTUATION          => "Pd"
    case Character.START_PUNCTUATION         => "Ps"
    case Character.END_PUNCTUATION           => "Pe"
    case Character.CONNECTOR_PUNCTUATION     => "Pc"
    case Character.OTHER_PUNCTUATION         => "Po"
    case Character.MATH_SYMBOL               => "Sm"
    case Character.CURRENCY_SYMBOL           => "Sc"
    case Character.MODIFIER_SYMBOL           => "Sk"
    case Character.OTHER_SYMBOL              => "So"
    case Character.INITIAL_QUOTE_PUNCTUATION => "Pi"
    case Character.FINAL_QUOTE_PUNCTUATION   => "Pf"
    case other                               => s"?$other"
  }
}
