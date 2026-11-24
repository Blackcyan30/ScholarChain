package scholarchain.entityresolution.evaluation

import java.nio.file.Path
import scholarchain.core.model.{CandidateKind, MatchDecision, MatchOutcome}
import scholarchain.core.wire.Wire
import scholarchain.entityresolution.{
  LocalRecords,
  PairKey,
  PredictionPath,
  ScoreEvidence,
  ScoreSupport
}

final case class GoldLabel(pair: PairKey, sameEntity: Boolean)

final case class EvaluationPrediction(
    pair: PairKey,
    outcome: MatchOutcome,
    path: PredictionPath,
    score: Option[ScoreEvidence]
)

object EvaluationPrediction:
  def read(line: String): EvaluationPrediction =
    val json = ujson.read(line)
    require(json("schemaVersion").num == 1, "unsupported prediction schema")
    val pair = PairKey.fromJson(json("pair"))
    val path = PredictionPath.values
      .find(_.wire == json("path").str)
      .getOrElse(throw IllegalArgumentException("unknown prediction path"))
    val decision = Wire
      .fromJsonValidated[MatchDecision](json("decision"))
      .fold(e => throw IllegalArgumentException(e.message), identity)
    require(
      decision.sourceId == pair.leftId && decision.targetId == pair.rightId,
      "decision and prediction pair differ"
    )
    require(
      (path == PredictionPath.LlmAdjudicated) == decision.modelId.nonEmpty,
      "decision and model path differ"
    )
    val score = json("score") match
      case ujson.Null => None
      case row => Some(ScoreEvidence(row("lower").num, row("upper").num, row("canAccept").bool))
    score.foreach(s =>
      require(
        decision.features.get("matchScore").contains(s.lower) &&
          decision.features.get("matchScoreUpperBound").contains(s.upper),
        "decision and prediction scores differ"
      )
    )
    if pair.kind == CandidateKind.Researcher then
      score.foreach(s =>
        require(
          s.canAccept == decision.features.get(ScoreSupport.ResearcherContext).contains(1.0),
          "researcher score lacks matching recorded context support"
        )
      )
    EvaluationPrediction(pair, decision.decision, path, score)

final case class Thresholds(reject: Double, accept: Double):
  require(
    reject.isFinite && accept.isFinite && 0 <= reject && reject <= accept && accept <= 1,
    "expected 0 <= reject <= accept <= 1"
  )

final case class EvaluationMetrics(
    confusion: Map[Boolean, Map[String, Int]],
    falsePositivePairs: Vector[PairKey],
    falseNegativePairs: Vector[PairKey]
):
  import MatchOutcome.*
  private def count(label: Boolean, outcome: String): Int =
    confusion.get(label).flatMap(_.get(outcome)).getOrElse(0)
  private def total(outcome: String): Int = count(true, outcome) + count(false, outcome)
  val labeled: Int = confusion.valuesIterator.flatMap(_.valuesIterator).sum
  val missing: Int = total(GoldEvaluation.Missing)
  val unresolved: Int = total(Unresolved.wire)
  val falsePositives: Int = count(false, Accepted.wire)
  val truePositives: Int = count(true, Accepted.wire)
  val trueNegatives: Int = count(false, Rejected.wire)
  val falseNegatives: Int = confusion.get(true).fold(0)(_.valuesIterator.sum) - truePositives
  def precision: Option[Double] = ratio(truePositives, truePositives + falsePositives)
  def recall: Option[Double] = ratio(truePositives, truePositives + falseNegatives)
  def f1: Option[Double] =
    ratio(2 * truePositives, 2 * truePositives + falsePositives + falseNegatives)
  def coverage: Option[Double] = ratio(total(Accepted.wire) + total(Rejected.wire), labeled)
  def unresolvedRate: Option[Double] = ratio(unresolved, labeled - missing)

  private def ratio(n: Int, d: Int): Option[Double] = Option.when(d > 0)(n.toDouble / d)

  def json: ujson.Obj =
    def asJson(value: Option[Double]): ujson.Value =
      value.fold[ujson.Value](ujson.Null)(ujson.Num(_))
    def row(label: Boolean): ujson.Obj =
      ujson.Obj.from(
        (MatchOutcome.values.map(_.wire).toVector :+ GoldEvaluation.Missing)
          .map(outcome => outcome -> ujson.Num(count(label, outcome)))
      )
    ujson.Obj(
      "labeled" -> labeled,
      "confusionMatrix" -> ujson.Obj("sameEntity" -> row(true), "distinctEntities" -> row(false)),
      "precision" -> asJson(precision),
      "recall" -> asJson(recall),
      "f1" -> asJson(f1),
      "coverage" -> asJson(coverage),
      "unresolvedRate" -> asJson(unresolvedRate),
      "falsePositiveExamples" -> ujson.Arr.from(falsePositivePairs.map(_.json)),
      "falseNegativeExamples" -> ujson.Arr.from(falseNegativePairs.map(_.json))
    )

final case class ThresholdResult(
    thresholds: Thresholds,
    byKind: Map[CandidateKind, EvaluationMetrics]
):
  def json: ujson.Obj = ujson.Obj(
    "reject" -> thresholds.reject,
    "accept" -> thresholds.accept,
    "byKind" -> GoldEvaluation.kindJson(byKind)
  )

final case class EvaluationReport(
    overall: EvaluationMetrics,
    byKind: Map[CandidateKind, EvaluationMetrics],
    byPath: Map[PredictionPath, EvaluationMetrics],
    byKindAndPath: Map[CandidateKind, Map[PredictionPath, EvaluationMetrics]],
    sensitivity: Vector[ThresholdResult]
):
  def json: ujson.Obj =
    def paths(metrics: Map[PredictionPath, EvaluationMetrics]): ujson.Obj =
      ujson.Obj.from(PredictionPath.values.toVector.map(path => path.wire -> metrics(path).json))
    ujson.Obj(
      "overall" -> overall.json,
      "byKind" -> GoldEvaluation.kindJson(byKind),
      "byPath" -> paths(byPath),
      "byKindAndPath" -> ujson.Obj.from(
        CandidateKind.values.toVector.map(kind => kind.wire -> paths(byKindAndPath(kind)))
      ),
      "thresholdSensitivity" -> ujson.Arr.from(sensitivity.map(_.json))
    )

/** Offline evaluator for fixed predictions and manually authored labels. */
object GoldEvaluation:
  private[evaluation] val Missing = "NO_PREDICTION"
  private val ErrorExamples = 10
  private type Joined = Vector[(GoldLabel, Option[EvaluationPrediction])]

  def evaluate(
      labels: Vector[GoldLabel],
      predictions: Vector[EvaluationPrediction],
      sweep: Vector[Thresholds]
  ): Either[String, EvaluationReport] =
    val byPair = predictions.map(p => p.pair -> p).toMap
    if labels.map(_.pair).distinct.size != labels.size then Left("duplicate gold label pair")
    else if byPair.size != predictions.size then Left("duplicate prediction pair")
    else if predictions.exists(p =>
        val scored =
          p.path == PredictionPath.Probabilistic || p.path == PredictionPath.LlmAdjudicated
        scored != p.score.isDefined
      )
    then Left("prediction conflicts with the recorded score policy")
    else
      val joined = labels.sortBy(_.pair).map(label => label -> byPair.get(label.pair))
      val byKind = CandidateKind.values.toVector
        .map(kind => kind -> joined.filter(_._1.pair.kind == kind))
        .toMap
      val thresholdResults = sweep.distinct.map(t =>
        ThresholdResult(
          t,
          byKind.view
            .mapValues(rows =>
              metrics(rows.map { (label, prediction) =>
                label -> prediction.map(p => applyThresholds(p, t))
              })
            )
            .toMap
        )
      )
      Right(
        EvaluationReport(
          metrics(joined),
          byKind.view.mapValues(metrics).toMap,
          byPath(joined),
          byKind.view.mapValues(byPath).toMap,
          thresholdResults
        )
      )

  private def byPath(rows: Joined): Map[PredictionPath, EvaluationMetrics] =
    PredictionPath.values.toVector
      .map(path => path -> metrics(rows.filter(_._2.exists(_.path == path))))
      .toMap

  private def metrics(rows: Joined): EvaluationMetrics =
    val outcomes =
      rows.map((label, prediction) => label -> prediction.fold(Missing)(_.outcome.wire))
    val confusion = outcomes
      .groupMap(_._1.sameEntity)(_._2)
      .view
      .mapValues(_.groupMapReduce(identity)(_ => 1)(_ + _))
      .toMap
    val accepted = MatchOutcome.Accepted.wire
    val falsePositives = outcomes
      .collect {
        case (label, outcome) if !label.sameEntity && outcome == accepted => label.pair
      }
      .take(ErrorExamples)
    val falseNegatives = outcomes
      .collect {
        case (label, outcome) if label.sameEntity && outcome != accepted => label.pair
      }
      .take(ErrorExamples)
    EvaluationMetrics(confusion, falsePositives, falseNegatives)

  private def applyThresholds(
      prediction: EvaluationPrediction,
      thresholds: Thresholds
  ): EvaluationPrediction =
    prediction.score.fold(prediction) { score =>
      val outcome =
        if score.upper < thresholds.reject then MatchOutcome.Rejected
        else if score.canAccept && score.lower >= thresholds.accept then MatchOutcome.Accepted
        else MatchOutcome.Unresolved
      prediction.copy(outcome = outcome)
    }

  private[evaluation] def kindJson(metrics: Map[CandidateKind, EvaluationMetrics]): ujson.Obj =
    ujson.Obj.from(CandidateKind.values.toVector.map(kind => kind.wire -> metrics(kind).json))

object GoldEvaluationMain:
  def main(args: Array[String]): Unit =
    require(
      args.length >= 2,
      "usage: GoldEvaluationMain <gold-jsonl> <predictions-jsonl> [reject:accept ...]"
    )
    val labels = LocalRecords.lines(Path.of(args(0))).map { line =>
      val obj = ujson.read(line)
      require(obj("schemaVersion").num == 1, "unsupported gold schema")
      val pair = PairKey.fromJson(obj("pair"))
      val label = obj("label") match
        case ujson.Null => None
        case typed      => Some(GoldLabel(pair, typed.bool))
      pair -> label
    }
    require(labels.map(_._1).distinct.size == labels.size, "duplicate pair in gold input")
    val predictions = LocalRecords.lines(Path.of(args(1))).map(EvaluationPrediction.read)
    val thresholds = args
      .drop(2)
      .toVector
      .map(_.split(":", -1) match
        case Array(reject, accept) => Thresholds(reject.toDouble, accept.toDouble)
        case _ => throw IllegalArgumentException("expected reject:accept sensitivity argument"))
    val result = GoldEvaluation
      .evaluate(labels.flatMap(_._2), predictions, thresholds)
      .fold(msg => throw IllegalArgumentException(msg), identity)
    println(
      ujson.write(
        ujson.Obj(
          "schemaVersion" -> 1,
          "pendingHumanLabels" -> labels.count(_._2.isEmpty),
          "metrics" -> result.json
        ),
        indent = 2
      )
    )
