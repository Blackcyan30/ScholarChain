package scholarchain.rag.runtime

import java.time.Duration
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{
  CoauthorEdge,
  EdgeClass,
  GraphEdge,
  LoadManifest,
  Provenance,
  SourceType
}
import scholarchain.core.validation.Validation
import scholarchain.core.wire.StrictJson.read as readJson
import scholarchain.storage.neptune.{GraphBatch, VerifiedArtifact}
import software.amazon.awssdk.awscore.AwsRequestOverrideConfiguration
import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.ExecuteOpenCypherQueryRequest

final case class PathEdgeSupport(
    edge: CoauthorEdge,
    publications: Vector[PathPublication],
    relationship: GraphEdge
)

trait PathSupportReader:
  /** Read matching CoauthorEdge exports and their bounded representative work records from the
    * selected graph run's verified input artifacts. Bind each work to its source pointer and honor
    * the remaining query deadline, including any retries. Missing or conflicting records return an
    * issue.
    */
  def read(
      scope: GraphScope,
      edgeIds: Vector[String],
      timeoutMillis: Int
  ): Either[QueryIssue, Vector[PathEdgeSupport]]

/** Index the verified Phase 7 GraphBatch for a bounded deployment. Larger deployments may implement
  * the port with an indexed reader over the same immutable records.
  */
final class VerifiedGraphPathSupportReader(
    manifest: LoadManifest,
    artifact: VerifiedArtifact,
    maxArtifactRecords: Int
) extends PathSupportReader:
  private val graph = artifact.graph
  private val graphRows = graph.nodes.size.toLong + graph.edges.size
  require(
    Validation.errors(manifest).isEmpty && manifest.destination == "NEPTUNE" &&
      manifest.artifactUri == artifact.uri && manifest.contentHash == artifact.contentHash &&
      manifest.recordCount == artifact.recordCount && artifact.recordCount == graphRows,
    "verified artifact does not match the Neptune graph manifest"
  )
  require(
    maxArtifactRecords > 0 &&
      graphRows + graph.works.size + graph.coauthors.size <= maxArtifactRecords.toLong,
    "verified graph exceeds the path support record limit"
  )

  private val indexed = new IndexedGraphPathSupportReader(manifest.runId, graph, _ => artifact.uri)

  def read(
      scope: GraphScope,
      edgeIds: Vector[String],
      timeoutMillis: Int
  ): Either[QueryIssue, Vector[PathEdgeSupport]] = indexed.read(scope, edgeIds, timeoutMillis)

private[runtime] final class IndexedGraphPathSupportReader(
    runId: String,
    graph: GraphBatch,
    workSource: String => String
) extends PathSupportReader:

  private val coauthors = graph.coauthors.map { edge =>
    edge.edgeId -> (edge, PathFinder.retainedPublicationIds(edge))
  }.toMap
  private val works = graph.works.map(work => work.workId -> work).toMap
  private val relationships = graph.edges.collect {
    case edge if edge.edgeType == EdgeClass.CoauthoredWith =>
      edge.properties("coauthorEdgeId") -> edge
  }.toMap

  def read(
      scope: GraphScope,
      edgeIds: Vector[String],
      timeoutMillis: Int
  ): Either[QueryIssue, Vector[PathEdgeSupport]] =
    val started = System.nanoTime()
    def expired: Boolean = System.nanoTime() - started >= timeoutMillis.toLong * 1000000L
    if !scope.valid || timeoutMillis <= 0 || timeoutMillis > PathFinder.MaxTimeoutMillis ||
      edgeIds.size > QueryBounds.MaxPathDepth * QueryBounds.MaxGraphLimit ||
      edgeIds.distinct != edgeIds || !edgeIds.forall(StableIds.isCoauthorEdgeId)
    then Left(QueryIssue.InvalidRequest("invalid path support selection"))
    else if scope.runId != runId then
      Left(QueryIssue.Unsupported("path support is unavailable for the selected graph run"))
    else
      val records = Vector.newBuilder[PathEdgeSupport]
      val ids = edgeIds.iterator
      while ids.hasNext && !expired do
        val id = ids.next()
        val support = for
          entry <- coauthors.get(id)
          (edge, retained) = entry
          relation <- relationships.get(id)
          if scope.matches(edge.provenance, edge.windowStartYear, edge.windowEndYear)
          if scope.matches(relation.provenance, edge.windowStartYear, edge.windowEndYear)
        yield PathEdgeSupport(
          edge,
          retained.map(workId => PathPublication(works(workId), workSource(workId))),
          relation
        )
        support match
          case Some(record) => records += record
          case None => return Left(QueryIssue.InvalidData("missing scoped graph support record"))
      if expired then Left(QueryIssue.Unavailable("path support deadline exceeded"))
      else Right(records.result())

private[runtime] object NeptunePathQuery:
  final case class Prepared(statement: String, parameters: Map[String, ujson.Value])

  def prepare(selection: PathSelection): Either[QueryIssue, Prepared] =
    PathFinder.validateSelection(selection).map { _ =>
      val scope = selection.scope
      val common = Map[String, ujson.Value](
        "fromId" -> ujson.Str(selection.fromId),
        "runId" -> ujson.Str(scope.runId),
        "metricVersion" -> ujson.Str(scope.metricVersion),
        "startYear" -> ujson.Num(scope.window.start),
        "endYear" -> ujson.Num(scope.window.end)
      )
      val (pattern, target, parameters) = selection.toId match
        case Some(toId) =>
          (
            s"[:COAUTHORED_WITH*1..${selection.maxDepth}]",
            "id(b) = $toId",
            common.updated("toId", ujson.Str(toId))
          )
        case None => ("[:COAUTHORED_WITH]", "id(b) <> $fromId", common)

      // Depth, LIMIT and the server hint are bounded integers. All graph values are parameters.
      val statement = s"""USING QUERY:TIMEOUTMILLISECONDS ${selection.timeoutMillis}
           |MATCH p = (a:Researcher)-$pattern-(b:Researcher)
           |WHERE id(a) = $$fromId AND $target
           |  AND size([r IN relationships(p) WHERE r.runId = $$runId
           |    AND r.policyVersion = $$metricVersion
           |    AND r.windowStartYear = $$startYear AND r.windowEndYear = $$endYear]) = length(p)
           |WITH p, [n IN nodes(p) | id(n)] AS researcherIds,
           |  length(p) AS depth, [r IN relationships(p) | id(r)] AS relationshipIds
           |ORDER BY depth, join(researcherIds, '|'), join(relationshipIds, '|')
           |LIMIT ${selection.limit}
           |RETURN researcherIds, [r IN relationships(p) | {
           |  relationshipId: id(r), startId: id(startNode(r)), endId: id(endNode(r)),
           |  coauthorEdgeId: r.coauthorEdgeId, weight: r.jointPublicationCount,
           |  firstYear: r.firstCollaborationYear, lastYear: r.lastCollaborationYear,
           |  startYear: r.windowStartYear, endYear: r.windowEndYear, sourceType: r.sourceType,
           |  sourceRecordIds: r.sourceRecordIds, snapshotId: r.snapshotId, runId: r.runId,
           |  policyVersion: r.policyVersion, promptVersion: r.promptVersion
           |}] AS hops""".stripMargin
      Prepared(statement, parameters)
    }

/** Executes only the runtime's read templates. The injected SDK client supplies the endpoint and
  * credentials. Publication support comes from the run's authoritative export records.
  */
final class NeptunePathReader(client: NeptunedataClient, support: PathSupportReader)
    extends PathReader:
  import NeptunePathReader.*

  def read(selection: PathSelection): Either[QueryIssue, Vector[CollaborationPath]] =
    val start = System.nanoTime()
    def remainingNanos: Long = selection.timeoutMillis.toLong * 1000000L -
      (System.nanoTime() - start)
    def timedOut: QueryIssue = QueryIssue.Unavailable("path deadline exceeded")

    for
      prepared <- NeptunePathQuery.prepare(selection)
      available = remainingNanos
      response <-
        if available > 0 then execute(prepared, Duration.ofNanos(available))
        else Left(timedOut)
      matching <- decode(response, selection)
      rows <-
        if remainingNanos <= 0 then Left(timedOut)
        else if matching.isEmpty then Right(Vector.empty)
        else
          val ids = matching.flatMap(_.hops.map(_.edgeId)).distinct
          val remaining = remainingNanos / 1000000L
          if remaining <= 0 then Left(timedOut)
          else
            val loaded =
              try support.read(selection.scope, ids, remaining.toInt)
              catch case NonFatal(_) => Left(QueryIssue.Unavailable("path support read failed"))
            loaded.flatMap(records => attach(matching, ids, records))
      result <- PathFinder.validateResult(selection, rows)
      _ <- if remainingNanos > 0 then Right(()) else Left(timedOut)
    yield result.paths

  private def execute(
      prepared: NeptunePathQuery.Prepared,
      timeout: Duration
  ): Either[QueryIssue, Document] =
    val overrides = AwsRequestOverrideConfiguration
      .builder()
      .apiCallTimeout(timeout)
      .apiCallAttemptTimeout(timeout)
      .build()
    val request = ExecuteOpenCypherQueryRequest
      .builder()
      .openCypherQuery(prepared.statement)
      .parameters(ujson.write(ujson.Obj.from(prepared.parameters)))
      .overrideConfiguration(overrides)
      .build()
    try Right(client.executeOpenCypherQuery(request).results())
    catch case NonFatal(_) => Left(QueryIssue.Unavailable("Neptune path read failed"))

private[runtime] object NeptunePathReader:
  private final case class RawHop(
      relationshipId: String,
      startId: String,
      endId: String,
      edgeId: String,
      weight: Long,
      firstYear: Int,
      lastYear: Int,
      startYear: Int,
      endYear: Int,
      provenance: Provenance
  )

  private final case class RawPath(researcherIds: Vector[String], hops: Vector[RawHop])

  private def decode(
      response: Document,
      selection: PathSelection
  ): Either[QueryIssue, Vector[RawPath]] =
    try
      val rows = response.asList().asScala
      require(rows.size <= selection.limit)
      val paths = rows.toVector.map { row =>
        val fields = row.asMap()
        val ids = fields.get("researcherIds").asList().asScala
        val hops = fields.get("hops").asList().asScala
        require(hops.nonEmpty && hops.size <= selection.maxDepth && ids.size == hops.size + 1)
        RawPath(ids.toVector.map(_.asString()), hops.toVector.map(decodeHop))
      }
      val shortest = paths.map(_.hops.size).minOption
      Right(paths.filter(path => shortest.contains(path.hops.size)))
    catch case NonFatal(_) => Left(QueryIssue.InvalidData("invalid Neptune path result"))

  private def decodeHop(value: Document): RawHop =
    val fields = value.asMap()
    def str(field: String): String = fields.get(field).asString()
    def optional(field: String): Option[String] =
      Option(fields.get(field)).filterNot(_.isNull()).map(_.asString())
    def int(field: String): Int = fields.get(field).asNumber().bigDecimalValue().intValueExact()
    RawHop(
      str("relationshipId"),
      str("startId"),
      str("endId"),
      str("coauthorEdgeId"),
      fields.get("weight").asNumber().bigDecimalValue().longValueExact(),
      int("firstYear"),
      int("lastYear"),
      int("startYear"),
      int("endYear"),
      Provenance(
        SourceType.values.find(_.wire == str("sourceType")).get,
        readJson[Vector[String]](str("sourceRecordIds")),
        optional("snapshotId"),
        str("runId"),
        optional("policyVersion"),
        optional("promptVersion")
      )
    )

  private def attach(
      rows: Vector[RawPath],
      ids: Vector[String],
      records: Vector[PathEdgeSupport]
  ): Either[QueryIssue, Vector[CollaborationPath]] =
    val byId = records.map(record => record.edge.edgeId -> record).toMap
    if records.size != ids.size || byId.keySet != ids.toSet then
      Left(QueryIssue.InvalidData("path support does not match the selected relationships"))
    else
      val paths = rows.map { row =>
        val hops = row.hops.zip(row.researcherIds.zip(row.researcherIds.tail)).map {
          case (hop, (fromId, toId)) =>
            val record = byId(hop.edgeId)
            val edge = record.edge
            Option.when(
              hop.relationshipId == record.relationship.edgeId &&
                hop.provenance == record.relationship.provenance &&
                hop.startId == edge.researcherA && hop.endId == edge.researcherB &&
                hop.weight == edge.jointPublicationCount &&
                hop.firstYear == edge.firstCollaborationYear &&
                hop.lastYear == edge.lastCollaborationYear && hop.startYear == edge.windowStartYear &&
                hop.endYear == edge.windowEndYear
            )(
              CoauthorHop(
                fromId,
                toId,
                hop.relationshipId,
                hop.provenance,
                edge,
                record.publications.sortBy(_.work.workId)
              )
            )
        }
        Option.when(hops.forall(_.isDefined))(CollaborationPath(row.researcherIds, hops.flatten))
      }
      if paths.forall(_.isDefined) then Right(paths.flatten)
      else Left(QueryIssue.InvalidData("path support differs from the Neptune relationship"))
