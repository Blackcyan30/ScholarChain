package scholarchain.core.ids

import java.nio.charset.StandardCharsets.UTF_8
import java.util.{HexFormat, Locale}
import scholarchain.core.model.{ExactIdType, OrcidWorkIdentifier, SourceType}

/** Canonical DOI and arXiv identifiers from ORCID work items. Callers evaluate relationships. */
object OrcidWorkIdentifiers:
  final case class Normalized(idType: ExactIdType, value: String, workId: String)

  enum Rejection:
    case MalformedUnicode, UnsupportedKind, InvalidIdentifier

  private val HttpUrlPrefix = """\A[\p{javaWhitespace}\p{javaSpaceChar}\x{85}]*(?i:https?://)""".r
  private val InvalidEscape = """%(?![0-9A-Fa-f]{2})""".r
  private val SupplementaryCodePoint = """[\x{10000}-\x{10FFFF}]""".r
  private val PercentEscape = HexFormat.of().withPrefix("%")

  def normalize(identifier: OrcidWorkIdentifier): Either[Rejection, Normalized] =
    val raw = identifier.value
    if !UTF_8.newEncoder().canEncode(raw) then Left(Rejection.MalformedUnicode)
    else if !identifier.kind.forall(_ <= '\u007f') then Left(Rejection.UnsupportedKind)
    else
      identifier.kind.toLowerCase(Locale.ROOT) match
        case "doi" => doiInput(raw).flatMap(workIdentifier(ExactIdType.Doi, SourceType.Crossref, _))
        case "arxiv" => workIdentifier(ExactIdType.Arxiv, SourceType.Arxiv, raw)
        case _       => Left(Rejection.UnsupportedKind)

  private def doiInput(raw: String): Either[Rejection, String] =
    if HttpUrlPrefix.findPrefixOf(raw).isEmpty then Right(raw)
    else if InvalidEscape.findFirstIn(raw).nonEmpty then Left(Rejection.InvalidIdentifier)
    else
      // Pass supplementary URL characters to the shared decoder as complete UTF-8 bytes.
      // Its literal input path encodes individual UTF-16 code units.
      Right(
        SupplementaryCodePoint.replaceAllIn(
          raw,
          m => PercentEscape.formatHex(m.matched.getBytes(UTF_8))
        )
      )

  private def workIdentifier(
      idType: ExactIdType,
      source: SourceType,
      raw: String
  ): Either[Rejection, Normalized] =
    for
      namespace <- StableIds.workNamespace(source).toRight(Rejection.InvalidIdentifier)
      workId <- StableIds.workId(source, raw).left.map(_ => Rejection.InvalidIdentifier)
    yield Normalized(idType, workId.stripPrefix(s"${StableIds.Work}:$namespace:"), workId)
