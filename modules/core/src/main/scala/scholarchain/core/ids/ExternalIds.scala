package scholarchain.core.ids

/** Why an external identifier or a stable ID could not be accepted. */
final case class IdError(idType: String, input: String, reason: String):
  def message: String = s"invalid $idType '$input': $reason"

/** Normal forms of the external identifiers ScholarChain accepts. Every external identifier is put
  * in its normal form before it enters a record field or a stable ID. Each `normalizeX` accepts the
  * listed input spellings and returns the normal form; `isX` is true only for a value that is
  * already in normal form (normalizing it is the identity).
  *
  * Prefix matching is ASCII case-insensitive. Leading and trailing Unicode whitespace is trimmed
  * and any whitespace inside is rejected. Only `normalizeDoi` percent-decodes (a DOI URL body, as
  * UTF-8). No function guesses or repairs a value.
  */
object ExternalIds:

  private def foldAscii(c: Char): Char = if c >= 'A' && c <= 'Z' then (c + 32).toChar else c

  /** Prefix test that folds A-Z only, so non-ASCII letters never match an ASCII prefix. */
  private def startsWithAsciiCi(s: String, p: String): Boolean =
    s.length >= p.length && p.indices.forall(i => foldAscii(s.charAt(i)) == foldAscii(p.charAt(i)))

  private def stripPrefixCi(s: String, prefixes: Seq[String]): String =
    prefixes
      .find(p => startsWithAsciiCi(s, p))
      .map(p => s.substring(p.length))
      .getOrElse(s)

  /** Unicode whitespace: Java whitespace, space separators (U+00A0, U+2007, U+202F, ...) and
    * U+0085. Matches Python `str.isspace`, so core and the dataset normalizer agree.
    */
  private def isWs(ch: Char): Boolean =
    Character.isWhitespace(ch) || Character.isSpaceChar(ch) || ch == '\u0085'

  private def trimU(s: String): String =
    val a = s.indexWhere(c => !isWs(c))
    if a < 0 then "" else s.substring(a, s.lastIndexWhere(c => !isWs(c)) + 1)

  private def hasWs(s: String): Boolean = s.exists(isWs)

  private def fail(idType: String, input: String, reason: String) =
    Left(IdError(idType, input, reason))

  // DOI -----------------------------------------------------------------------------------------

  private val DoiUrlPrefixes =
    Seq("https://doi.org/", "http://doi.org/", "https://dx.doi.org/", "http://dx.doi.org/")
  private val DoiPattern = "^10\\.[0-9]{4,9}(\\.[0-9]+)*/.+$".r

  private def asciiUpper(c: Char): Char = if c >= 'a' && c <= 'z' then (c - 32).toChar else c

  /** Lowercases ASCII A-Z only; every other character is kept. */
  private def asciiLower(s: String): String =
    s.map(ch => if ch >= 'A' && ch <= 'Z' then (ch + 32).toChar else ch)

  /** Decodes %XX escapes as UTF-8 (a `+` stays a `+`); None on a malformed escape. */
  private def percentDecode(s: String): Option[String] =
    val out = new java.io.ByteArrayOutputStream()
    var i = 0
    var ok = true
    while ok && i < s.length do
      val ch = s.charAt(i)
      if ch == '%' then
        if i + 2 < s.length then
          val hi = Character.digit(s.charAt(i + 1), 16)
          val lo = Character.digit(s.charAt(i + 2), 16)
          if hi < 0 || lo < 0 then ok = false else out.write(hi * 16 + lo)
          i += 3
        else ok = false
      else
        out.writeBytes(ch.toString.getBytes(java.nio.charset.StandardCharsets.UTF_8))
        i += 1
    if !ok then None
    else
      val decoder = java.nio.charset.StandardCharsets.UTF_8
        .newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
      scala.util.Try(decoder.decode(java.nio.ByteBuffer.wrap(out.toByteArray)).toString).toOption

  /** DOI normal form: the bare DOI `10.<registrant>/<suffix>`, ASCII letters lowercased (DOI names
    * are case-insensitive for ASCII), every other character unchanged, matching
    * `^10\.[0-9]{4,9}(\.[0-9]+)*\/.+$` with no Unicode whitespace. Steps: trim; remove one resolver
    * prefix (`https://doi.org/`, `http://doi.org/`, `https://dx.doi.org/`, `http://dx.doi.org/`,
    * case-insensitive) and percent-decode the rest as UTF-8; otherwise remove one leading `doi:`
    * without decoding; lowercase ASCII; check the pattern. Example:
    * `https://doi.org/10.1109/DAC18072.2020.9218722` -> `10.1109/dac18072.2020.9218722`.
    */
  def normalizeDoi(raw: String): Either[IdError, String] =
    val t = trimU(raw)
    val urlPrefix = DoiUrlPrefixes.find(p => startsWithAsciiCi(t, p))
    val body = urlPrefix match
      case Some(p) => percentDecode(t.substring(p.length))
      case None    => Some(stripPrefixCi(t, Seq("doi:")))
    body.map(asciiLower) match
      case Some(s) if !hasWs(s) && DoiPattern.matches(s) => Right(s)
      case Some(_) => fail("DOI", raw, "expected 10.<registrant>/<suffix> with no whitespace")
      case None    => fail("DOI", raw, "malformed percent-encoding in a DOI URL")

  def isDoi(s: String): Boolean = normalizeDoi(s) == Right(s)

  // ORCID ---------------------------------------------------------------------------------------

  private val OrcidPrefixes = Seq("https://orcid.org/", "http://orcid.org/")
  private val OrcidHyphenated = "^[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}[0-9Xx]$".r

  /** ISO 7064 MOD 11-2 check character over the first 15 digits of an ORCID iD. */
  def orcidCheckCharacter(first15Digits: String): Char =
    require(first15Digits.length == 15 && first15Digits.forall(_.isDigit), "need 15 digits")
    val total = first15Digits.foldLeft(0)((acc, c) => (acc + (c - '0')) * 2)
    val result = (12 - total % 11) % 11
    if result == 10 then 'X' else ('0' + result).toChar

  /** ORCID normal form: `dddd-dddd-dddd-dddC`, four hyphen-separated groups, check character C a
    * digit or uppercase `X`, valid under ISO 7064 MOD 11-2. Steps: trim; remove one
    * `https://orcid.org/` or `http://orcid.org/` prefix (case-insensitive); uppercase a final `x`;
    * check the pattern and the check character. Input without hyphens is rejected, not repaired.
    * Example: `https://orcid.org/0000-0002-1825-0097` -> `0000-0002-1825-0097`.
    */
  def normalizeOrcid(raw: String): Either[IdError, String] =
    val s = stripPrefixCi(trimU(raw), OrcidPrefixes)
    if hasWs(s) || !OrcidHyphenated.matches(s) then
      fail("ORCID", raw, "expected dddd-dddd-dddd-dddC (C a digit or X)")
    else
      val id = s.init + asciiUpper(s.last)
      val digits = id.replace("-", "")
      val expected = orcidCheckCharacter(digits.take(15))
      if digits.last != expected then
        fail("ORCID", raw, s"check character is ${digits.last}, expected $expected")
      else Right(id)

  def isOrcid(s: String): Boolean = normalizeOrcid(s) == Right(s)

  // OpenAlex ------------------------------------------------------------------------------------

  /** OpenAlex entity letters: W work, A author, S source, I institution, P publisher, F funder, G
    * award, T topic.
    */
  val OpenAlexWork: Char = 'W'
  val OpenAlexAuthor: Char = 'A'
  val OpenAlexSource: Char = 'S'
  val OpenAlexInstitution: Char = 'I'
  val OpenAlexPublisher: Char = 'P'
  val OpenAlexFunder: Char = 'F'
  val OpenAlexAward: Char = 'G'
  val OpenAlexTopic: Char = 'T'

  private val OpenAlexPrefixes = Seq("https://openalex.org/", "http://openalex.org/")
  private val OpenAlexEntityPaths =
    Seq(
      "works/",
      "authors/",
      "sources/",
      "institutions/",
      "publishers/",
      "funders/",
      "awards/",
      "topics/"
    )
  private val OpenAlexPattern = "^[WASIPFGT][1-9][0-9]*$".r

  /** OpenAlex normal form: the short ID, uppercase entity letter then digits without a leading
    * zero, for example `W2064053341`. Steps: trim; remove one `https://openalex.org/` or
    * `http://openalex.org/` prefix (case-insensitive) and then one optional entity path such as
    * `works/`; uppercase the first letter; check the pattern and that the letter is one of
    * `allowed`.
    */
  def normalizeOpenAlex(raw: String, allowed: Set[Char]): Either[IdError, String] =
    val t = trimU(raw)
    val hadPrefix = OpenAlexPrefixes.exists(p => startsWithAsciiCi(t, p))
    val s1 = stripPrefixCi(t, OpenAlexPrefixes)
    val s0 = if hadPrefix then stripPrefixCi(s1, OpenAlexEntityPaths) else s1
    val s = if s0.isEmpty then s0 else asciiUpper(s0.head).toString + s0.tail
    if hasWs(s) || !OpenAlexPattern.matches(s) then
      fail("OpenAlex ID", raw, "expected an entity letter (W,A,S,I,P,F,G,T) then digits")
    else if !allowed.contains(s.head) then
      fail("OpenAlex ID", raw, s"entity letter must be one of ${allowed.toSeq.sorted.mkString}")
    else Right(s)

  def isOpenAlex(s: String, allowed: Set[Char]): Boolean = normalizeOpenAlex(s, allowed) == Right(s)

  // arXiv ---------------------------------------------------------------------------------------

  private val ArxivPrefixes = Seq("https://arxiv.org/abs/", "http://arxiv.org/abs/", "arxiv:")
  private val ArxivNew = "^[0-9]{4}\\.[0-9]{4,5}$".r
  private val ArxivOld = "^[a-z]+(-[a-z]+)*(\\.[A-Z]{2})?/[0-9]{7}$".r
  private val ArxivVersion = "v[0-9]+$".r

  /** arXiv normal form: identifier without version suffix and without prefix. New scheme
    * `YYMM.NNNN` or `YYMM.NNNNN` (for example `1706.03762`); old scheme `archive(.SC)?/YYMMNNN`
    * with case kept (for example `math.GT/0309136`, `hep-th/9901001`). Accepts a trailing `vN`
    * (removed) and the prefixes `arXiv:`, `https://arxiv.org/abs/` and `http://arxiv.org/abs/`.
    */
  def normalizeArxiv(raw: String): Either[IdError, String] =
    val s = ArxivVersion.replaceFirstIn(stripPrefixCi(trimU(raw), ArxivPrefixes), "")
    if !hasWs(s) && (ArxivNew.matches(s) || ArxivOld.matches(s)) then Right(s)
    else fail("arXiv ID", raw, "expected YYMM.NNNN(N) or archive(.SC)/YYMMNNN")

  def isArxiv(s: String): Boolean = normalizeArxiv(s) == Right(s)

  // DBLP ----------------------------------------------------------------------------------------

  private val DblpRecPrefixes = Seq("https://dblp.org/rec/", "http://dblp.org/rec/")
  private val DblpPidPrefixes = Seq("https://dblp.org/pid/", "http://dblp.org/pid/")
  private val DblpSuffixes = Seq(".html", ".xml", ".bib")
  private val DblpRecordPattern = "^[a-z]+(/[^\\s/]+)+$".r
  private val DblpPersonPattern = "^homepages(/[^\\s/]+){2,}$".r
  private val DblpStreamPattern = "^[a-z]+/[^\\s/]+$".r

  private def stripUrl(raw: String, prefixes: Seq[String]): (String, Boolean) =
    val t = trimU(raw)
    prefixes.find(p => startsWithAsciiCi(t, p)) match
      case None    => (t, false)
      case Some(p) =>
        val s = t.substring(p.length)
        (DblpSuffixes.find(s.endsWith).map(x => s.dropRight(x.length)).getOrElse(s), true)

  /** DBLP record key normal form: the `key` attribute of a DBLP XML record, case kept, verbatim and
    * case-sensitive, matching `^[a-z]+(/[^\s/]+)+$` (two or more `/`-separated segments), not
    * starting with `homepages/`. Examples: `conf/kdd/SmithJ19`, `phd/Ley2006`-style two-segment
    * keys such as `ms/Brown92`. Whether `dblpnote/` records are kept is a parser policy, not an ID
    * rule. Accepts the bare key and `https://dblp.org/rec/<key>` (or `http://`), optionally ending
    * in `.html`, `.xml` or `.bib`.
    */
  def normalizeDblpRecordKey(raw: String): Either[IdError, String] =
    val (s, _) = stripUrl(raw, DblpRecPrefixes)
    if s.startsWith("homepages/") then
      fail("DBLP record key", raw, "homepages/ keys are person keys")
    else if !hasWs(s) && DblpRecordPattern.matches(s) then Right(s)
    else fail("DBLP record key", raw, "expected <type>/<segment>[/<segment>...]")

  def isDblpRecordKey(s: String): Boolean = normalizeDblpRecordKey(s) == Right(s)

  /** DBLP person key normal form: the key of the person's `homepages/` record, case kept, for
    * example `homepages/80/1234` or `homepages/s/JohnSmith`. Accepts the bare key and the PID URL
    * `https://dblp.org/pid/<pid>` (or `http://`, optional `.html`, `.xml` or `.bib`), which maps to
    * `homepages/<pid>`.
    */
  def normalizeDblpPersonKey(raw: String): Either[IdError, String] =
    val (s0, wasUrl) = stripUrl(raw, DblpPidPrefixes)
    val s = if wasUrl then "homepages/" + s0 else s0
    if !hasWs(s) && DblpPersonPattern.matches(s) then Right(s)
    else fail("DBLP person key", raw, "expected homepages/<a>/<b>")

  def isDblpPersonKey(s: String): Boolean = normalizeDblpPersonKey(s) == Right(s)

  /** DBLP stream key normal form: the first two segments of a record key, for example `conf/kdd` or
    * `journals/tkde`.
    */
  def normalizeDblpStreamKey(raw: String): Either[IdError, String] =
    val s = trimU(raw)
    if !hasWs(s) && DblpStreamPattern.matches(s) then Right(s)
    else fail("DBLP stream key", raw, "expected <type>/<stream>")

  def isDblpStreamKey(s: String): Boolean = normalizeDblpStreamKey(s) == Right(s)

  /** Stream key of a DBLP record key: its first two segments when the key has three or more
    * segments; `Right(None)` for a two-segment key (for example `ms/Brown92`), which has no venue
    * stream. Left when the key is not a valid record key.
    */
  def dblpStreamKeyOf(recordKey: String): Either[IdError, Option[String]] =
    normalizeDblpRecordKey(recordKey).map { k =>
      val parts = k.split('/')
      if parts.length >= 3 then Some(parts.take(2).mkString("/")) else None
    }

  // Semantic Scholar ----------------------------------------------------------------------------

  private val S2PaperPattern = "^[0-9a-f]{40}$".r
  private val S2AuthorPattern = "^[1-9][0-9]*$".r

  /** Semantic Scholar paper ID normal form: 40 lowercase hex characters (input is lowercased). */
  def normalizeS2PaperId(raw: String): Either[IdError, String] =
    val s = asciiLower(trimU(raw))
    if !hasWs(s) && S2PaperPattern.matches(s) then Right(s)
    else fail("Semantic Scholar paper ID", raw, "expected 40 hex characters")

  def isS2PaperId(s: String): Boolean = normalizeS2PaperId(s) == Right(s)

  /** Semantic Scholar author ID normal form: decimal digits, no leading zero. */
  def normalizeS2AuthorId(raw: String): Either[IdError, String] =
    val s = trimU(raw)
    if !hasWs(s) && S2AuthorPattern.matches(s) then Right(s)
    else fail("Semantic Scholar author ID", raw, "expected decimal digits")

  def isS2AuthorId(s: String): Boolean = normalizeS2AuthorId(s) == Right(s)

  // ROR -----------------------------------------------------------------------------------------

  private val RorPrefixes = Seq("https://ror.org/", "http://ror.org/", "ror.org/")
  private val RorPattern = "^0[0-9a-hjkmnp-tv-z]{6}[0-9]{2}$".r

  /** ROR ID normal form: 9 lowercase characters, `0`, six Crockford base32 characters (no i, l, o,
    * u), two checksum digits, for example `03yrm5c26`. Accepts the prefixes `https://ror.org/`,
    * `http://ror.org/` and `ror.org/`. The checksum digits are not verified.
    */
  def normalizeRor(raw: String): Either[IdError, String] =
    val s = asciiLower(stripPrefixCi(trimU(raw), RorPrefixes))
    if !hasWs(s) && RorPattern.matches(s) then Right(s)
    else fail("ROR ID", raw, "expected 0 + 6 Crockford base32 characters + 2 digits")

  def isRor(s: String): Boolean = normalizeRor(s) == Right(s)
