package scholarchain.rag.runtime

import scholarchain.core.model.{CollaborationMetric, ResearcherMetrics}
import scholarchain.core.validation.Validator

final case class MetricSelection(
    scope: GraphScope,
    filters: QueryFilters = QueryFilters(),
    researcherIds: Vector[String] = Vector.empty,
    rankingMetric: Option[CollaborationMetric] = None,
    limit: Int = 100
)

enum MetricRows:
  /** A complete matching cohort, intended for small selections and named lookups. */
  case Complete(records: Vector[ResearcherMetrics])

  /** The first selection.limit scored matches ordered by the persisted metric descending and
    * canonical researcher ID ascending. The count of excluded unscored matches may be unknown.
    */
  case TopRanked(records: Vector[ResearcherMetrics], unscoredCount: Option[Long])

trait MetricReader:
  /** Apply every filter to the selected graph view before reading or ranking. Return Unsupported
    * for a scope or filter set the backing store cannot serve. Complete is allowed only up to
    * MetricReader.MaxCompleteRows. A large ranking can be served directly from an exact top-K index
    * or an ordered, bounded query without materializing the entire cohort in the service.
    */
  def read(selection: MetricSelection): Either[QueryIssue, MetricRows]

  private[runtime] def sourceUri(scope: GraphScope, researcherId: String): Option[String] = None

object MetricReader:
  val MaxCompleteRows = 1000

final case class MetricsResult(
    selection: MetricSelection,
    records: Vector[ResearcherMetrics],
    missingResearcherIds: Vector[String],
    missingRankingValues: Vector[String],
    unscoredCount: Option[Long],
    sourceUris: Map[String, String] = Map.empty
):
  def scope: GraphScope = selection.scope

final class CollaborationMetrics(reader: MetricReader):
  def retrieve(selection: MetricSelection): Either[QueryIssue, MetricsResult] =
    if !selection.scope.valid || !QueryBounds.filters(selection.filters) ||
      !QueryBounds.researcherIds(selection.researcherIds, QueryBounds.MaxGraphLimit) ||
      selection.limit < 1 ||
      selection.limit > QueryBounds.MaxGraphLimit
    then Left(QueryIssue.InvalidRequest("invalid metric selection"))
    else if selection.rankingMetric.exists(metric => !CollaborationMetrics.supportedRanking(metric))
    then Left(QueryIssue.Unsupported("ranking metric is unavailable on researcher metrics"))
    else if selection.rankingMetric.isEmpty && selection.researcherIds.isEmpty then
      Left(QueryIssue.InvalidRequest("a metric lookup needs researcher IDs or a ranking metric"))
    else
      reader.read(selection).flatMap(rowSet => result(selection, rowSet)).map { selected =>
        val pointers = selected.records.flatMap { row =>
          reader.sourceUri(selection.scope, row.researcherId).map(row.researcherId -> _)
        }.toMap
        selected.copy(sourceUris = pointers)
      }

  private def result(
      selection: MetricSelection,
      rowSet: MetricRows
  ): Either[QueryIssue, MetricsResult] =
    val (records, rowCap) = rowSet match
      case MetricRows.Complete(rows)     => (rows, MetricReader.MaxCompleteRows)
      case MetricRows.TopRanked(rows, _) => (rows, selection.limit)
    val ids = records.map(_.researcherId)
    val validSelection =
      selection.researcherIds.isEmpty || ids.forall(selection.researcherIds.contains)
    val invalid = Left(QueryIssue.InvalidData("metrics do not match the selected scope or cohort"))
    if records.size > rowCap || !validSelection || ids.distinct.size != ids.size ||
      !records.forall(CollaborationMetrics.inScope(selection.scope, _))
    then invalid
    else
      val scores = records.map(row =>
        row -> selection.rankingMetric.flatMap(CollaborationMetrics.score(row, _))
      )
      val ranked = scores
        .collect { case (row, Some(score)) => (row, score) }
        .sortBy { case (row, score) => (-score, row.researcherId) }
        .map(_._1)
      rowSet match
        case MetricRows.Complete(_) =>
          val missingScores =
            if selection.rankingMetric.nonEmpty then
              scores.collect { case (row, None) => row.researcherId }.sorted
            else Vector.empty
          val ordered =
            if selection.rankingMetric.nonEmpty then ranked else records.sortBy(_.researcherId)
          Right(
            MetricsResult(
              selection,
              ordered.take(selection.limit),
              selection.researcherIds.filterNot(ids.contains),
              missingScores,
              Option.when(selection.rankingMetric.nonEmpty)(missingScores.size.toLong)
            )
          )
        case MetricRows.TopRanked(_, unscoredCount) =>
          if selection.rankingMetric.isEmpty || selection.researcherIds.nonEmpty ||
            unscoredCount.exists(_ < 0L) || ranked != records
          then invalid
          else Right(MetricsResult(selection, records, Vector.empty, Vector.empty, unscoredCount))

object CollaborationMetrics:
  def supportedRanking(metric: CollaborationMetric): Boolean =
    metric != CollaborationMetric.JointPublicationCount

  /** The persisted metric only. Integral metrics remain exact past the double precision boundary.
    */
  def score(row: ResearcherMetrics, metric: CollaborationMetric): Option[BigDecimal] =
    import CollaborationMetric.*
    metric match
      case PublicationCount           => Some(BigDecimal(row.publicationCount))
      case DistinctCoauthorCount      => Some(BigDecimal(row.distinctCoauthorCount))
      case TotalCoauthorOccurrences   => Some(BigDecimal(row.totalCoauthorOccurrences))
      case AverageCoauthorsPerPaper   => Some(BigDecimal(row.averageCoauthorsPerPaper))
      case MaximumCoauthorsOnOnePaper => Some(BigDecimal(row.maximumCoauthorsOnOnePaper))
      case WeightedDegree             => Some(BigDecimal(row.weightedDegree))
      case ComponentSize              => Some(BigDecimal(row.componentSize))
      case BridgeScore                => row.bridgeScore.map(BigDecimal.apply)
      case Coreness                   => row.coreness.map(BigDecimal.apply)
      case JointPublicationCount      => None

  private[runtime] def inScope(scope: GraphScope, row: ResearcherMetrics): Boolean =
    scope.matches(row.provenance, row.windowStartYear, row.windowEndYear) &&
      Validator.researcherMetrics.validate(row).isEmpty
