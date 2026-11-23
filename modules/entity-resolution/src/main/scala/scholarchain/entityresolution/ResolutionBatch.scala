package scholarchain.entityresolution

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.wire.Wire

final case class PairKey(kind: CandidateKind, leftId: String, rightId: String):
  def json: ujson.Obj = ujson.Obj("kind" -> kind.wire, "leftId" -> leftId, "rightId" -> rightId)

object PairKey:
  private[entityresolution] def from(candidate: MatchCandidate): PairKey =
    PairKey(candidate.kind, candidate.leftId, candidate.rightId)

  given Ordering[PairKey] = Ordering.by(p => (p.kind.wire, p.leftId, p.rightId))

  def fromJson(json: ujson.Value): PairKey =
    val kind = CandidateKind.values
      .find(_.wire == json("kind").str)
      .getOrElse(throw IllegalArgumentException("unknown candidate kind"))
    val key = PairKey(kind, json("leftId").str, json("rightId").str)
    val valid = if kind == CandidateKind.Work then StableIds.isWorkId else StableIds.isMentionId
    require(key.leftId < key.rightId && valid(key.leftId) && valid(key.rightId), "invalid pair IDs")
    key

enum PredictionPath(val wire: String):
  case ExactId extends PredictionPath("EXACT_ID")
  case DeterministicBibliographic extends PredictionPath("DETERMINISTIC_BIBLIOGRAPHIC")
  case Probabilistic extends PredictionPath("PROBABILISTIC")
  case LlmAdjudicated extends PredictionPath("LLM_ADJUDICATED")

final case class ScoreEvidence(lower: Double, upper: Double, canAccept: Boolean):
  require(
    lower.isFinite && upper.isFinite && 0 <= lower && lower <= upper && upper <= 1,
    "invalid score bounds"
  )

  def json: ujson.Obj = ujson.Obj("lower" -> lower, "upper" -> upper, "canAccept" -> canAccept)

final case class BatchPrediction(
    pair: PairKey,
    decision: MatchDecision,
    path: PredictionPath,
    score: Option[ScoreEvidence],
    adjudicationEligible: Boolean,
    candidates: Vector[MatchCandidate]
):
  private[entityresolution] def json: ujson.Obj =
    ujson.Obj(
      "schemaVersion" -> 1,
      "pair" -> pair.json,
      "path" -> path.wire,
      "score" -> score.fold[ujson.Value](ujson.Null)(_.json),
      "adjudicationEligible" -> adjudicationEligible,
      "decision" -> Wire.toJson(decision),
      "candidates" -> ujson.Arr.from(candidates.map(Wire.toJson(_)))
    )

final case class ResolutionBatchResult(predictions: Vector[BatchPrediction]):
  def reviewQueue: Vector[BatchPrediction] =
    predictions.filter(p =>
      Set(MatchOutcome.Unresolved, MatchOutcome.Conflict)(p.decision.decision)
    )

object ResolutionBatch:
  private final case class Scored(
      pair: PairKey,
      candidate: MatchCandidate,
      sourceEvidence: Vector[SubjectEvidence],
      base: ResolutionResult,
      candidates: Vector[MatchCandidate]
  )

  /** Accepts only shared core v1 candidate, normalized work, and exact work key contracts. The
    * selected work rows must contain both bound endpoints of every scored pair.
    */
  def run(
      policy: ResolutionPolicy,
      run: ResolutionRun,
      works: Vector[WorkRecord],
      candidates: Vector[MatchCandidate],
      workKeys: Vector[ExactIdentifierKey] = Vector.empty,
      adjudicator: Option[Adjudicator] = None,
      adjudicationEnabled: Boolean = false
  ): Either[String, ResolutionBatchResult] =
    for
      _ <- Either.cond(
        !adjudicationEnabled || adjudicator.nonEmpty,
        (),
        "adjudication enabled without a model port"
      )
      sources <- index(works)
      exact <- ExactWorkEvidence.fromKeys(workKeys)
      _ <- Either.cond(
        StableIds.isRunId(run.runId) && run.decidedAt != null,
        (),
        "invalid resolution run"
      )
      _ <- Either.cond(
        candidates.groupBy(_.candidateId).valuesIterator.forall(_.distinct.size == 1),
        (),
        "conflicting rows with the same candidate ID"
      )
      groups = candidates.distinct.groupBy(PairKey.from).toVector.sortBy(_._1)
      scored <- sequence(groups) { (pair, rows) =>
        scoreGroup(policy, run, sources, exact, pair, rows.sortBy(_.candidateId))
      }
      predictions <- sequence(scored) { group =>
        val resolved = adjudicator
          .filter(_ => adjudicationEnabled && group.base.adjudicationEligible)
          .fold[Either[String, ResolutionResult]](Right(group.base))(
            _.resolve(policy, group.candidate, run, group.sourceEvidence, exact)
          )
        resolved.map(toPrediction(group, _))
      }
    yield ResolutionBatchResult(predictions)

  private def toPrediction(group: Scored, result: ResolutionResult): BatchPrediction =
    val basePath = group.base.path match
      case MatchPath.ExactId                    => PredictionPath.ExactId
      case MatchPath.DeterministicBibliographic => PredictionPath.DeterministicBibliographic
      case MatchPath.Probabilistic              => PredictionPath.Probabilistic
    val path = if result.decision.modelId.nonEmpty then PredictionPath.LlmAdjudicated else basePath
    val decision = result.decision.copy(
      provenance = result.decision.provenance.copy(sourceRecordIds =
        Vector(group.pair.leftId, group.pair.rightId) ++ group.candidates.map(_.candidateId)
      )
    )
    BatchPrediction(
      group.pair,
      decision,
      path,
      scoreEvidence(group.pair, group.base),
      group.base.adjudicationEligible,
      group.candidates
    )

  private[entityresolution] def index(
      works: Vector[WorkRecord]
  ): Either[String, Map[(SourceType, String), WorkRecord]] =
    val unique = works.distinct
    val invalid = unique.find { work =>
      Validation.validate(work).isLeft ||
      !StableIds.workId(work.source, work.sourceRecordId).contains(work.workId) ||
      !MatchEvidence.sourceBound(work.provenance, work.source, work.sourceRecordId) ||
      !work.authors.forall(author =>
        author.mentionId == StableIds.mentionId(
          work.source,
          work.sourceRecordId,
          author.position
        ) &&
          MatchEvidence.sourceBound(author.provenance, work.source, work.sourceRecordId) &&
          author.provenance.snapshotId == work.provenance.snapshotId
      )
    }
    val indexed = unique.map(w => (w.source, w.sourceRecordId) -> w).toMap
    if invalid.nonEmpty then Left(s"invalid source work ${invalid.get.workId}")
    else if indexed.size != unique.size ||
      unique.flatMap(_.authors.map(_.mentionId)).distinct.size != unique.map(_.authors.size).sum
    then Left("ambiguous normalized source records")
    else Right(indexed)

  private def scoreGroup(
      policy: ResolutionPolicy,
      run: ResolutionRun,
      works: Map[(SourceType, String), WorkRecord],
      exact: ExactWorkEvidence,
      pair: PairKey,
      rows: Vector[MatchCandidate]
  ): Either[String, Scored] =
    val bindings = rows
      .map(c => ((c.leftSource, c.leftSourceRecordId), (c.rightSource, c.rightSourceRecordId)))
      .distinct
    if bindings.size != 1 then Left(s"pair $pair has inconsistent source bindings")
    else
      val (left, right) = bindings.head
      for
        a <- works.get(left).toRight(s"pair $pair is missing the left normalized work")
        b <- works.get(right).toRight(s"pair $pair is missing the right normalized work")
        evidence = Vector(a, b).distinct.map(SubjectEvidence(_))
        evaluated <- sequence(rows)(c => policy.evaluate(c, run, evidence, exact).map(c -> _))
        _ <- Either.cond(
          evaluated
            .filterNot(_._1.blockSource == BlockSource.ExactIdentifier)
            .map((_, result) =>
              (
                result.path,
                result.decision.decision,
                result.adjudicationEligible,
                result.decision.features.filterNot(_._1.startsWith("input."))
              )
            )
            .distinct
            .size <= 1,
          (),
          s"pair $pair has contradictory blocking evidence"
        )
      yield
        val (candidate, base) = evaluated.minBy { (c, result) =>
          val rank = (result.path, result.decision.decision) match
            case (_, MatchOutcome.Conflict)                 => 0
            case (MatchPath.ExactId, MatchOutcome.Accepted) => 1
            case (MatchPath.ExactId, _)                     => 2
            case _                                          => 3
          (rank, c.candidateId)
        }
        Scored(pair, candidate, evidence, base, rows)

  private def scoreEvidence(pair: PairKey, result: ResolutionResult): Option[ScoreEvidence] =
    val features = result.decision.features
    def positive(key: String): Boolean = features.get(key).exists(_ > 0)
    for
      lower <- features.get("matchScore")
      upper <- features.get("matchScoreUpperBound")
    yield
      // Document the exact support predicate used by the checked-in scoring policy. The
      // evaluator consumes these observations without using the matching policy.
      val canAccept = pair.kind == CandidateKind.Work && positive("titleSimilarity") &&
        (positive("authorOrder") || positive("authorOverlap") || positive("citationOverlap"))
      ScoreEvidence(lower, upper, canAccept)

  private[entityresolution] def sequence[A, B](
      values: IterableOnce[A]
  )(convert: A => Either[String, B]): Either[String, Vector[B]] =
    val result = Vector.newBuilder[B]
    val iterator = values.iterator
    while iterator.hasNext do
      convert(iterator.next()) match
        case Left(error)  => return Left(error)
        case Right(value) => result += value
    Right(result.result())
