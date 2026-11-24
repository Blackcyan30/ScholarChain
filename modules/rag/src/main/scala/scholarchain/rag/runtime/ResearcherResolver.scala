package scholarchain.rag.runtime

import java.util.Locale

import scholarchain.core.ids.{ExternalIds, Normalization, StableIds}
import scholarchain.core.model.CanonicalResearcher
import scholarchain.core.validation.Validator

enum IdentityLookup:
  case CanonicalId(value: String)
  case Orcid(value: String)
  case OpenAlexAuthorId(value: String)
  case DblpPersonKey(value: String)
  case ExactName(normalized: String)

/** Only aliases from accepted identity output and observed confidence belong here. Source record
  * pointers, ORCID, DBLP, OpenAlex and affiliation IDs are on the canonical record.
  */
final case class IdentityCandidate(
    researcher: CanonicalResearcher,
    acceptedAliases: Vector[String] = Vector.empty,
    coauthorHints: Vector[String] = Vector.empty,
    confidence: Option[Double] = None
)

final case class IdentityMatches(candidates: Vector[IdentityCandidate], complete: Boolean)

trait IdentityReader:
  /** Find exact matches in one pinned entity-resolution dataset. If the candidate ceiling was hit
    * before all matching canonical identities could be examined, return complete = false.
    */
  def find(lookup: IdentityLookup, limit: Int): Either[QueryIssue, IdentityMatches]

enum IdentityStatus:
  case Resolved, Ambiguous, Missing, Incomplete

final case class SeedIdentity(
    seed: String,
    lookup: IdentityLookup,
    status: IdentityStatus,
    candidates: Vector[IdentityCandidate]
)

final case class IdentityResolution(seeds: Vector[SeedIdentity]):
  def resolvedIds: Option[Vector[String]] =
    Option.when(seeds.forall(_.status == IdentityStatus.Resolved)) {
      seeds.map(_.candidates.head.researcher.researcherId)
    }

final class ResearcherResolver(reader: IdentityReader, maxCandidates: Int = 10):
  require(maxCandidates >= 2 && maxCandidates <= 100, "invalid identity candidate limit")

  def resolve(seeds: Vector[String]): Either[QueryIssue, IdentityResolution] =
    if seeds.size > QueryBounds.MaxSeeds then
      Left(QueryIssue.InvalidRequest("too many researcher seeds"))
    else
      seeds
        .foldLeft[Either[QueryIssue, Vector[SeedIdentity]]](Right(Vector.empty)) { (result, seed) =>
          for
            previous <- result
            lookup <- ResearcherResolver.lookup(seed)
            matches <- reader.find(lookup, maxCandidates)
            resolution <- resolveMatches(seed, lookup, matches)
          yield previous :+ resolution
        }
        .map(IdentityResolution.apply)

  private def resolveMatches(
      seed: String,
      lookup: IdentityLookup,
      matches: IdentityMatches
  ): Either[QueryIssue, SeedIdentity] =
    val rows = matches.candidates
    val pinnedRuns = rows
      .map(row => (row.researcher.provenance.runId, row.researcher.provenance.policyVersion))
      .distinct
    if rows.size > maxCandidates || pinnedRuns.size > 1 ||
      rows.map(_.researcher.researcherId).distinct.size != rows.size || !rows.forall(validCandidate)
    then Left(QueryIssue.InvalidData("invalid or inconsistent identity matches"))
    else
      val candidates = rows
        .filter(matchesLookup(lookup, _))
        .sortBy(row => (-row.confidence.getOrElse(-1.0), row.researcher.researcherId))
      val status =
        if !matches.complete then IdentityStatus.Incomplete
        else if candidates.isEmpty then IdentityStatus.Missing
        else if candidates.size > 1 then IdentityStatus.Ambiguous
        else IdentityStatus.Resolved
      Right(SeedIdentity(seed, lookup, status, candidates))

  private def validCandidate(candidate: IdentityCandidate): Boolean =
    Validator.canonicalResearcher.validate(candidate.researcher).isEmpty &&
      candidate.acceptedAliases.size <= 100 && candidate.acceptedAliases.forall(
        QueryBounds.label
      ) &&
      candidate.coauthorHints.size <= 100 && candidate.coauthorHints.forall(
        StableIds.isResearcherId
      ) &&
      candidate.confidence.forall(value => value.isFinite && value >= 0.0 && value <= 1.0)

  private def matchesLookup(lookup: IdentityLookup, row: IdentityCandidate): Boolean =
    val researcher = row.researcher
    lookup match
      case IdentityLookup.CanonicalId(value)      => researcher.researcherId == value
      case IdentityLookup.Orcid(value)            => researcher.orcid.contains(value)
      case IdentityLookup.OpenAlexAuthorId(value) => researcher.openAlexAuthorIds.contains(value)
      case IdentityLookup.DblpPersonKey(value)    => researcher.dblpPersonKeys.contains(value)
      case IdentityLookup.ExactName(value)        =>
        researcher.normalizedName == value || Normalization.name(researcher.displayName) == value ||
        row.acceptedAliases.exists(alias => Normalization.name(alias) == value)

object ResearcherResolver:
  private[runtime] def lookup(seed: String): Either[QueryIssue, IdentityLookup] =
    val invalid = Left(QueryIssue.InvalidRequest("invalid researcher name or exact identifier"))
    if !QueryBounds.label(seed) then invalid
    else if StableIds.isResearcherId(seed) then Right(IdentityLookup.CanonicalId(seed))
    else
      val lower = seed.toLowerCase(Locale.ROOT)
      val orcid = ExternalIds.normalizeOrcid(seed.stripPrefix("orcid:")).toOption
      val openAlex = ExternalIds
        .normalizeOpenAlex(seed.stripPrefix("openalex:"), Set(ExternalIds.OpenAlexAuthor))
        .toOption
      val dblp =
        if lower.startsWith("dblp:") || lower.matches("https?://(?:www\\.)?dblp\\.org/.*") ||
          lower.startsWith("homepages/")
        then ExternalIds.normalizeDblpPersonKey(seed.stripPrefix("dblp:")).toOption
        else None
      orcid
        .map(IdentityLookup.Orcid.apply)
        .orElse(openAlex.map(IdentityLookup.OpenAlexAuthorId.apply))
        .orElse(dblp.map(IdentityLookup.DblpPersonKey.apply)) match
        case Some(exact)                                             => Right(exact)
        case None if seed.matches("[\\p{L}\\p{M}\\p{N} .,'’()\\-]+") =>
          val normalized = Normalization.name(seed)
          if normalized.nonEmpty then Right(IdentityLookup.ExactName(normalized)) else invalid
        case None => invalid
