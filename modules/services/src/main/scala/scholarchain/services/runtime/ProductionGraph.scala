package scholarchain.services.runtime

import java.time.Clock
import scholarchain.core.model.GraphNode
import scholarchain.rag.runtime.{GraphNodeReadIssue, NeptuneGraphBrowser}
import scholarchain.services.http.ApiError
import scholarchain.services.read.{
  GraphNeighborhood,
  GraphNeighbor,
  GraphPage,
  GraphReadContext,
  GraphReader
}

private[runtime] final class ProductionGraph(browser: NeptuneGraphBrowser) extends GraphReader:
  def ready(tenants: Iterator[String], clock: Clock = Clock.systemUTC()): Boolean =
    val probe = s"researcher:sc1:${"0" * 32}"
    tenants
      .nextOption()
      .exists(tenant => browser.read(tenant, probe, clock.instant().plusMillis(200)).isRight)

  override def node(id: String, context: GraphReadContext): Either[ApiError, Option[GraphNode]] =
    browser.read(context.request.caller.tenant, id, context.deadline).left.map(toApiError)

  override def neighbors(
      request: GraphNeighborhood,
      context: GraphReadContext
  ): Either[ApiError, Option[GraphPage]] =
    browser
      .neighbors(
        context.request.caller.tenant,
        request.nodeId,
        request.direction.wire,
        request.depth,
        request.limit,
        request.edgeTypes,
        request.cursor,
        context.deadline
      )
      .left
      .map(toApiError)
      .map(
        _.map(page =>
          GraphPage(page.neighbors.map(row => GraphNeighbor(row.node, row.path)), page.nextCursor)
        )
      )

  private def toApiError(issue: GraphNodeReadIssue): ApiError = issue match
    case GraphNodeReadIssue.InvalidRequest   => ApiError.InvalidRequest
    case GraphNodeReadIssue.ScopeDenied      => ApiError.NotFound
    case GraphNodeReadIssue.DeadlineExceeded => ApiError.Timeout
    case GraphNodeReadIssue.Unavailable      => ApiError.Unavailable
    case GraphNodeReadIssue.InvalidData      => ApiError.DownstreamFailure
