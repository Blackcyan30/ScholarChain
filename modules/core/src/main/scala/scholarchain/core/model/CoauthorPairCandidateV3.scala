package scholarchain.core.model

import scholarchain.core.validation.{Checks, Rule, Validator}
import scholarchain.core.wire.{RecordCodec, StrictJson}
import StrictJson.ReadWriter

/** A v3 pair retains the deduplicated publication team size for fractional weights. */
final case class CoauthorPairCandidateV3(
    researcherA: String,
    researcherB: String,
    workId: String,
    year: Option[Int],
    mentionIdA: String,
    positionA: Int,
    mentionIdB: String,
    positionB: Int,
    teamSize: Int,
    provenance: Provenance
) derives ReadWriter

object CoauthorPairCandidateV3:
  given RecordCodec[CoauthorPairCandidateV3] = RecordCodec("CoauthorPairCandidate", 3, Set(3))
  given Validator[CoauthorPairCandidateV3] = p =>
    val c = Checks()
    val v2 = CoauthorPairCandidate(
      p.researcherA,
      p.researcherB,
      p.workId,
      p.year,
      p.mentionIdA,
      p.positionA,
      p.mentionIdB,
      p.positionB,
      p.provenance
    )
    c.check(p.teamSize >= 2, "teamSize", Rule.Range, "must be >= 2")
    summon[Validator[CoauthorPairCandidate]].validate(v2) ++ c.result
