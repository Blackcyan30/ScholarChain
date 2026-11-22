package scholarchain.hadoop.team

import scholarchain.core.ids.{Normalization, StableIds}
import scholarchain.core.model.{
  AuthorMention,
  AuthorshipRecord,
  Provenance,
  PublicationTeam,
  SourceType,
  WorkRecord
}
import scholarchain.hadoop.common.RunContext

/** Pure logic of J07: a WorkRecord becomes its author-paper records and its publication team.
  *
  * Provisional researcher key (before entity resolution there is no canonical researcher), all
  * built with core `StableIds`:
  *   - a validated ORCID gives `researcher:orcid:<ORCID>` (final, ORCID is the strongest anchor);
  *   - else a DBLP person key gives `researcher:sc1:` of the `dblp-person:` anchor;
  *   - else the mention itself is the anchor: `researcher:sc1:` of the mention ID.
  *
  * Phase 5 and 6 replace the mention-anchored IDs by the canonical ones through the mention ID
  * (every AuthorshipRecord keeps it); core's own anchor rule (the DBLP person key when a cluster
  * has exactly one, else the smallest mention ID) is what makes a singleton cluster keep the
  * provisional ID.
  *
  * Repeated author on one paper: mentions of one work with the same ORCID, the same DBLP person key
  * or, without either, the same normalized raw name collapse to the first mention. Every mention
  * keeps its AuthorshipRecord, all pointing at the collapsed researcher, so the team has distinct
  * researcher IDs (the core validator demands it) and J08 can never produce a self-pair.
  *
  * Team fields `mentionIds` and `positions` are parallel to `researcherIds` and name each
  * researcher's first mention (positions strictly ascending); provenance holds the work ID.
  */
object TeamBuilder:
  val PolicyVersion = "publication-team-v2"

  /** Match confidence of an ORCID or DBLP person key anchor. */
  val AnchoredConfidence = 1.0

  /** Match confidence of a mention or name anchored ID: no match evidence exists yet. */
  val ProvisionalConfidence = 0.0

  final case class Built(
      authorship: Vector[AuthorshipRecord],
      team: Option[PublicationTeam],
      collapsed: Int
  )

  private final case class Resolved(collapseKey: String, researcherId: String, confidence: Double)

  private def resolve(m: AuthorMention): Either[String, Resolved] =
    def err[A](r: Either[scholarchain.core.ids.IdError, A]): Either[String, A] =
      r.left.map(e => s"mention ${m.mentionId}: ${e.message}")
    m.orcid match
      case Some(o) =>
        err(StableIds.researcherIdFromOrcid(o)).map(id => Resolved("orcid:" + id, id, 1.0))
      case None =>
        m.dblpPersonKey match
          case Some(k) =>
            for
              anchor <- err(StableIds.Anchor.dblpPerson(k))
              id <- err(StableIds.scholarChainResearcherId(anchor))
            yield Resolved("person:" + anchor, id, AnchoredConfidence)
          case None =>
            for
              anchor <- err(StableIds.Anchor.mention(m.mentionId))
              id <- err(StableIds.scholarChainResearcherId(anchor))
            yield Resolved("name:" + Normalization.name(m.rawName), id, ProvisionalConfidence)

  /** Left carries the reason the work cannot be built (an invalid identifier). A work without
    * authors yields no team (a team needs at least one researcher) and no authorship.
    */
  def build(work: WorkRecord, run: RunContext): Either[String, Built] =
    val mentions = work.authors.sortBy(_.position)
    val resolved = mentions.foldLeft[Either[String, Vector[(AuthorMention, Resolved)]]](
      Right(Vector.empty)
    )((acc, m) => acc.flatMap(v => resolve(m).map(r => v :+ ((m, r)))))
    resolved.map { all =>
      // First mention of a collapse key owns the researcher ID.
      val firstOf = all.foldLeft(Map.empty[String, (AuthorMention, Resolved)]) {
        case (seen, (m, r)) =>
          if seen.contains(r.collapseKey) then seen else seen.updated(r.collapseKey, (m, r))
      }
      val provenance = Provenance(
        sourceType = SourceType.Dblp,
        sourceRecordIds = Vector(work.workId),
        snapshotId = Some(run.snapshotId),
        runId = run.runId,
        policyVersion = Some(run.policyVersion),
        promptVersion = None
      )
      val authorship = all.map { case (m, r) =>
        val (_, owner) = firstOf(r.collapseKey)
        AuthorshipRecord(
          researcherId = owner.researcherId,
          workId = work.workId,
          mentionId = m.mentionId,
          position = m.position,
          year = work.year,
          matchConfidence = owner.confidence,
          provenance = provenance.copy(sourceRecordIds = Vector(work.workId, m.mentionId))
        )
      }
      val members = all.map(_._2.collapseKey).distinct.map(firstOf)
      val team =
        if members.isEmpty then None
        else
          Some(
            PublicationTeam(
              workId = work.workId,
              year = work.year,
              researcherIds = members.map(_._2.researcherId),
              mentionIds = members.map(_._1.mentionId),
              positions = members.map(_._1.position),
              teamSize = members.size,
              provenance = provenance
            )
          )
      Built(authorship, team, all.size - members.size)
    }
