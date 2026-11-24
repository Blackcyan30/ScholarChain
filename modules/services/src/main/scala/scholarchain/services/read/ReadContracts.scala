package scholarchain.services.read

import java.time.Instant
import scholarchain.core.model.{EdgeClass, EvidenceBundle, GraphEdge, GraphNode, QueryPlan}
import scholarchain.services.http.{ApiError, RequestContext}
import scholarchain.services.query.{QueryExecutionInput, QueryExecutionResult, QueryRetrievalMode}

enum GraphDirection(val wire: String):
  case In extends GraphDirection("in")
  case Out extends GraphDirection("out")
  case Both extends GraphDirection("both")

final case class GraphNeighborhood(
    nodeId: String,
    direction: GraphDirection,
    depth: Int,
    limit: Int,
    edgeTypes: Vector[EdgeClass],
    cursor: Option[String]
)

final case class GraphReadContext(request: RequestContext, deadline: Instant)
final case class GraphNeighbor(node: GraphNode, path: Vector[GraphEdge])
final case class GraphPage(neighbors: Vector[GraphNeighbor], nextCursor: Option[String] = None)

/** Read-only access. Implementations must apply caller scope, filters, stable pagination, input and
  * output bounds, and the deadline at the dependency.
  */
trait GraphReader:
  def node(id: String, context: GraphReadContext): Either[ApiError, Option[GraphNode]]
  def neighbors(
      request: GraphNeighborhood,
      context: GraphReadContext
  ): Either[ApiError, Option[GraphPage]]

final case class AuditStage(name: String, latencyMs: Long, retries: Int = 0, cacheHits: Int = 0)
final case class AuditScore(name: String, score: Double, weight: Double)

/** Public identifiers and counters emitted by the execution adapter. */
final case class QueryAudit(
    plan: QueryPlan,
    stages: Vector[AuditStage],
    queryTemplateIds: Vector[String] = Vector.empty,
    indexes: Vector[String] = Vector.empty,
    scoreComponents: Vector[AuditScore] = Vector.empty,
    promptVersions: Map[String, String] = Map.empty,
    modelVersions: Map[String, String] = Map.empty,
    metadataFilters: Map[String, String] = Map.empty,
    retrievalModes: Vector[QueryRetrievalMode] = Vector.empty
)

final case class AuditedQueryResult(
    result: QueryExecutionResult,
    evidence: EvidenceBundle,
    audit: QueryAudit
)

/** Execution and its read artifacts are produced by the same bounded workflow. */
@FunctionalInterface
trait AuditedQueryExecution:
  def execute(input: QueryExecutionInput): Either[ApiError, AuditedQueryResult]
