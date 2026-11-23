package scholarchain.entityresolution

import java.time.Instant
import scala.collection.immutable.VectorMap
import scholarchain.core.config.EntityResolutionConfig
import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.Validation

enum MatchPath:
  case ExactId, DeterministicBibliographic, Probabilistic

final case class ResolutionRun(runId: String, decidedAt: Instant)

final case class ResolutionResult(
    decision: MatchDecision,
    path: MatchPath,
    adjudicationEligible: Boolean
)

/** Pairwise policy over bounded candidates. The same candidate, evidence, policy and run context
  * produce the same decision. The caller supplies immutable source selections and run time.
  */
final class ResolutionPolicy(val config: EntityResolutionConfig):
  import MatchOutcome.*
  import MatchPath.*

  private val bands =
    Vector(config.rejectThreshold, config.llmBandMin, config.llmBandMax, config.acceptThreshold)
  require(config.policyVersion.trim.nonEmpty, "entity resolution policy version is required")
  require(
    bands.forall(inUnitInterval) && bands == bands.sorted,
    "invalid entity resolution thresholds"
  )

  private val WorkWeights = Vector(
    "titleSimilarity" -> 0.47,
    "authorOrder" -> 0.18,
    "authorOverlap" -> 0.06,
    "yearProximity" -> 0.15,
    "venueCompatibility" -> 0.04,
    "citationOverlap" -> 0.08,
    "sourceReliability" -> 0.02
  )
  private val ResearcherWeights = Vector(
    "nameSimilarity" -> 0.45,
    "initialsCompatible" -> 0.08,
    "coauthorOverlap" -> 0.20,
    "affiliationCompatibility" -> 0.12,
    "citationOverlap" -> 0.12,
    "sourceReliability" -> 0.03
  )

  private def inUnitInterval(x: Double): Boolean = x.isFinite && x >= 0.0 && x <= 1.0

  def scoreOutcome(score: Double): MatchOutcome =
    require(inUnitInterval(score), "match score must be between 0 and 1")
    if score >= config.acceptThreshold then Accepted
    else if score < config.rejectThreshold then Rejected
    else Unresolved

  def inAdjudicationBand(score: Double): Boolean =
    scoreOutcome(score) == Unresolved && score >= config.llmBandMin && score < config.llmBandMax

  def evaluate(
      candidate: MatchCandidate,
      run: ResolutionRun,
      evidence: Vector[SubjectEvidence] = Vector.empty,
      exactWork: ExactWorkEvidence = ExactWorkEvidence.empty
  ): Either[String, ResolutionResult] =
    for
      _ <- Validation.validate(candidate).left.map(_.mkString("; "))
      _ <- Either.cond(
        MatchEvidence.candidateBound(candidate) && MatchFeatures.validInput(candidate),
        (),
        s"invalid candidate source binding or upstream features for ${candidate.candidateId}"
      )
      _ <- Either.cond(StableIds.isRunId(run.runId), (), "invalid resolution run ID")
      left <- MatchEvidence.bind(
        candidate.kind,
        candidate.leftSource,
        candidate.leftSourceRecordId,
        candidate.leftId,
        evidence,
        exactWork
      )
      right <- MatchEvidence.bind(
        candidate.kind,
        candidate.rightSource,
        candidate.rightSourceRecordId,
        candidate.rightId,
        evidence,
        exactWork
      )
    yield decide(candidate, run, left, right)

  private def decide(
      candidate: MatchCandidate,
      run: ResolutionRun,
      left: MatchEvidence.Side,
      right: MatchEvidence.Side
  ): ResolutionResult =
    val observed = MatchFeatures.observe(candidate, left, right)
    val identifiers = MatchEvidence.compare(left, right)
    val claimConfirmed = MatchEvidence.claim(candidate).exists { (family, value) =>
      left.externalIds.get(family).exists(_.contains(value)) &&
      right.externalIds.get(family).exists(_.contains(value))
    }
    val exactFeatures = identifiers.shared.map(k => s"identifierMatch.$k" -> 1.0) ++
      identifiers.conflicts.map(k => s"identifierConflict.$k" -> 1.0) ++
      Option.when(identifiers.comparable)(
        "externalIdMatch" -> (if identifiers.shared.nonEmpty then 1.0 else 0.0)
      )
    val features = observed.values ++ exactFeatures

    def result(
        path: MatchPath,
        outcome: MatchOutcome,
        confidence: Double,
        rules: Vector[String],
        reasons: Vector[String],
        eligible: Boolean = false,
        scores: Vector[(String, Double)] = Vector.empty
    ): ResolutionResult =
      val decision = MatchDecision(
        candidate.leftId,
        candidate.rightId,
        VectorMap.from((features ++ scores).toVector.sortBy(_._1)),
        rules,
        outcome,
        confidence,
        reasons,
        None,
        run.decidedAt,
        Provenance(
          SourceType.ScholarChain,
          Vector(candidate.leftId, candidate.rightId, candidate.candidateId),
          None,
          run.runId,
          Some(config.policyVersion),
          None
        )
      )
      ResolutionResult(decision, path, eligible)

    if identifiers.conflicts.nonEmpty then
      result(
        ExactId,
        Conflict,
        1.0,
        Vector("authoritative_identifier_conflict"),
        identifiers.conflicts.map("CONFLICT_" + _)
      )
    else if candidate.blockSource == BlockSource.ExactIdentifier && !claimConfirmed then
      result(
        ExactId,
        Unresolved,
        0.0,
        Vector("unverified_exact_claim"),
        Vector("EXACT_EVIDENCE_UNAVAILABLE")
      )
    else if identifiers.shared.nonEmpty then
      result(
        ExactId,
        Accepted,
        1.0,
        Vector("exact_identifier_agreement"),
        identifiers.shared.map("MATCH_" + _)
      )
    else if observed.exactBibliography then
      result(
        DeterministicBibliographic,
        Accepted,
        1.0,
        Vector("exact_normalized_bibliography"),
        Vector("EXACT_TITLE_YEAR_AUTHOR_SEQUENCE")
      )
    else
      val weights = if candidate.kind == CandidateKind.Work then WorkWeights else ResearcherWeights
      val evidenceScore = weights.map { (feature, weight) =>
        features.getOrElse(feature, 0.0) * weight
      }.sum
      val missingWeight = weights.collect {
        case (feature, weight) if !features.contains(feature) => weight
      }.sum
      val score = math.min(evidenceScore, 1.0)
      val upper = math.min(evidenceScore + missingWeight, 1.0)
      val scores = Vector("matchScore" -> score, "matchScoreUpperBound" -> upper)
      val scoreRule = Vector("weighted_feature_score")
      if scoreOutcome(upper) == Rejected then
        result(
          Probabilistic,
          Rejected,
          score,
          scoreRule,
          Vector("BELOW_REJECT_THRESHOLD"),
          scores = scores
        )
      else if candidate.kind == CandidateKind.Researcher then
        // P05-B3: copies of a publication can share author context without sharing a work ID.
        val knownCopy = MatchEvidence.samePublication(left, right)
        result(
          Probabilistic,
          Unresolved,
          score,
          (scoreRule :+ "researcher_acceptance_parked") ++
            Option.when(knownCopy)("same_publication_context"),
          Vector("RESEARCHER_ACCEPTANCE_PARKED") ++
            Option.when(knownCopy)("SAME_PUBLICATION_CONTEXT"),
          scores = scores
        )
      else
        def positive(feature: String): Boolean = features.get(feature).exists(_ > 0)
        val hasCorroboration = positive("titleSimilarity") && (positive("authorOrder") ||
          positive("authorOverlap") || positive("citationOverlap"))
        if scoreOutcome(score) == Accepted && hasCorroboration then
          result(
            Probabilistic,
            Accepted,
            score,
            scoreRule,
            Vector("AT_OR_ABOVE_ACCEPT_THRESHOLD"),
            scores = scores
          )
        else
          val reason = if !hasCorroboration || scoreOutcome(score) != Unresolved then
            "INSUFFICIENT_EVIDENCE"
          else "BETWEEN_THRESHOLDS"
          result(
            Probabilistic,
            Unresolved,
            score,
            scoreRule,
            Vector(reason),
            hasCorroboration && inAdjudicationBand(score),
            scores
          )
