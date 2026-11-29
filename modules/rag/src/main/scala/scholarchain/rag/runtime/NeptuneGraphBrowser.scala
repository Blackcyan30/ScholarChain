package scholarchain.rag.runtime

import java.time.{Clock, Duration, Instant}
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import scholarchain.core.ids.{ExportHashFields, StableIds}
import scholarchain.core.model.{EdgeClass, GraphEdge, GraphNode, NodeClass, Provenance, SourceType}
import scholarchain.core.validation.Validation
import scholarchain.core.wire.StrictJson.read as readJson
import software.amazon.awssdk.awscore.AwsRequestOverrideConfiguration
import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.core.exception.{
  ApiCallAttemptTimeoutException,
  ApiCallTimeoutException
}
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.{
  ClientTimeoutException,
  ExecuteOpenCypherQueryRequest,
  TimeLimitExceededException
}

enum GraphNodeReadIssue:
  case InvalidRequest, ScopeDenied, DeadlineExceeded, Unavailable, InvalidData

final case class NeptuneGraphNeighbor(node: GraphNode, path: Vector[GraphEdge])
final case class NeptuneGraphPage(
    neighbors: Vector[NeptuneGraphNeighbor],
    nextCursor: Option[String]
)

/** Looks up a graph node for a tenant that the caller has authenticated. The deployment supplies
  * the approved tenant-to-run bindings and an SDK client for their Neptune cluster.
  */
final class NeptuneGraphBrowser(
    client: NeptunedataClient,
    approvedRunsByTenant: Map[String, String],
    clock: Clock = Clock.systemUTC()
):
  import NeptuneGraphBrowser.*
  import GraphNodeReadIssue.*

  require(
    approvedRunsByTenant.nonEmpty &&
      approvedRunsByTenant.forall { (tenant, runId) =>
        tenant != null && tenant.length <= 1024 && !tenant.isBlank &&
        ExportHashFields.valid(tenant) && runId != null && StableIds.isRunId(runId)
      },
    "invalid Neptune graph tenant-to-run bindings"
  )

  def read(
      tenant: String,
      nodeId: String,
      deadline: Instant
  ): Either[GraphNodeReadIssue, Option[GraphNode]] =
    for
      graphRunId <- approvedRunsByTenant.get(tenant).toRight(ScopeDenied)
      _ <- Either.cond(validNodeId(nodeId), (), InvalidRequest)
      node <- bounded(deadline)((_, millis) => readNode(nodeId, graphRunId, millis))
    yield node

  def neighbors(
      tenant: String,
      nodeId: String,
      direction: String,
      depth: Int,
      limit: Int,
      edgeTypes: Vector[EdgeClass],
      cursor: Option[String],
      deadline: Instant
  ): Either[GraphNodeReadIssue, Option[NeptuneGraphPage]] =
    for
      run <- approvedRunsByTenant.get(tenant).toRight(ScopeDenied)
      traversal <- Direction.values.find(_.wire == direction).toRight(InvalidRequest)
      _ <- Either.cond(
        validNodeId(nodeId) && depth >= 1 && depth <= 3 && limit >= 1 && limit <= 200 &&
          edgeTypes != null && edgeTypes.nonEmpty && edgeTypes.forall(_ != null) &&
          edgeTypes.distinct.size == edgeTypes.size,
        (),
        InvalidRequest
      )
      after <- afterId(cursor, run)
      selection = Neighborhood(nodeId, run, traversal, depth, limit, edgeTypes, after)
      page <- bounded(deadline) { (expires, millis) =>
        readNode(nodeId, run, millis).flatMap {
          case None    => Right(None)
          case Some(_) =>
            bounded(expires) { (_, left) =>
              execute(selection.statement, selection.parameters, left)
                .flatMap(response => decodePage(response, selection))
                .map(Some(_))
            }
        }
      }
    yield page

  private def bounded[A](deadline: Instant)(
      operation: (Instant, Long) => Either[GraphNodeReadIssue, A]
  ): Either[GraphNodeReadIssue, A] =
    if deadline == null then Left(InvalidRequest)
    else
      val start = clock.instant()
      if !deadline.isAfter(start) then Left(DeadlineExceeded)
      else
        val remaining = Duration.between(start, deadline)
        val budget = if remaining.compareTo(MaxTimeout) > 0 then MaxTimeout else remaining
        val millis = budget.toMillis
        if millis <= 0 then Left(DeadlineExceeded)
        else
          val expires = start.plus(budget)
          val result = operation(expires, millis)
          if clock.instant().isBefore(expires) then result else Left(DeadlineExceeded)

  private def readNode(nodeId: String, graphRunId: String, millis: Long) =
    execute(NodeQuery, ujson.Obj("nodeId" -> nodeId, "runId" -> graphRunId), millis)
      .flatMap(decode(_, nodeId, graphRunId))

  private def execute(
      statement: String,
      parameters: ujson.Obj,
      millis: Long
  ): Either[GraphNodeReadIssue, Document] =
    val timeout = Duration.ofMillis(millis)
    val overrides = AwsRequestOverrideConfiguration
      .builder()
      .apiCallTimeout(timeout)
      .apiCallAttemptTimeout(timeout)
      .build()
    val request = ExecuteOpenCypherQueryRequest
      .builder()
      .openCypherQuery(s"USING QUERY:TIMEOUTMILLISECONDS $millis\n$statement")
      .parameters(ujson.write(parameters))
      .overrideConfiguration(overrides)
      .build()
    try Right(client.executeOpenCypherQuery(request).results())
    catch
      case _: (ApiCallTimeoutException | ApiCallAttemptTimeoutException | ClientTimeoutException |
            TimeLimitExceededException) =>
        Left(DeadlineExceeded)
      case NonFatal(_) => Left(Unavailable)

private object NeptuneGraphBrowser:
  private val MaxTimeout = Duration.ofSeconds(5)
  private val NodeQuery =
    """MATCH (n)
      |WHERE id(n) = $nodeId AND coalesce(n.graphRunId, n.runId) = $runId
      |RETURN id(n) AS nodeId, labels(n) AS nodeClasses, properties(n) AS properties
      |LIMIT 2""".stripMargin

  private enum Direction(val wire: String):
    case In extends Direction("in")
    case Out extends Direction("out")
    case Both extends Direction("both")

    def directionFilter: String = this match
      case In =>
        " AND (type(hops[i]) = 'COAUTHORED_WITH' OR id(endNode(hops[i])) = id(vertices[i]))"
      case Out =>
        " AND (type(hops[i]) = 'COAUTHORED_WITH' OR id(startNode(hops[i])) = id(vertices[i]))"
      case Both => ""

    def step(id: String, edge: GraphEdge): String =
      if id == edge.fromId && (edge.edgeType.undirected || this != In) then edge.toId
      else if id == edge.toId && (edge.edgeType.undirected || this != Out) then edge.fromId
      else throw new IllegalArgumentException("edge does not extend path in the selected direction")

  private final case class Neighborhood(
      nodeId: String,
      run: String,
      direction: Direction,
      depth: Int,
      limit: Int,
      edgeTypes: Vector[EdgeClass],
      after: String
  ):
    def parameters: ujson.Obj = ujson.Obj(
      "nodeId" -> nodeId,
      "runId" -> run,
      "afterId" -> after,
      "edgeTypes" -> ujson.Arr.from(edgeTypes.map(_.wire))
    )

    def statement: String =
      // Depth, limit, and relationship orientation come from validated bounded values above.
      // Keep one shortest path per endpoint, breaking ties by stable edge IDs. Re-read only the
      // winning edges to avoid collecting every candidate path for a densely connected node.
      val orientation = direction.directionFilter
      s"""MATCH (origin) WHERE id(origin) = $$nodeId
         |  AND coalesce(origin.graphRunId, origin.runId) = $$runId
         |MATCH p=(origin)-[*1..$depth]-(n)
         |WHERE id(n) <> $$nodeId AND id(n) > $$afterId
         |WITH n, length(p) AS depth, nodes(p) AS vertices, relationships(p) AS hops
         |WHERE size([v IN vertices WHERE coalesce(v.graphRunId, v.runId) = $$runId]) = depth + 1
         |  AND size([i IN range(0, depth - 1) WHERE type(hops[i]) IN $$edgeTypes
         |    AND coalesce(hops[i].graphRunId, hops[i].runId) = $$runId$orientation]) = depth
         |WITH n, min(toString(depth) + ':' + join([r IN hops | id(r)], ',')) AS winner
         |ORDER BY id(n) LIMIT ${limit + 1}
         |WITH n, split(substring(winner, 2), ',') AS edgeIds
         |UNWIND range(0, size(edgeIds) - 1) AS position
         |MATCH (source)-[r]->(target) WHERE id(r) = edgeIds[position]
         |  AND coalesce(r.graphRunId, r.runId) = $$runId
         |WITH n, position, {edgeId: id(r), fromId: id(source), toId: id(target),
         |  edgeType: type(r), properties: properties(r)} AS edge ORDER BY id(n), position
         |WITH n, collect(edge) AS chosen
         |RETURN {nodeId: id(n), nodeClasses: labels(n), properties: properties(n)} AS node,
         |  chosen AS path, id(n) AS sortId ORDER BY sortId""".stripMargin

  private def afterId(cursor: Option[String], runId: String): Either[GraphNodeReadIssue, String] =
    cursor match
      case None        => Right("")
      case Some(value) =>
        val prefix = s"$runId|"
        Option(value)
          .filter(_.startsWith(prefix))
          .map(_.stripPrefix(prefix))
          .filter(validNodeId)
          .toRight(GraphNodeReadIssue.InvalidRequest)

  private def decodePage(
      response: Document,
      selection: Neighborhood
  ): Either[GraphNodeReadIssue, NeptuneGraphPage] =
    try
      val rows = response.asList()
      require(rows.size <= selection.limit + 1)
      var previous = selection.after
      val page = rows.asScala.map { row =>
        val fields = row.asMap()
        val nodeRow = fields.get("node")
        val id = nodeRow.asMap().get("nodeId").asString()
        require(validNodeId(id) && id > previous && id != selection.nodeId)
        previous = id
        val node = decodeNode(nodeRow, id, selection.run)
        val pathValues = fields.get("path").asList()
        require(pathValues.size() >= 1 && pathValues.size() <= selection.depth)
        val path = pathValues.asScala.map(decodeEdge(_, selection.run)).toVector
        val visited = path.scanLeft(selection.nodeId) { (at, edge) =>
          require(selection.edgeTypes.contains(edge.edgeType))
          selection.direction.step(at, edge)
        }
        require(visited.last == id && visited.distinct.size == visited.size)
        NeptuneGraphNeighbor(node, path)
      }.toVector
      val retained = page.take(selection.limit)
      val next =
        Option.when(page.size > selection.limit)(s"${selection.run}|${retained.last.node.nodeId}")
      Right(NeptuneGraphPage(retained, next))
    catch case NonFatal(_) => Left(GraphNodeReadIssue.InvalidData)

  private val ReservedProperties = Set(
    "displayName",
    "sourceType",
    "sourceRecordIds",
    "snapshotId",
    "runId",
    "graphRunId",
    "policyVersion",
    "promptVersion"
  )

  private def decode(
      response: Document,
      expectedNodeId: String,
      expectedGraphRunId: String
  ): Either[GraphNodeReadIssue, Option[GraphNode]] =
    try
      val rows = response.asList()
      rows.size() match
        case 0 => Right(None)
        case 1 => Right(Some(decodeNode(rows.get(0), expectedNodeId, expectedGraphRunId)))
        case _ => Left(GraphNodeReadIssue.InvalidData)
    catch case NonFatal(_) => Left(GraphNodeReadIssue.InvalidData)

  private def decodeNode(
      row: Document,
      expectedNodeId: String,
      expectedGraphRunId: String
  ): GraphNode =
    val fields = row.asMap()
    val nodeId = fields.get("nodeId").asString()
    val properties = fields.get("properties").asMap().asScala
    require(nodeId == expectedNodeId)
    val provenance = decodeProvenance(properties, expectedGraphRunId)
    val labels = fields.get("nodeClasses").asList()
    require(labels.size() == 1)
    val nodeClass = NodeClass.values.find(_.wire == labels.get(0).asString()).get
    val node = GraphNode(
      nodeId,
      nodeClass,
      checkedString(properties("displayName")),
      custom(properties),
      provenance
    )
    require(Validation.validate(node).isRight)
    node

  private def decodeEdge(row: Document, run: String): GraphEdge =
    val fields = row.asMap()
    val properties = fields.get("properties").asMap().asScala
    val edge = GraphEdge(
      checkedString(fields.get("edgeId")),
      checkedString(fields.get("fromId")),
      EdgeClass.values.find(_.wire == checkedString(fields.get("edgeType"))).get,
      checkedString(fields.get("toId")),
      custom(properties),
      decodeProvenance(properties, run)
    )
    require(Validation.validate(edge).isRight)
    edge

  private def decodeProvenance(
      properties: scala.collection.Map[String, Document],
      expectedGraphRunId: String
  ): Provenance =
    def string(key: String): String = checkedString(properties(key))
    def optional(key: String): Option[String] = properties.get(key).map(checkedString)
    val sourceRunId = string("runId")
    // Legacy vertices lack a separate export membership property.
    val graphRunId = optional("graphRunId").getOrElse(sourceRunId)
    require(graphRunId == expectedGraphRunId)
    val sourceRecordIds = readJson[Vector[String]](string("sourceRecordIds"))
    // Escapes in the CSV property can decode to malformed Unicode in a record ID.
    require(sourceRecordIds.forall(validGraphText))
    Provenance(
      SourceType.values.find(_.wire == string("sourceType")).get,
      sourceRecordIds,
      optional("snapshotId"),
      sourceRunId,
      optional("policyVersion"),
      optional("promptVersion")
    )
  private def custom(properties: scala.collection.Map[String, Document]): Map[String, String] =
    properties.iterator
      .filterNot((key, _) => ReservedProperties(key))
      .map((key, value) => key -> propertyText(key, value))
      .toMap

  private def validNodeId(value: String): Boolean =
    value != null && value.length <= 256 && validGraphText(value) && StableIds.isNodeId(value)

  private def checkedString(value: Document): String =
    val text = value.asString()
    require(validGraphText(text))
    text

  private def validGraphText(value: String): Boolean =
    value != null && ExportHashFields.valid(value)

  private def propertyText(key: String, value: Document): String =
    require(key.matches("[A-Za-z_][A-Za-z0-9_]*"))
    // NeptuneCsv stores these named properties as integers and other properties as strings.
    val text = key match
      case "jointPublicationCount" => value.asNumber().bigDecimalValue().longValueExact().toString
      case "firstCollaborationYear" | "lastCollaborationYear" | "windowStartYear" |
          "windowEndYear" =>
        value.asNumber().bigDecimalValue().intValueExact().toString
      case _ => value.asString()
    require(text.nonEmpty && ExportHashFields.valid(text))
    text
