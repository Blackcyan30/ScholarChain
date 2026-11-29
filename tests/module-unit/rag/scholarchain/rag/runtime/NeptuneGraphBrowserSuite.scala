package scholarchain.rag.runtime

import java.time.{Clock, Duration, Instant, ZoneId, ZoneOffset}
import scala.jdk.CollectionConverters.*

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{EdgeClass, GraphNode, NodeClass, Provenance, SourceType}
import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.core.exception.ApiCallTimeoutException
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.{
  ExecuteOpenCypherQueryRequest,
  ExecuteOpenCypherQueryResponse
}

class NeptuneGraphBrowserSuite extends munit.FunSuite:
  private val nodeId = "researcher:orcid:0000-0002-1825-0097"
  private val runId = "run:" + "a" * 32
  private val otherRunId = "run:" + "b" * 32
  private val tenant = "department-a"
  private val otherTenant = "department-b"
  private val now = Instant.parse("2026-11-23T12:00:00Z")
  private val deadline = now.plusMillis(625)
  private val clock = Clock.fixed(now, ZoneOffset.UTC)

  private val properties = Map(
    "displayName" -> Document.fromString("Jane, \"J.\" Smith"),
    "sourceType" -> Document.fromString("DBLP"),
    "sourceRecordIds" -> Document.fromString("[\"conf/kdd/SmithJ19\"]"),
    "snapshotId" -> Document.fromString("snapshot:dblp:2024-06-01"),
    "runId" -> Document.fromString(runId),
    "policyVersion" -> Document.fromString("graph-v1"),
    "orcid" -> Document.fromString("0000-0002-1825-0097"),
    "windowStartYear" -> Document.fromNumber(2015)
  )

  private def row(
      id: String = nodeId,
      labels: Vector[String] = Vector("Researcher"),
      fields: Map[String, Document] = properties
  ): Document = Document.fromMap(
    Map(
      "nodeId" -> Document.fromString(id),
      "nodeClasses" -> Document.fromList(labels.map(Document.fromString).asJava),
      "properties" -> Document.fromMap(fields.asJava)
    ).asJava
  )

  private final class Backend(
      rows: Document = Document.fromList(Vector(row()).asJava),
      duringRead: () => Unit = () => (),
      neighbors: ExecuteOpenCypherQueryRequest => Document = _ => fail("unexpected page read")
  ) extends NeptunedataClient:
    var requests = Vector.empty[ExecuteOpenCypherQueryRequest]
    def serviceName(): String = "neptunedata"
    def close(): Unit = ()
    override def executeOpenCypherQuery(
        request: ExecuteOpenCypherQueryRequest
    ): ExecuteOpenCypherQueryResponse =
      requests :+= request
      duringRead()
      val result =
        if request.openCypherQuery().contains(" AS path") then neighbors(request) else rows
      ExecuteOpenCypherQueryResponse.builder().results(result).build()

  private def browser(backend: Backend): NeptuneGraphBrowser =
    NeptuneGraphBrowser(backend, Map(tenant -> runId, otherTenant -> otherRunId), clock)

  private val neighborA = "researcher:sc1:" + "a" * 32
  private val neighborB = "researcher:sc1:" + "b" * 32
  private val workId = "work:dblp:conf/kdd/SmithJ19"

  private def edge(from: String, to: String, kind: EdgeClass, edgeRun: String = runId): Document =
    val id = StableIds.graphEdgeId(kind, from, to, "graph-v1", Vector("conf/kdd/SmithJ19"))
    val source = properties.view
      .filterKeys(Set("sourceType", "sourceRecordIds", "policyVersion", "snapshotId"))
      .toMap
      .updated("runId", Document.fromString(edgeRun))
    val extra = if kind == EdgeClass.CoauthoredWith then
      Map(
        "jointPublicationCount" -> Document.fromNumber(1),
        "firstCollaborationYear" -> Document.fromNumber(2019),
        "lastCollaborationYear" -> Document.fromNumber(2019),
        "coauthorEdgeId" -> Document.fromString(
          StableIds.coauthorEdgeId(from, to, 2015, 2020, "graph-v1")
        )
      )
    else Map.empty
    Document.fromMap(
      Map(
        "edgeId" -> Document.fromString(id),
        "fromId" -> Document.fromString(from),
        "toId" -> Document.fromString(to),
        "edgeType" -> Document.fromString(kind.wire),
        "properties" -> Document.fromMap((source ++ extra).asJava)
      ).asJava
    )

  private def neighbor(node: Document, path: Document*): Document =
    Document.fromMap(Map("node" -> node, "path" -> Document.fromList(path.asJava)).asJava)

  test("neighbor pages bind the run and seek by stable ID with a bounded typed path") {
    val types = Vector(EdgeClass.CoauthoredWith)
    val backend = Backend(neighbors = request =>
      val params = ujson.read(request.parameters())
      val left = neighbor(row(id = neighborA), edge(nodeId, neighborA, types.head))
      val right = neighbor(row(id = neighborB), edge(nodeId, neighborB, types.head))
      Document.fromList((if params("afterId").str.isEmpty then Vector(left, right)
                         else Vector(right)).asJava))
    val graph = browser(backend)
    def read(cursor: Option[String]) = graph
      .neighbors(tenant, nodeId, "in", 2, 1, types, cursor, deadline)
      .fold(issue => fail(issue.toString), identity)
      .get
    val first = read(None)
    assertEquals(first.neighbors.map(_.node.nodeId), Vector(neighborA))
    assertEquals(first.neighbors.head.path.map(_.edgeType), types)
    assert(first.nextCursor.nonEmpty)
    val second = read(first.nextCursor)
    assertEquals(second.neighbors.map(_.node.nodeId), Vector(neighborB))
    assertEquals(second.nextCursor, None)
    assertEquals(read(first.nextCursor), second)
    val pageQuery = backend.requests(1)
    val cypher = pageQuery.openCypherQuery()
    assert(cypher.contains("*1..2") && cypher.contains("LIMIT 2"))
    assert(cypher.contains("nodes(p)") && cypher.contains("relationships(p)"))
    assert(!cypher.contains(nodeId) && !cypher.contains(runId))
    val params = ujson.read(pageQuery.parameters())
    assertEquals(params("runId").str, runId)
    assertEquals(params("edgeTypes").arr.map(_.str).toVector, types.map(_.wire))
    assertEquals(ujson.read(backend.requests(3).parameters())("afterId").str, neighborA)
    val count = backend.requests.size
    assertEquals(
      graph.neighbors(otherTenant, nodeId, "in", 2, 1, types, first.nextCursor, deadline),
      Left(GraphNodeReadIssue.InvalidRequest)
    )
    assertEquals(backend.requests.size, count)
  }

  test("neighbor readback rejects foreign nodes, incorrect directions and foreign edges") {
    val work = row(id = workId, labels = Vector("Work"))
    val authored = edge(nodeId, workId, EdgeClass.Authored)
    val valid = Backend(neighbors = _ => Document.fromList(Vector(neighbor(work, authored)).asJava))
    val authoredPage = browser(valid)
      .neighbors(
        tenant,
        nodeId,
        "out",
        1,
        2,
        Vector(EdgeClass.Authored),
        None,
        deadline
      )
      .toOption
      .get
      .get
    assertEquals(authoredPage.neighbors.map(_.node.nodeId), Vector(workId))
    val invalid = Vector(
      neighbor(work, authored) -> "in",
      neighbor(work, edge(nodeId, workId, EdgeClass.Authored, otherRunId)) -> "out",
      neighbor(
        row(
          id = workId,
          labels = Vector("Work"),
          fields = properties.updated("runId", Document.fromString(otherRunId))
        ),
        authored
      ) -> "out"
    )
    invalid.foreach { (entry, direction) =>
      val backend = Backend(neighbors = _ => Document.fromList(Vector(entry).asJava))
      assertEquals(
        browser(backend)
          .neighbors(tenant, nodeId, direction, 1, 2, Vector(EdgeClass.Authored), None, deadline),
        Left(GraphNodeReadIssue.InvalidData)
      )
    }
    val empty = Document.fromList(Vector.empty[Document].asJava)
    val missingAnchor = Backend(rows = empty)
    assertEquals(
      browser(missingAnchor)
        .neighbors(tenant, nodeId, "both", 1, 1, Vector(EdgeClass.Authored), None, deadline),
      Right(None)
    )
    assertEquals(missingAnchor.requests.size, 1)
    val isolated = Backend(neighbors = _ => empty)
    assertEquals(
      browser(isolated)
        .neighbors(tenant, nodeId, "both", 1, 1, Vector(EdgeClass.Authored), None, deadline)
        .toOption
        .get
        .get
        .neighbors,
      Vector.empty
    )
  }

  test("binds the approved tenant run and exact id in a bounded Neptune read") {
    val backend = Backend()
    val result = browser(backend).read(tenant, nodeId, deadline)
    val expected = GraphNode(
      nodeId,
      NodeClass.Researcher,
      "Jane, \"J.\" Smith",
      Map("orcid" -> "0000-0002-1825-0097", "windowStartYear" -> "2015"),
      Provenance(
        SourceType.Dblp,
        Vector("conf/kdd/SmithJ19"),
        Some("snapshot:dblp:2024-06-01"),
        runId,
        Some("graph-v1"),
        None
      )
    )
    assertEquals(result, Right(Some(expected)))
    assertEquals(backend.requests.size, 1)
    val request = backend.requests.head
    val statement = request.openCypherQuery()
    assert(statement.startsWith("USING QUERY:TIMEOUTMILLISECONDS 625\n"))
    assert(statement.contains("id(n) = $nodeId AND coalesce(n.graphRunId, n.runId) = $runId"))
    assert(statement.endsWith("LIMIT 2"))
    assert(!statement.contains(nodeId) && !statement.contains(runId))
    assertEquals(ujson.read(request.parameters()), ujson.Obj("nodeId" -> nodeId, "runId" -> runId))
    val overrides = request.overrideConfiguration().get()
    assertEquals(overrides.apiCallTimeout().get(), Duration.ofMillis(625))
    assertEquals(overrides.apiCallAttemptTimeout().get(), Duration.ofMillis(625))
  }

  private val enrichedVertices = Vector(
    (NodeClass.Topic, "topic:openalex:T10001", "T10001", "Graph learning"),
    (NodeClass.Institution, "institution:openalex:I1000000001", "I1000000001", "Example University")
  )

  enrichedVertices.foreach { (nodeClass, id, sourceRecordId, name) =>
    test(s"reads an OpenAlex ${nodeClass.wire} by graph membership and preserves its source run") {
      val snapshot = "snapshot:openalex:spark-test"
      val fields = Map(
        "displayName" -> Document.fromString(name),
        "sourceType" -> Document.fromString("OPENALEX"),
        "sourceRecordIds" -> Document.fromString(ujson.write(ujson.Arr(sourceRecordId))),
        "snapshotId" -> Document.fromString(snapshot),
        "runId" -> Document.fromString(otherRunId),
        "policyVersion" -> Document.fromString("normalize-v1"),
        "graphRunId" -> Document.fromString(runId)
      )
      val entry = row(id = id, labels = Vector(nodeClass.wire), fields = fields)
      val backend = Backend(Document.fromList(Vector(entry).asJava))
      val expected = GraphNode(
        id,
        nodeClass,
        name,
        Map.empty,
        Provenance(
          SourceType.OpenAlex,
          Vector(sourceRecordId),
          Some(snapshot),
          otherRunId,
          Some("normalize-v1"),
          None
        )
      )
      assertEquals(browser(backend).read(tenant, id, deadline), Right(Some(expected)))
      assertEquals(backend.requests.size, 1)
      val request = backend.requests.head
      assertEquals(ujson.read(request.parameters()), ujson.Obj("nodeId" -> id, "runId" -> runId))
    }
  }

  test("rejects an unbound tenant before invoking Neptune") {
    val backend = Backend()
    assertEquals(
      browser(backend).read("department-c", nodeId, deadline),
      Left(GraphNodeReadIssue.ScopeDenied)
    )
    assertEquals(backend.requests.size, 0)
  }

  test("rejects invalid configured runs and invalid request ids before invoking Neptune") {
    val backend = Backend()
    intercept[IllegalArgumentException] {
      NeptuneGraphBrowser(backend, Map(tenant -> "graph-run"), clock)
    }
    assertEquals(
      browser(backend).read(tenant, "invalid id", deadline),
      Left(GraphNodeReadIssue.InvalidRequest)
    )
    assertEquals(backend.requests.size, 0)
  }

  test("keeps an empty result distinct from malformed data") {
    val backend = Backend(Document.fromList(Vector.empty[Document].asJava))
    assertEquals(browser(backend).read(otherTenant, nodeId, deadline), Right(None))
    assertEquals(ujson.read(backend.requests.head.parameters())("runId"), ujson.Str(otherRunId))
    val malformed = Backend(Document.fromMap(Map.empty[String, Document].asJava))
    assertEquals(
      browser(malformed).read(tenant, nodeId, deadline),
      Left(GraphNodeReadIssue.InvalidData)
    )
  }

  test("rejects a different node id or mismatched legacy run") {
    val returned = Vector(
      row(id = "researcher:sc1:" + "f" * 32),
      row(fields = properties.updated("runId", Document.fromString(otherRunId)))
    )
    returned.foreach { entry =>
      val backend = Backend(Document.fromList(Vector(entry).asJava))
      assertEquals(
        browser(backend).read(tenant, nodeId, deadline),
        Left(GraphNodeReadIssue.InvalidData)
      )
    }
  }

  test("rejects foreign or malformed graph membership even when the source run matches") {
    val memberships = Vector(
      Document.fromString(otherRunId),
      Document.fromString("graph-run"),
      Document.fromString(""),
      Document.fromNumber(21),
      Document.fromList(Vector(Document.fromString(runId)).asJava)
    )
    memberships.foreach { membership =>
      val entry = row(fields = properties.updated("graphRunId", membership))
      val backend = Backend(Document.fromList(Vector(entry).asJava))
      assertEquals(
        browser(backend).read(tenant, nodeId, deadline),
        Left(GraphNodeReadIssue.InvalidData),
        membership.toString
      )
    }
  }

  test("rejects malformed provenance and duplicate active rows even with valid membership") {
    val active = properties.updated("graphRunId", Document.fromString(runId))
    val returned = Vector(
      Vector(row(fields = active.updated("runId", Document.fromString("not-a-run")))),
      Vector(row(fields = active), row(fields = active))
    )
    returned.foreach { rows =>
      val backend = Backend(Document.fromList(rows.asJava))
      assertEquals(
        browser(backend).read(tenant, nodeId, deadline),
        Left(GraphNodeReadIssue.InvalidData)
      )
    }
  }

  test("rejects duplicate rows, conflicting labels and malformed CSV provenance") {
    val returned = Vector(
      Vector(row(), row()),
      Vector(row(labels = Vector("Researcher", "Work"))),
      Vector(row(fields = properties - "sourceType")),
      Vector(row(fields = properties.updated("sourceRecordIds", Document.fromString("[null]")))),
      Vector(row(fields = properties.updated("windowStartYear", Document.fromNumber(2015.5))))
    )
    returned.foreach { rows =>
      val backend = Backend(Document.fromList(rows.asJava))
      assertEquals(
        browser(backend).read(tenant, nodeId, deadline),
        Left(GraphNodeReadIssue.InvalidData)
      )
    }
  }

  test("rejects an expired deadline and maps an SDK timeout to a deadline error") {
    val backend = Backend(duringRead = () => throw ApiCallTimeoutException.builder().build())
    assertEquals(
      browser(backend).read(tenant, nodeId, Instant.MIN),
      Left(GraphNodeReadIssue.DeadlineExceeded)
    )
    assertEquals(
      browser(backend).read(tenant, nodeId, now),
      Left(GraphNodeReadIssue.DeadlineExceeded)
    )
    assertEquals(backend.requests.size, 0)
    assertEquals(
      browser(backend).read(tenant, nodeId, deadline),
      Left(GraphNodeReadIssue.DeadlineExceeded)
    )
    assertEquals(backend.requests.size, 1)
  }

  test("rejects unpaired surrogates in node text and decoded provenance") {
    val sourceRecordId = "conf/kdd/SmithJ19"
    val unpaired = 0xd800.toChar
    val malformed = Vector(
      "sourceRecordIds" -> ("[\"" + sourceRecordId + "\\" + "uD800\"]"),
      "sourceRecordIds" -> ("[\"" + sourceRecordId + "\\" + "uDC00\"]"),
      "displayName" -> ("Jane " + unpaired),
      "policyVersion" -> ("graph-v1" + unpaired),
      "promptVersion" -> ("prompt-v1" + unpaired)
    )
    malformed.foreach { (key, value) =>
      val entry = row(fields = properties.updated(key, Document.fromString(value)))
      val backend = Backend(Document.fromList(Vector(entry).asJava))
      assertEquals(
        browser(backend).read(tenant, nodeId, deadline),
        Left(GraphNodeReadIssue.InvalidData),
        key
      )
    }
  }

  test("preserves a supplementary character in a label and an escaped provenance record id") {
    val supplementary = Character.toString(0x1f600)
    val sourceRecordId = "conf/kdd/SmithJ19"
    val label = "Jane " + supplementary
    val entry = row(fields =
      properties ++ Map(
        "sourceRecordIds" -> Document.fromString(
          "[\"" + sourceRecordId + "\\" + "uD83D\\" + "uDE00\"]"
        ),
        "displayName" -> Document.fromString(label)
      )
    )
    val backend = Backend(Document.fromList(Vector(entry).asJava))
    val result = browser(backend).read(tenant, nodeId, deadline)
    assertEquals(
      result.map(_.map(node => (node.label, node.provenance.sourceRecordIds))),
      Right(Some((label, Vector(sourceRecordId + supplementary))))
    )
  }

  test("rejects a work id with an unpaired surrogate before invoking Neptune") {
    val backend = Backend()
    val malformedId = "work:dblp:conf/kdd/SmithJ19" + 0xd800.toChar
    assertEquals(
      browser(backend).read(tenant, malformedId, deadline),
      Left(GraphNodeReadIssue.InvalidRequest)
    )
    assertEquals(backend.requests.size, 0)
  }

  test("caps the dependency budget and rejects a response received beyond it") {
    var time = now
    val movingClock = new Clock:
      def getZone(): ZoneId = ZoneOffset.UTC
      override def withZone(zone: ZoneId): Clock = Clock.fixed(time, zone)
      def instant(): Instant = time
    val backend = Backend(duringRead = () => time = now.plusMillis(5001))
    val reader = NeptuneGraphBrowser(backend, Map(tenant -> runId), movingClock)
    assertEquals(
      reader.read(tenant, nodeId, now.plusSeconds(30)),
      Left(GraphNodeReadIssue.DeadlineExceeded)
    )
    val request = backend.requests.head
    assert(request.openCypherQuery().startsWith("USING QUERY:TIMEOUTMILLISECONDS 5000\n"))
    assertEquals(
      request.overrideConfiguration().get().apiCallTimeout().get(),
      Duration.ofSeconds(5)
    )
  }
