package scholarchain.rag.runtime

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{CollaborationMetric, Provenance, QueryOperation, QueryPlan}
import scholarchain.rag.semantic.YearWindow

enum QueryIssue:
  case InvalidRequest(message: String)
  case Unsupported(message: String)
  case InvalidData(message: String)
  case Unavailable(message: String)

final case class QueryFilters(
    topics: Vector[String] = Vector.empty,
    institutions: Vector[String] = Vector.empty,
    venues: Vector[String] = Vector.empty
)

final case class QueryConstraints(
    yearFrom: Option[Int] = None,
    yearTo: Option[Int] = None,
    topics: Vector[String] = Vector.empty,
    institutions: Vector[String] = Vector.empty,
    venues: Vector[String] = Vector.empty,
    comparisonWindow: Option[YearWindow] = None
):
  def filters: QueryFilters = QueryFilters(topics, institutions, venues)

final case class QueryAnalysis(
    rankingMetric: Option[CollaborationMetric] = None,
    includeTeamSize: Boolean = false,
    includeBridgeMetrics: Boolean = false,
    includeCommunities: Boolean = false,
    includePaths: Boolean = false
)

final case class QueryRetrieval(graphLimit: Int = 100, vectorLimit: Int = 30, maxPathDepth: Int = 6)

final case class QueryOutput(
    includeEvidence: Boolean = true,
    includeScores: Boolean = true,
    includeUncertainty: Boolean = true
)

final case class QueryRequest(
    queryId: String,
    question: String,
    constraints: QueryConstraints = QueryConstraints(),
    analysis: QueryAnalysis = QueryAnalysis(),
    retrieval: QueryRetrieval = QueryRetrieval(),
    output: QueryOutput = QueryOutput(),
    researcherSeeds: Vector[String] = Vector.empty
)

/** The core plan is auditable. Named seeds are inputs to identity resolution and are kept out of
  * the canonical seed ID field until resolved. Primary cohort operations rank only the researchers
  * selected by ResearcherRanking. Requested rank count records an explicit count in the question.
  */
final case class PlannedQuery(
    plan: QueryPlan,
    researcherSeeds: Vector[String],
    constraints: QueryConstraints,
    retrieval: QueryRetrieval,
    output: QueryOutput,
    primaryCohortOperations: Set[QueryOperation] = Set.empty,
    requestedRankCount: Option[Int] = None
)

final case class GraphScope(runId: String, metricVersion: String, window: YearWindow):
  private[runtime] def valid: Boolean =
    StableIds.isRunId(runId) && QueryBounds.label(metricVersion) &&
      QueryBounds.validYear(window.start) && QueryBounds.validYear(window.end)

  private[runtime] def matches(provenance: Provenance, start: Int, end: Int): Boolean =
    provenance.runId == runId && provenance.policyVersion.contains(metricVersion) &&
      window.start == start && window.end == end

private[runtime] object QueryBounds:
  val MaxQuestionLength = 2048
  val MaxLabels = 8
  val MaxSeeds = 8
  val MaxGraphLimit = 1000
  val MaxVectorLimit = 100
  val MaxPathDepth = 8

  def validYear(year: Int): Boolean = year >= 1000 && year <= 9999

  def text(value: String, maxLength: Int): Boolean =
    value.nonEmpty && value.length <= maxLength && !value.isBlank &&
      value
        .codePoints()
        .noneMatch(cp => Character.isISOControl(cp) || (cp >= 0xd800 && cp <= 0xdfff))

  def label(value: String): Boolean = text(value, 160) && value == value.strip

  def filters(value: QueryFilters): Boolean =
    Vector(value.topics, value.institutions, value.venues).forall(values =>
      values.size <= MaxLabels && values.forall(label)
    )

  def researcherIds(values: Vector[String], maxIds: Int = MaxSeeds): Boolean =
    values.size <= maxIds && values.distinct == values && values.forall(StableIds.isResearcherId)
