package scholarchain.rag.runtime

import java.time.{Clock, Duration, Instant}
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import scholarchain.core.ids.{ExportHashFields, StableIds}
import scholarchain.core.model.{GraphNode, NodeClass, Provenance, SourceType}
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
      _ <- Either.cond(
        nodeId != null && nodeId.length <= 256 && validGraphText(nodeId) &&
          StableIds.isNodeId(nodeId) && deadline != null,
        (),
        InvalidRequest
      )
      start = clock.instant()
      _ <- Either.cond(deadline.isAfter(start), (), DeadlineExceeded)
      remaining = Duration.between(start, deadline)
      bounded = if remaining.compareTo(MaxTimeout) > 0 then MaxTimeout else remaining
      millis = bounded.toMillis
      _ <- Either.cond(millis > 0, (), DeadlineExceeded)
      result = execute(nodeId, graphRunId, millis).flatMap(decode(_, nodeId, graphRunId))
      node <-
        if clock.instant().isBefore(start.plus(bounded)) then result
        else Left(DeadlineExceeded)
    yield node

  private def execute(
      nodeId: String,
      graphRunId: String,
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
      .openCypherQuery(s"USING QUERY:TIMEOUTMILLISECONDS $millis\n$NodeQuery")
      .parameters(ujson.write(ujson.Obj("nodeId" -> nodeId, "runId" -> graphRunId)))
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
    def checkedString(value: Document): String =
      val text = value.asString()
      require(validGraphText(text))
      text
    def string(key: String): String = checkedString(properties(key))
    def optional(key: String): Option[String] = properties.get(key).map(checkedString)
    val sourceRunId = string("runId")
    // Legacy vertices lack a separate export membership property.
    val graphRunId = optional("graphRunId").getOrElse(sourceRunId)
    require(nodeId == expectedNodeId && graphRunId == expectedGraphRunId)

    val labels = fields.get("nodeClasses").asList()
    require(labels.size() == 1)
    val nodeClass = NodeClass.values.find(_.wire == labels.get(0).asString()).get
    val sourceRecordIds = readJson[Vector[String]](string("sourceRecordIds"))
    // Escapes in the CSV property can decode to malformed Unicode in a record ID.
    require(sourceRecordIds.forall(validGraphText))
    val provenance = Provenance(
      SourceType.values.find(_.wire == string("sourceType")).get,
      sourceRecordIds,
      optional("snapshotId"),
      sourceRunId,
      optional("policyVersion"),
      optional("promptVersion")
    )
    val customProperties = properties.iterator
      .filterNot((key, _) => ReservedProperties(key))
      .map((key, value) => key -> propertyText(key, value))
      .toMap
    val node = GraphNode(nodeId, nodeClass, string("displayName"), customProperties, provenance)
    require(Validation.validate(node).isRight)
    node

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
