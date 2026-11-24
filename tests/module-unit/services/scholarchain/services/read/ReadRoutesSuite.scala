package scholarchain.services.read

import java.net.{InetSocketAddress, URI}
import java.net.http.{HttpClient, HttpRequest as WireRequest, HttpResponse as WireResponse}
import java.nio.charset.StandardCharsets.UTF_8
import java.time.{Clock, Duration, Instant, ZoneId, ZoneOffset}
import java.util.concurrent.{CompletableFuture, CountDownLatch, TimeUnit, TimeoutException}
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import munit.FunSuite
import scala.collection.mutable
import scala.util.Using
import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.services.http.*
import scholarchain.services.query.*
import scholarchain.services.runtime.{ServiceComponent, ServiceRuntime, ServiceRuntimeSettings}
import scholarchain.storage.dynamodb.{DynamoPort, DynamoStore, StoredItem, Table, TableKey}

class ReadRoutesSuite extends FunSuite:
  private val provenance = Provenance(
    SourceType.Dblp,
    Vector("conf/test/Work"),
    Some("snapshot:dblp:2026-08-01"),
    s"run:${"1" * 32}",
    Some("fixture-v1"),
    None
  )
  private val researcher = s"researcher:sc1:${"1" * 32}"
  private val source = "https://dblp.org/rec/conf/test/Work"
  private val evidenceId = StableIds.evidenceId(EvidenceType.Publication, None, source, None, None)
  private val evidence = EvidenceItem(
    evidenceId,
    EvidenceType.Publication,
    None,
    Vector(researcher),
    source,
    None,
    None,
    0.8,
    Some("A supporting publication."),
    provenance
  )
  private val calls = new AtomicInteger()

  private class MemoryDynamo extends DynamoPort:
    private val rows = mutable.Map.empty[TableKey, StoredItem]
    def get(key: TableKey) = synchronized(rows.get(key))
    def putIfAbsent(item: StoredItem) = synchronized {
      if rows.contains(item.key) then false
      else
        rows(item.key) = item
        true
    }
    def putIfRevision(item: StoredItem, expected: Long) = synchronized {
      if rows.get(item.key).exists(_.revision == expected) then
        rows(item.key) = item
        true
      else false
    }

  private def execution(input: QueryExecutionInput): Either[ApiError, AuditedQueryResult] =
    calls.incrementAndGet()
    val claim = AnswerClaim(
      s"claim:${"1" * 32}",
      "A grounded claim.",
      Vector(evidenceId),
      VerificationStatus.Verified,
      None,
      provenance
    )
    val answer = AnswerResponse(
      input.queryId,
      "A grounded answer.",
      Vector(claim),
      Vector(evidenceId),
      false,
      None,
      provenance
    )
    val bundle = EvidenceBundle(
      StableIds.evidenceBundleId(input.queryId, Seq(evidenceId)),
      input.queryId,
      Vector(evidence),
      provenance
    )
    val plan = QueryPlan(
      input.queryId,
      "Who collaborated?",
      Vector(QueryOperation.DirectCoauthors),
      Vector(researcher),
      None,
      None,
      None,
      Map("internalInstruction" -> "PRIVATE_INTERNAL_TEST_MARKER"),
      provenance
    )
    Right(
      AuditedQueryResult(
        QueryExecutionResult(answer),
        bundle,
        QueryAudit(plan, Vector(AuditStage("GRAPH", 4L, 1, 2)))
      )
    )

  private object EmptyFixtureGraph extends GraphReader:
    def node(id: String, context: GraphReadContext) = Right(None)
    def neighbors(request: GraphNeighborhood, context: GraphReadContext) = Right(None)

  private val auth = new Authorization:
    val challenge = "Test"
    def authorize(credentials: String, route: RouteAccess) = credentials match
      case "Test owner"  => Right(Caller("alice", "course"))
      case "Test other"  => Right(Caller("bob", "course"))
      case "Test tenant" => Right(Caller("alice", "other"))
      case "Test denied" => Left(ApiError.Forbidden)
      case _             => Left(ApiError.Unauthorized)

  private class Fixture(
      reader: GraphReader = EmptyFixtureGraph,
      store: DynamoStore = new DynamoStore(new MemoryDynamo),
      execute: AuditedQueryExecution = input => execution(input),
      settings: ServiceRuntimeSettings = ServiceRuntimeSettings()
  ) extends AutoCloseable:
    val app = ServiceRuntime.application(
      execute,
      store,
      reader,
      auth,
      Operations(() => true),
      Array.fill[Byte](32)(7),
      settings
    )
    def close() = app.close()

    def get(path: String, owner: String = "owner", params: Option[String] = None) =
      call(path, "GET", owner, params)

    def post(
        key: String,
        owner: String = "owner",
        body: String = """{"question":"Who collaborated?"}"""
    ) =
      call("/v1/query", "POST", owner, None, Some(key), body)

    private def call(
        path: String,
        method: String,
        owner: String,
        params: Option[String],
        key: Option[String] = None,
        body: String = ""
    ) =
      val headers = Map("Authorization" -> Vector(s"Test $owner")) ++ key.map(value =>
        "Idempotency-Key" -> Vector(value)
      ) ++ Option.when(method == "POST")("Content-Type" -> Vector("application/json"))
      app.dispatcher.dispatch(
        HttpRequest(
          method,
          path,
          params,
          headers,
          _ => Right(body.getBytes(UTF_8))
        )
      )

  private def json(response: HttpResponse) = ujson.read(response.body)

  private def error(response: HttpResponse, status: Int, code: String): Unit =
    assertEquals(response.status, status, new String(response.body, UTF_8))
    assertEquals(json(response)("error").str, code)
    assertEquals(json(response)("requestId").str, response.headers("X-Request-Id"))
    assertEquals(json(response)("traceId").str, response.headers("X-Trace-Id"))

  test("a completed citation survives restart and reads require the scoped caller") {
    val store = new DynamoStore(new MemoryDynamo)
    val count = calls.get()
    val query = Using.resource(new Fixture(store = store)) { fixture =>
      val first = fixture.post("same-query")
      assertEquals(first.status, 200, new String(first.body, UTF_8))
      assertEquals(json(fixture.post("same-query")), json(first))
      json(first)("queryId").str
    }
    assertEquals(calls.get(), count + 1)
    Using.resource(new Fixture(store = store)) { fixture =>
      val direct = fixture.get(s"/v1/evidence/$evidenceId")
      assertEquals(direct.status, 200)
      assertEquals(json(direct)("evidenceId").str, evidenceId)
      assertEquals(json(direct)("sourceRecordId").str, "conf/test/Work")
      assertEquals(json(direct)("snapshot").str, "2026-08-01")
      assertEquals(json(direct)("sourceUri").str, source)
      val bundle = fixture.get(s"/v1/queries/$query/evidence")
      assertEquals(bundle.status, 200)
      assertEquals(json(bundle)("items").arr.map(_("evidenceId").str).toVector, Vector(evidenceId))
      error(fixture.get(s"/v1/evidence/$evidenceId", "other"), 404, "NOT_FOUND")
      error(fixture.get(s"/v1/queries/$query/evidence", "tenant"), 404, "NOT_FOUND")
      error(fixture.get(s"/v1/explain/$query", "missing"), 401, "UNAUTHORIZED")
      error(fixture.get(s"/v1/explain/$query", "denied"), 403, "FORBIDDEN")
      val explain = fixture.get(s"/v1/explain/$query")
      assertEquals(explain.status, 200)
      assertEquals(json(explain)("plan")("operations")(0).str, "DIRECT_COAUTHORS")
      assertEquals(json(explain)("stagesExecuted")(0)("cacheHits").num, 2.0)
      assertEquals(json(explain)("stagesExecuted")(0)("latencyMs"), ujson.Num(4))
      assertEquals(
        json(explain)("counters"),
        ujson.Obj("latencyMs" -> 4, "retries" -> 1, "cacheHits" -> 2)
      )
      assertEquals(json(explain)("verificationStatus")(0)("status").str, "VERIFIED")
      assert(!new String(explain.body, UTF_8).contains("PRIVATE_INTERNAL_TEST_MARKER"))
    }
  }

  test("scoped queries retain separate evidence versions and ambiguous writes replay") {
    val lostReplies = new AtomicInteger()
    val port = new MemoryDynamo:
      override def putIfAbsent(item: StoredItem): Boolean =
        val written = super.putIfAbsent(item)
        if item.key.table == Table.EvidenceBundle && written then
          lostReplies.incrementAndGet()
          throw new TimeoutException("lost response after storage committed")
        written
    val executions = new AtomicInteger()
    val engine: AuditedQueryExecution = input =>
      execution(input).map { result =>
        val score = executions.incrementAndGet() / 10.0
        result.copy(evidence = result.evidence.copy(items = Vector(evidence.copy(score = score))))
      }
    Using.resource(new Fixture(store = new DynamoStore(port), execute = engine)) { fixture =>
      val first = json(fixture.post("first"))("queryId").str
      val second = json(fixture.post("second"))("queryId").str
      val other = json(fixture.post("first", "other"))("queryId").str
      assertNotEquals(first, second)
      assertNotEquals(first, other)
      assertEquals(lostReplies.get(), 5)
      assertEquals(json(fixture.get(s"/v1/queries/$first/evidence"))("items")(0)("score").num, 0.1)
      assertEquals(json(fixture.get(s"/v1/queries/$second/evidence"))("items")(0)("score").num, 0.2)
      assertEquals(json(fixture.get(s"/v1/evidence/$evidenceId"))("score").num, 0.1)
      assertEquals(json(fixture.get(s"/v1/evidence/$evidenceId", "other"))("score").num, 0.3)
      error(fixture.get(s"/v1/explain/$first", "other"), 404, "NOT_FOUND")
    }
  }

  test("an answer citing evidence outside its bundle is never published") {
    val engine: AuditedQueryExecution = input =>
      execution(input).map { result =>
        result.copy(evidence =
          result.evidence.copy(
            bundleId = StableIds.evidenceBundleId(input.queryId, Seq.empty),
            items = Vector.empty
          )
        )
      }
    Using.resource(new Fixture(execute = engine)) { fixture =>
      error(fixture.post("missing-citation"), 502, "DOWNSTREAM_FAILURE")
      error(fixture.get(s"/v1/evidence/$evidenceId"), 404, "NOT_FOUND")
    }
  }

  test("a failed partially staged query stays invisible and cannot own a later citation") {
    val secondSource = "https://dblp.org/rec/conf/test/Second"
    val secondId = StableIds.evidenceId(EvidenceType.Publication, None, secondSource, None, None)
    val firstQuery = new AtomicReference[String]()
    val port = new MemoryDynamo:
      override def putIfAbsent(item: StoredItem): Boolean =
        if item.key.table == Table.EvidenceBundle && item.key.partition.endsWith(secondId) then
          throw new IllegalStateException("failed staging the second citation")
        super.putIfAbsent(item)
    val engine: AuditedQueryExecution = input =>
      execution(input).map { output =>
        val items = if firstQuery.compareAndSet(null, input.queryId) then
          Vector(evidence, evidence.copy(evidenceId = secondId, sourceUri = secondSource))
        else Vector(evidence.copy(score = 0.25))
        output.copy(evidence =
          output.evidence.copy(
            bundleId = StableIds.evidenceBundleId(input.queryId, items.map(_.evidenceId)),
            items = items
          )
        )
      }
    Using.resource(new Fixture(store = new DynamoStore(port), execute = engine)) { fixture =>
      error(fixture.post("partial"), 502, "DOWNSTREAM_FAILURE")
      val failed = firstQuery.get()
      error(fixture.get(s"/v1/queries/$failed/evidence"), 404, "NOT_FOUND")
      error(fixture.get(s"/v1/explain/$failed"), 404, "NOT_FOUND")
      error(fixture.get(s"/v1/evidence/$evidenceId"), 404, "NOT_FOUND")
      val completed = fixture.post("complete")
      assertEquals(completed.status, 200, new String(completed.body, UTF_8))
      val resolved = fixture.get(s"/v1/evidence/$evidenceId")
      assertEquals(resolved.status, 200)
      assertEquals(json(resolved)("score").num, 0.25)
      error(fixture.get(s"/v1/explain/$failed"), 404, "NOT_FOUND")
    }
  }

  test("a graph URI is preserved as an evidence source pointer") {
    val uri = "graph://fixture/conf/fixture/ValdesM21"
    val id = StableIds.evidenceId(EvidenceType.Publication, None, uri, None, None)
    val engine: AuditedQueryExecution = input =>
      execution(input).map { output =>
        val answer = output.result.answer
        output.copy(
          result = output.result.copy(answer =
            answer.copy(
              evidenceIds = Vector(id),
              claims = answer.claims.map(_.copy(evidenceIds = Vector(id)))
            )
          ),
          evidence = output.evidence.copy(
            bundleId = StableIds.evidenceBundleId(input.queryId, Seq(id)),
            items = Vector(evidence.copy(evidenceId = id, sourceUri = uri))
          )
        )
      }
    Using.resource(new Fixture(execute = engine)) { fixture =>
      val reply = fixture.post("graph-source")
      assertEquals(reply.status, 200, new String(reply.body, UTF_8))
      assertEquals(json(fixture.get(s"/v1/evidence/$id"))("sourceUri").str, uri)
    }
  }

  test(
    "a concurrent completed citation becomes canonical while an earlier query is still pending"
  ) {
    val secondSource = "https://dblp.org/rec/conf/test/Concurrent"
    val secondId = StableIds.evidenceId(EvidenceType.Publication, None, secondSource, None, None)
    val firstStaged = new CountDownLatch(1)
    val releaseFirst = new CountDownLatch(1)
    val first = new AtomicReference[String]()
    val port = new MemoryDynamo:
      override def putIfAbsent(item: StoredItem): Boolean =
        if item.key.table == Table.EvidenceBundle && item.key.partition.endsWith(secondId) then
          firstStaged.countDown()
          if !releaseFirst.await(5, TimeUnit.SECONDS) then throw new TimeoutException()
        super.putIfAbsent(item)
    val engine: AuditedQueryExecution = input =>
      execution(input).map { output =>
        val items = if first.compareAndSet(null, input.queryId) then
          Vector(evidence, evidence.copy(evidenceId = secondId, sourceUri = secondSource))
        else Vector(evidence.copy(score = 0.25))
        output.copy(evidence =
          output.evidence.copy(
            bundleId = StableIds.evidenceBundleId(input.queryId, items.map(_.evidenceId)),
            items = items
          )
        )
      }
    val settings = ServiceRuntimeSettings(readTimeoutMs = 5000)
    Using.resource(
      new Fixture(store = new DynamoStore(port), execute = engine, settings = settings)
    ) { fixture =>
      val pending = CompletableFuture.supplyAsync(() => fixture.post("pending-among-peers"))
      try
        assert(firstStaged.await(3, TimeUnit.SECONDS))
        error(fixture.get(s"/v1/evidence/$evidenceId"), 404, "NOT_FOUND")
        val complete = fixture.post("winner")
        assertEquals(complete.status, 200, new String(complete.body, UTF_8))
        assertEquals(json(fixture.get(s"/v1/evidence/$evidenceId"))("score").num, 0.25)
      finally releaseFirst.countDown()
      val completedFirst = pending.get(5, TimeUnit.SECONDS)
      assertEquals(completedFirst.status, 200, new String(completedFirst.body, UTF_8))
      val firstBundle = json(fixture.get(s"/v1/queries/${first.get()}/evidence"))
      assertEquals(firstBundle("items")(0)("score").num, 0.8)
      assertEquals(json(fixture.get(s"/v1/evidence/$evidenceId"))("score").num, 0.25)
    }
  }

  test("explain includes executed limits and windows with private keys omitted") {
    val engine: AuditedQueryExecution = input =>
      execution(input).map { output =>
        val audit = output.audit
        output.copy(audit =
          audit.copy(
            plan = audit.plan.copy(
              windowStartYear = Some(2021),
              windowEndYear = Some(2023),
              parameters = audit.plan.parameters.updated("graphLimit", "4")
            ),
            metadataFilters = Map(
              "windowStartYear" -> "2021",
              "windowEndYear" -> "2023",
              "modelReasoning" -> "private"
            )
          )
        )
      }
    Using.resource(new Fixture(execute = engine)) { fixture =>
      val id = json(fixture.post("executed-controls"))("queryId").str
      val explanation = json(fixture.get(s"/v1/explain/$id"))
      assertEquals(explanation("plan")("parameters").obj.get("graphLimit"), Some(ujson.Str("4")))
      assertEquals(explanation("plan")("windowStartYear").num, 2021.0)
      assertEquals(explanation("plan")("windowEndYear").num, 2023.0)
      assertEquals(
        explanation("metadataFilters").obj.get("windowStartYear"),
        Some(ujson.Str("2021"))
      )
      assertEquals(explanation("metadataFilters").obj.get("windowEndYear"), Some(ujson.Str("2023")))
      assert(!explanation("plan")("parameters").obj.contains("internalInstruction"))
      assert(!explanation("metadataFilters").obj.contains("modelReasoning"))
    }
  }

  private def executionWithSelectors(parameters: Map[String, String]): AuditedQueryExecution =
    input =>
      execution(input).map { output =>
        val plan = output.audit.plan
        output.copy(audit =
          output.audit.copy(plan =
            plan.copy(
              question = input.request.question,
              parameters = plan.parameters ++ parameters
            )
          )
        )
      }

  test("explain reports the institution selected by the executed natural language plan") {
    val engine = executionWithSelectors(Map("institutions" -> """["EPFL"]"""))
    Using.resource(new Fixture(execute = engine)) { fixture =>
      val query = fixture.post(
        "natural-institution",
        body = """{"question":"Show the strongest bridges at EPFL"}"""
      )
      assertEquals(query.status, 200)
      val explanation = fixture.get(s"/v1/explain/${json(query)("queryId").str}")
      assertEquals(explanation.status, 200)
      val document = json(explanation)
      assertEquals(document("metadataFilters")("institutions"), ujson.Arr("EPFL"))
      assertEquals(document("plan")("parameters")("institutions").str, """["EPFL"]""")
      assert(!document("plan")("parameters").obj.contains("internalInstruction"))
    }
  }

  test("explain keeps an empty effective selector and falls back only for absent selectors") {
    val engine = executionWithSelectors(Map("topics" -> "[]", "venues" -> """["SIGMOD"]"""))
    Using.resource(new Fixture(execute = engine)) { fixture =>
      val query = fixture.post(
        "effective-selectors",
        body =
          """{"question":"Who collaborated?","constraints":{"topics":["Databases"],"institutions":["EPFL"],"venues":["VLDB"]}}"""
      )
      assertEquals(query.status, 200)
      val explanation = fixture.get(s"/v1/explain/${json(query)("queryId").str}")
      assertEquals(explanation.status, 200)
      val document = json(explanation)
      val parameters = document("plan")("parameters").obj
      assertEquals(parameters("topics").str, "[]")
      assertEquals(parameters("venues").str, """["SIGMOD"]""")
      assert(!parameters.contains("institutions"))
      val filters = document("metadataFilters")
      assertEquals(filters("topics"), ujson.Arr())
      assertEquals(filters("institutions"), ujson.Arr("EPFL"))
      assertEquals(filters("venues"), ujson.Arr("SIGMOD"))
    }
  }

  test("malformed effective selectors fail publication with a typed error") {
    val malformed = Vector(
      """["EPFL",17]""",
      "null",
      "[null]",
      """[["EPFL"]]""",
      ujson.write(ujson.Arr.from(Vector.tabulate(17)(index => s"Institution $index")))
    )
    malformed.foreach { value =>
      val engine = executionWithSelectors(Map("institutions" -> value))
      Using.resource(new Fixture(execute = engine)) { fixture =>
        error(fixture.post("malformed-selectors"), 502, "DOWNSTREAM_FAILURE")
      }
    }
  }

  test(
    "graph pagination validates direction, depth, types and cursor scope before calling the port"
  ) {
    val reads = new AtomicInteger()
    val reader = new GraphReader:
      def node(id: String, context: GraphReadContext) =
        Right(Some(GraphNode(id, NodeClass.Researcher, "Example Author", Map.empty, provenance)))
      def neighbors(request: GraphNeighborhood, context: GraphReadContext) =
        reads.incrementAndGet()
        Right(Some(GraphPage(Vector.empty, Option.when(request.cursor.isEmpty)("backend-key"))))
    Using.resource(new Fixture(reader = reader)) { fixture =>
      val node = s"/v1/graph/nodes/$researcher"
      val path = s"$node/neighbors"
      assertEquals(json(fixture.get(node))("label").str, "Example Author")
      Vector("depth=4", "limit=201", "direction=any", "edgeTypes=RESOLVES_TO", "depth=1&depth=2")
        .foreach(value => error(fixture.get(path, params = Some(value)), 400, "INVALID_REQUEST"))
      assertEquals(reads.get(), 0)
      val response = fixture.get(path, params = Some("depth=2&limit=4&edgeTypes=AUTHORED"))
      assertEquals(response.status, 200)
      val cursor = json(response)("nextCursor").str
      assert(!cursor.contains("backend-key"))
      val follow = s"depth=2&limit=4&edgeTypes=AUTHORED&cursor=$cursor"
      error(fixture.get(path, "other", Some(follow)), 400, "INVALID_REQUEST")
      error(
        fixture.get(path, params = Some(s"depth=3&limit=4&edgeTypes=AUTHORED&cursor=$cursor")),
        400,
        "INVALID_REQUEST"
      )
      error(fixture.get(path, params = Some(s"$follow!")), 400, "INVALID_REQUEST")
      assertEquals(reads.get(), 1)
      val page2 = fixture.get(path, params = Some(follow))
      assertEquals(page2.status, 200)
      assertEquals(json(page2)("nextCursor"), ujson.Null)
      assertEquals(reads.get(), 2)
    }
  }

  test("graph dependency timeouts and failures expose typed traceable responses") {
    val reader = new GraphReader:
      def node(id: String, context: GraphReadContext) = throw new TimeoutException("private")
      def neighbors(request: GraphNeighborhood, context: GraphReadContext) =
        throw new IllegalStateException("private")
    Using.resource(new Fixture(reader = reader)) { fixture =>
      val path = s"/v1/graph/nodes/$researcher"
      error(fixture.get(path), 504, "TIMEOUT")
      error(fixture.get(s"$path/neighbors"), 502, "DOWNSTREAM_FAILURE")
    }
  }

  test("repeated graph dependency failures open the circuit and a later probe recovers") {
    val attempts = new AtomicInteger()
    val now = new AtomicReference(Instant.parse("2026-11-23T00:00:00Z"))
    val clock = new Clock:
      def getZone(): ZoneId = ZoneOffset.UTC
      override def withZone(zone: ZoneId): Clock = Clock.fixed(now.get(), zone)
      def instant(): Instant = now.get()
    val graphNode = GraphNode(researcher, NodeClass.Researcher, "Example", Map.empty, provenance)
    val reader = new GraphReader:
      def node(id: String, context: GraphReadContext) =
        if attempts.incrementAndGet() <= 3 then Left(ApiError.DownstreamFailure)
        else Right(Some(graphNode))
      def neighbors(request: GraphNeighborhood, context: GraphReadContext) = Right(None)
    Using.resource(new ReadExecutor(1, 1, "test-graph-circuit")) { executor =>
      val routes = new GraphReadService(reader, executor, Array.fill[Byte](32)(7), 1000, clock)
      val context = RequestContext(Caller("alice", "course"), "request", "trace")
      (1 to 3).foreach(_ =>
        assertEquals(routes.node(researcher, context), Left(ApiError.DownstreamFailure))
      )
      assertEquals(routes.node(researcher, context), Left(ApiError.Unavailable))
      assertEquals(attempts.get(), 3)
      now.set(now.get().plusSeconds(31))
      assertEquals(routes.node(researcher, context).toOption.map(_("nodeId").str), Some(researcher))
      assertEquals(routes.node(researcher, context).toOption.map(_("label").str), Some("Example"))
      assertEquals(attempts.get(), 5)
    }
  }

  test("graph validates returned path membership, direction and limit") {
    val work =
      GraphNode("work:dblp:conf/test/Work", NodeClass.Work, "Example Work", Map.empty, provenance)
    val edge = GraphEdge(
      StableIds.graphEdgeId(
        EdgeClass.Authored,
        researcher,
        work.nodeId,
        "fixture-v1",
        provenance.sourceRecordIds
      ),
      researcher,
      EdgeClass.Authored,
      work.nodeId,
      Map.empty,
      provenance
    )
    val row = GraphNeighbor(work, Vector(edge))
    val reader = new GraphReader:
      def node(id: String, context: GraphReadContext) = Right(None)
      def neighbors(request: GraphNeighborhood, context: GraphReadContext) =
        Right(Some(GraphPage(if request.limit == 1 then Vector(row, row) else Vector(row))))
    Using.resource(new Fixture(reader = reader)) { fixture =>
      val path = s"/v1/graph/nodes/$researcher/neighbors"
      val result = fixture.get(path, params = Some("direction=out&edgeTypes=AUTHORED"))
      assertEquals(result.status, 200, new String(result.body, UTF_8))
      assertEquals(json(result)("neighbors")(0)("node")("nodeId").str, "work:dblp:conf/test/Work")
      assertEquals(json(result)("neighbors")(0)("path")(0)("edgeType").str, "AUTHORED")
      error(fixture.get(path, params = Some("limit=1")), 502, "DOWNSTREAM_FAILURE")
      error(fixture.get(path, params = Some("direction=in")), 502, "DOWNSTREAM_FAILURE")
      error(fixture.get(path, params = Some("edgeTypes=HAS_TOPIC")), 502, "DOWNSTREAM_FAILURE")
    }
  }

  test("loopback composition serves query and evidence across separate route groups") {
    val store = new DynamoStore(new MemoryDynamo)
    val cursorKey = Array.fill[Byte](32)(7)
    val bind = new InetSocketAddress("127.0.0.1", 0)
    val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()
    def request(server: ServiceRuntime, path: String) =
      WireRequest
        .newBuilder(URI.create(s"http://127.0.0.1:${server.address.getPort}$path"))
        .header("Authorization", "Test owner")
        .timeout(Duration.ofSeconds(5))
    def send(request: WireRequest) = client.send(request, WireResponse.BodyHandlers.ofString())

    val query = Using.resource(
      ServiceRuntime.start(
        bind,
        input => execution(input),
        store,
        EmptyFixtureGraph,
        auth,
        Operations(() => true),
        cursorKey,
        ServiceRuntimeSettings(components = Set(ServiceComponent.Queries))
      )
    ) { server =>
      val response = send(
        request(server, "/v1/query")
          .header("Content-Type", "application/json")
          .header("Idempotency-Key", "loopback")
          .POST(WireRequest.BodyPublishers.ofString("""{"question":"Who collaborated?"}"""))
          .build()
      )
      assertEquals(response.statusCode(), 200, response.body())
      val answer = ujson.read(response.body())
      assertEquals(answer("claims")(0)("evidenceIds")(0).str, evidenceId)
      val url = answer("links")("evidence").str
      assertEquals(send(request(server, url).GET().build()).statusCode(), 404)
      url
    }
    Using.resource(
      ServiceRuntime.start(
        bind,
        _ => fail("the read replica must not execute queries"),
        store,
        EmptyFixtureGraph,
        auth,
        Operations(() => false),
        cursorKey,
        ServiceRuntimeSettings(components = Set(ServiceComponent.EvidenceAndExplain))
      )
    ) { server =>
      val evidence = send(request(server, query).GET().build())
      assertEquals(evidence.statusCode(), 200, evidence.body())
      assertEquals(ujson.read(evidence.body())("items")(0)("evidenceId").str, evidenceId)
      assertEquals(send(request(server, "/healthz").GET().build()).statusCode(), 200)
      assertEquals(send(request(server, "/readyz").GET().build()).statusCode(), 503)
    }
  }
