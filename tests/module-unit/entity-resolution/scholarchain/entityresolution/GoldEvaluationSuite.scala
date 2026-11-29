package scholarchain.entityresolution

import munit.FunSuite
import scholarchain.core.model.{CandidateKind, MatchOutcome}
import scholarchain.entityresolution.evaluation.*

class GoldEvaluationSuite extends FunSuite:
  import MatchOutcome.*
  private def pair(n: Int, kind: CandidateKind = CandidateKind.Work) =
    PairKey(kind, s"a$n", s"b$n")

  test("evaluation reports confusion, uncovered positives, paths and precision independently") {
    val labels = Vector(
      GoldLabel(pair(1), true),
      GoldLabel(pair(2), false),
      GoldLabel(pair(3), true),
      GoldLabel(pair(4), false),
      GoldLabel(pair(5), true),
      GoldLabel(pair(6, CandidateKind.Researcher), false)
    )
    val predictions = Vector(
      EvaluationPrediction(pair(1), Accepted, PredictionPath.ExactId, None),
      EvaluationPrediction(
        pair(2),
        Accepted,
        PredictionPath.Probabilistic,
        Some(ScoreEvidence(0.85, 0.92, true))
      ),
      EvaluationPrediction(
        pair(3),
        Unresolved,
        PredictionPath.LlmAdjudicated,
        Some(ScoreEvidence(0.60, 0.74, true))
      ),
      EvaluationPrediction(pair(4), Conflict, PredictionPath.ExactId, None),
      EvaluationPrediction(
        pair(6, CandidateKind.Researcher),
        Rejected,
        PredictionPath.Probabilistic,
        Some(ScoreEvidence(0.15, 0.30, false))
      )
    )
    val report = GoldEvaluation
      .evaluate(labels, predictions, Vector(Thresholds(0.45, 0.80)))
      .fold(fail(_), identity)
    val work = report.byKind(CandidateKind.Work)
    assertEquals(work.precision, Some(0.5))
    assertEquals(work.recall, Some(1.0 / 3.0))
    assertEquals(work.f1, Some(0.4))
    assertEquals(work.coverage, Some(0.4))
    assertEquals(work.missing, 1)
    assertEquals(work.falsePositivePairs, Vector(pair(2)))
    assertEquals(work.falseNegativePairs, Vector(pair(3), pair(5)))
    assertEquals(report.byPath(PredictionPath.LlmAdjudicated).falseNegatives, 1)
    assertEquals(report.byKind(CandidateKind.Researcher).trueNegatives, 1)
    assertEquals(report.sensitivity.head.byKind(CandidateKind.Work).unresolved, 1)
    assert(GoldEvaluation.evaluate(labels :+ labels.head, predictions, Vector.empty).isLeft)
  }

  test("a sensitivity sweep respects bounds and recorded researcher support") {
    val labels =
      Vector(
        GoldLabel(pair(1, CandidateKind.Researcher), true),
        GoldLabel(pair(2), false),
        GoldLabel(pair(3, CandidateKind.Researcher), true)
      )
    val predictions = Vector(
      EvaluationPrediction(
        pair(1, CandidateKind.Researcher),
        Unresolved,
        PredictionPath.Probabilistic,
        Some(ScoreEvidence(0.85, 0.98, false))
      ),
      EvaluationPrediction(
        pair(2),
        Unresolved,
        PredictionPath.Probabilistic,
        Some(ScoreEvidence(0.15, 0.75, false))
      ),
      EvaluationPrediction(
        pair(3, CandidateKind.Researcher),
        Unresolved,
        PredictionPath.Probabilistic,
        Some(ScoreEvidence(0.85, 0.98, true))
      )
    )
    val view = GoldEvaluation
      .evaluate(labels, predictions, Vector(Thresholds(0.40, 0.80)))
      .toOption
      .get
      .sensitivity
      .head
      .byKind
    assertEquals(view(CandidateKind.Researcher).unresolved, 1)
    assertEquals(view(CandidateKind.Researcher).truePositives, 1)
    assertEquals(view(CandidateKind.Work).unresolved, 1)
  }
