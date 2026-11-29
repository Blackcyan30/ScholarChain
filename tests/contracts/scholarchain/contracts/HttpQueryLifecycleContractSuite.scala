package scholarchain.contracts

import java.net.{InetSocketAddress, URI, URLEncoder}
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets.UTF_8
import java.time.{Duration, Instant}
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

import munit.FunSuite
import scholarchain.contracts.HttpQueryLifecycleFixture.*
import scholarchain.services.http.{ApiError, Operations}
import scholarchain.services.query.QuerySettings
import scholarchain.services.read.GraphDirection
import scholarchain.services.runtime.{ServiceRuntime, ServiceRuntimeSettings}
import scholarchain.storage.dynamodb.DynamoStore

final class HttpQueryLifecycleContractSuite extends FunSuite {
  private val example = ujson.read(ContractSupport.resourceText("http-query-lifecycle-v1.json"))
  private val defaultBody = ujson.write(example("request"))
  private val asyncBody = {
    val request = ujson.read(defaultBody)
    request("mode") = "asynchronous"
    ujson.write(request)
  }
  private val client = HttpClient
    .newBuilder()
    .version(HttpClient.Version.HTTP_1_1)
    .connectTimeout(Duration.ofSeconds(2))
    .build()

  private final case class Reply(
      status: Int,
      json: ujson.Value,
      headers: java.net.http.HttpHeaders
  ) {
    def header(name: String): String = headers.firstValue(name).orElse("")
  }

  private final class Api(port: Int) {
    def send(
        path: String,
        body: Option[String] = None,
        credential: Option[String] = Some(ownerCredential),
        key: Option[String] = None,
        headers: Vector[(String, String)] = Vector.empty
    ): Reply = {
      val request = HttpRequest
        .newBuilder(URI.create(s"http://127.0.0.1:$port$path"))
        .timeout(Duration.ofSeconds(4))
      credential.foreach(request.header("Authorization", _))
      key.foreach(request.header("Idempotency-Key", _))
      headers.foreach { case (name, value) => request.header(name, value) }
      body match {
        case Some(text) =>
          request
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(text, UTF_8))
        case None => request.GET()
      }
      val response = client.send(request.build(), HttpResponse.BodyHandlers.ofString(UTF_8))
      assert(
        response.headers().firstValue("Content-Type").orElse("").startsWith("application/json"),
        s"HTTP ${response.statusCode()} from $path returned ${response.headers()}"
      )
      Reply(response.statusCode(), ujson.read(response.body()), response.headers())
    }

    def submit(
        body: String = defaultBody,
        key: Option[String] = None,
        credential: Option[String] = Some(ownerCredential)
    ): Reply =
      send("/v1/query", Some(body), credential, key)
  }

  private def withServer(
      execution: FixtureExecution = new FixtureExecution(),
      store: MemoryDynamo = new MemoryDynamo,
      graph: FixtureGraph = new FixtureGraph,
      ready: () => Boolean = () => true,
      settings: ServiceRuntimeSettings = ServiceRuntimeSettings()
  )(test: Api => Unit): Unit = {
    val runtime = ServiceRuntime.start(
      new InetSocketAddress("127.0.0.1", 0),
      execution,
      new DynamoStore(store),
      graph,
      auth,
      Operations(ready),
      Array.tabulate[Byte](32)(_.toByte),
      settings
    )
    try test(new Api(runtime.address.getPort))
    finally runtime.close()
  }

  private def jsonStatus(reply: Reply, status: Int): ujson.Value = {
    assertEquals(reply.status, status, reply.json.toString)
    assert(reply.header("X-Request-Id").nonEmpty, reply.json.toString)
    assert(reply.header("X-Trace-Id").nonEmpty, reply.json.toString)
    reply.json
  }

  private def typedError(
      reply: Reply,
      status: Int,
      code: String,
      retryable: Boolean
  ): ujson.Value = {
    val json = jsonStatus(reply, status)
    assertEquals(json("error").str, code)
    assertEquals(json("requestId").str, reply.header("X-Request-Id"))
    assertEquals(json("traceId").str, reply.header("X-Trace-Id"))
    assertEquals(json("retryable").bool, retryable)
    assert(json("message").str.nonEmpty)
    assert(!json.toString.contains("-canary"))
    json
  }

  private def assertFields(actual: ujson.Value, expected: ujson.Value): Unit =
    expected.obj.foreach { case (name, value) => assertEquals(actual(name), value, name) }

  private def claims(answer: ujson.Value): Vector[ujson.Value] =
    answer("claims").arr.toVector

  private def assertAnswer(answer: ujson.Value): Unit = {
    val frozen = example("answerExample")
    assertEquals(answer("answer")("summary"), frozen("summary"))
    val actualClaims = claims(answer)
    val expectedByText = frozen("claims").arr.map(claim => claim("text").str -> claim).toMap
    assertEquals(actualClaims.size, expectedByText.size)
    assertEquals(actualClaims.map(_("text").str).toSet, expectedByText.keySet)
    assertEquals(actualClaims.map(_("claimId").str).distinct.size, actualClaims.size)
    actualClaims.foreach(claim => assertFields(claim, expectedByText(claim("text").str)))
  }

  private def awaitTerminal(api: Api, url: String): ujson.Value = {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    var status = jsonStatus(api.send(url), 200)
    while (Set("QUEUED", "RUNNING")(status("state").str) && System.nanoTime() < deadline) {
      Thread.sleep(20)
      status = jsonStatus(api.send(url), 200)
    }
    assert(Set("SUCCEEDED", "FAILED")(status("state").str), status.toString)
    status
  }

  test("v1 synchronous example round-trips and every claim leads to its own frozen evidence") {
    val execution = new FixtureExecution()
    withServer(execution = execution) { api =>
      val answer = jsonStatus(api.submit(), 200)
      assertEquals(answer("mode"), example("answerExample")("mode"))
      assertAnswer(answer)

      val queryId = answer("queryId").str
      assertEquals(answer("links")("evidence").str, s"/v1/queries/$queryId/evidence")
      assertEquals(answer("links")("explain").str, s"/v1/explain/$queryId")
      val bundle = jsonStatus(api.send(answer("links")("evidence").str), 200)
      assertEquals(bundle("queryId").str, queryId)
      val citedIds = claims(answer).flatMap(_("evidenceIds").arr.map(_.str))
      assertEquals(citedIds.distinct.size, 2)
      assertEquals(bundle("items").arr.map(_("evidenceId").str).toSet, citedIds.toSet)

      val expectedEvidence =
        example("evidenceExamples").arr.map(ev => ev("evidenceId").str -> ev).toMap
      for (claim <- claims(answer); citation <- claim("evidenceIds").arr) {
        val evidence = jsonStatus(api.send(s"/v1/evidence/${citation.str}"), 200)
        assertFields(evidence, expectedEvidence(citation.str))
        assertEquals(evidence("provenance")("runId").str, runId)
        assertEquals(evidence("provenance")("sourceType").str, "DBLP")
        assertEquals(evidence("provenance")("snapshotId").str, snapshot)
        assertEquals(evidence("provenance")("schemaVersion").str, "evidence-v1")
      }
      val explain = jsonStatus(api.send(answer("links")("explain").str), 200)
      assertEquals(explain("queryId").str, queryId)
      val plan = explain("plan")
      assertEquals(plan("queryId").str, queryId)
      assertEquals(plan("question"), example("request")("question"))
      assertEquals(plan("windowStartYear"), example("request")("constraints")("yearFrom"))
      assertEquals(plan("windowEndYear"), example("request")("constraints")("yearTo"))
      assertEquals(plan("parameters")("graphLimit").str, "4")
      assertEquals(plan("seedEntityIds").arr.map(_.str).toVector, Vector(leadId))
      assertEquals(
        plan("operations").arr.map(_.str).toVector,
        Vector("RESOLVE_RESEARCHER", "DIRECT_COAUTHORS")
      )
      assertEquals(explain("retrievalModes").arr.map(_.str).toVector, Vector("graph-only"))
      assertEquals(
        explain("stagesExecuted").arr.map(_("name").str).toVector,
        Vector("graph", "verification")
      )
      assertEquals(explain("queryTemplateIds").arr.map(_.str).toVector, Vector(templateId))
      assert(explain("indexes").arr.isEmpty)
      assertEquals(explain("metadataFilters")("windowStartYear").str, "2021")
      assertEquals(explain("metadataFilters")("windowEndYear").str, "2023")
      assertEquals(
        explain("scoreComponents").arr.toVector,
        Vector(
          ujson.Obj("name" -> "graph", "score" -> 1.0, "weight" -> 1.0)
        )
      )
      assertEquals(explain("promptVersions")("answer").str, promptVersion)
      assertEquals(explain("modelVersions")("answer").str, modelVersion)
      assertEquals(explain("evidenceIds").arr.map(_.str).toSet, citedIds.toSet)
      assertEquals(
        explain("counters"),
        ujson.Obj("latencyMs" -> 10, "retries" -> 1, "cacheHits" -> 1)
      )
      val derivation = explain("verificationStatus").arr.map(row => row("claimId").str -> row).toMap
      assertEquals(derivation.keySet, claims(answer).map(_("claimId").str).toSet)
      for (claim <- claims(answer)) {
        val outcome = derivation(claim("claimId").str)
        assertEquals(outcome("status"), claim("verificationStatus"))
        assertEquals(outcome("evidenceIds"), claim("evidenceIds"))
      }
      assertEquals(execution.calls.get(), 1)
    }
  }

  test("async status, result and acceptance replay survive a new loopback server") {
    val gate = new ExecutionGate
    val execution = new FixtureExecution(gate = Some(gate))
    val store = new MemoryDynamo
    val key = Some("fixture-async-replay")
    var accepted: Option[ujson.Value] = None
    var firstResult: Option[ujson.Value] = None
    withServer(execution, store) { api =>
      try {
        val reply = jsonStatus(api.submit(asyncBody, key), 202)
        accepted = Some(reply)
        assertEquals(reply("mode").str, "asynchronous")
        assert(Set("QUEUED", "RUNNING")(reply("status").str), reply.toString)
        val jobId = reply("jobId").str
        val statusUrl = reply("statusUrl").str
        assertEquals(statusUrl, s"/v1/jobs/$jobId")
        val resultUrl = s"$statusUrl/result"
        assert(gate.entered.await(2, TimeUnit.SECONDS), "fixture execution did not start")
        val pending = jsonStatus(api.send(statusUrl), 200)
        assertEquals(pending("state").str, "RUNNING")
        assert(pending("stage").str.trim.nonEmpty, pending.toString)
        assertEquals(pending("queryId"), reply("queryId"))
        typedError(api.send(resultUrl), 409, "INCOMPATIBLE_STATE", retryable = false)
        typedError(
          api.send(statusUrl, credential = Some(otherSubjectCredential)),
          404,
          "NOT_FOUND",
          retryable = false
        )
        assertEquals(jsonStatus(api.submit(asyncBody, key), 202)("jobId").str, jobId)
        gate.release.countDown()

        val terminal = awaitTerminal(api, statusUrl)
        assertEquals(terminal("jobId").str, jobId)
        assertEquals(terminal("state").str, "SUCCEEDED")
        assert(terminal.obj.contains("stage"), terminal.toString)
        assertEquals(terminal("resultUrl").str, resultUrl)
        assertEquals(terminal("error"), ujson.Null)
        assert(
          !Instant
            .parse(terminal("updatedAt").str)
            .isBefore(Instant.parse(terminal("createdAt").str))
        )
        val result = jsonStatus(api.send(resultUrl), 200)
        assertEquals(result("queryId"), reply("queryId"))
        assertAnswer(result)
        firstResult = Some(result)
      } finally gate.release.countDown()
    }
    withServer(execution, store) { api =>
      val reply = accepted.getOrElse(fail("no initial acceptance"))
      val statusUrl = reply("statusUrl").str
      val replay = jsonStatus(api.submit(asyncBody, key), 202)
      assertEquals(replay("statusUrl").str, statusUrl)
      assertEquals(replay("jobId"), reply("jobId"))
      val status = jsonStatus(api.send(statusUrl), 200)
      assertEquals(status("state").str, "SUCCEEDED")
      assert(status.obj.contains("stage"), status.toString)
      assertEquals(Some(jsonStatus(api.send(s"$statusUrl/result"), 200)), firstResult)
      typedError(
        api.send(s"$statusUrl/result", credential = Some(otherTenantCredential)),
        404,
        "NOT_FOUND",
        retryable = false
      )
      assertEquals(execution.calls.get(), 1)
    }
  }

  test("invalid JSON and unsupported request intent use distinct correlated error envelopes") {
    val execution = new FixtureExecution()
    withServer(execution = execution) { api =>
      val malformed = api.send(
        "/v1/query",
        Some("""{"question":"""),
        headers = Vector("X-Request-Id" -> "caller-request-id", "X-Trace-Id" -> "caller-trace-id")
      )
      typedError(malformed, 400, "INVALID_REQUEST", retryable = false)
      assertNotEquals(malformed.header("X-Request-Id"), "caller-request-id")
      assertNotEquals(malformed.header("X-Trace-Id"), "caller-trace-id")
      typedError(api.submit("[]"), 400, "INVALID_REQUEST", retryable = false)
      val unrecognized = ujson.read(defaultBody)
      unrecognized("constraints")("publisher") = "Fixture Press"
      val constraint = api.submit(ujson.write(unrecognized))
      typedError(constraint, 422, "UNSUPPORTED_CONSTRAINT", retryable = false)
      assertNotEquals(constraint.header("X-Request-Id"), malformed.header("X-Request-Id"))
      assertNotEquals(constraint.header("X-Trace-Id"), malformed.header("X-Trace-Id"))
      val unsupported = ujson.read(defaultBody)
      unsupported("retrieval")("mode") = "hybrid"
      typedError(
        api.submit(ujson.write(unsupported)),
        422,
        "UNSUPPORTED_RETRIEVAL_MODE",
        retryable = false
      )
      assertEquals(execution.calls.get(), 0)
    }
  }

  test("private routes authenticate before parsing and redact rejected credentials") {
    val execution = new FixtureExecution()
    withServer(execution = execution) { api =>
      typedError(api.submit("{", credential = None), 401, "UNAUTHORIZED", retryable = false)
      typedError(
        api.send(s"/v1/evidence/$unknownEvidenceId", credential = Some("Test invalid-canary")),
        401,
        "UNAUTHORIZED",
        retryable = false
      )
      typedError(
        api.submit(credential = Some(forbiddenCredential)),
        403,
        "FORBIDDEN",
        retryable = false
      )
      assertEquals(execution.calls.get(), 0)
    }
  }

  test("an uncompleted workflow expires with a durable typed timeout") {
    val gate = new ExecutionGate(honorDeadline = false)
    val execution = new FixtureExecution(gate = Some(gate))
    val settings = ServiceRuntimeSettings(query = QuerySettings(asynchronousDeadlineMs = 1000))
    withServer(execution = execution, settings = settings) { api =>
      try {
        val submission = jsonStatus(api.submit(asyncBody), 202)
        val statusUrl = submission("statusUrl").str
        assert(gate.entered.await(2, TimeUnit.SECONDS), "fixture execution did not start")
        val status = awaitTerminal(api, statusUrl)
        assertEquals(status("state").str, "FAILED")
        assertEquals(status("error")("error").str, "TIMEOUT")
        assertEquals(gate.release.getCount, 1L)
        typedError(api.send(s"$statusUrl/result"), 504, "TIMEOUT", retryable = true)
        assertEquals(execution.calls.get(), 1)
      } finally gate.release.countDown()
    }
  }

  test("a dependency failure returns 502 distinctly from the workflow deadline") {
    val execution = new FixtureExecution(failure = Some(ApiError.DownstreamFailure))
    withServer(execution = execution) { api =>
      typedError(api.submit(), 502, "DOWNSTREAM_FAILURE", retryable = true)
      assertEquals(execution.calls.get(), 1)
    }
  }

  test("idempotency replays the original sync response and scopes keys to tenant and subject") {
    val execution = new FixtureExecution()
    withServer(execution = execution) { api =>
      val key = Some("fixture-sync-replay")
      val first = api.submit(key = key)
      val accepted = jsonStatus(first, 200)
      val replay = api.submit(key = key)
      assertEquals(jsonStatus(replay, 200), accepted)
      assertNotEquals(replay.header("X-Request-Id"), first.header("X-Request-Id"))
      assertEquals(execution.calls.get(), 1)

      val changed = ujson.read(defaultBody)
      changed("question") = "Which other scholars collaborated?"
      typedError(
        api.submit(ujson.write(changed), key),
        409,
        "IDEMPOTENCY_CONFLICT",
        retryable = false
      )
      assertEquals(execution.calls.get(), 1)

      val queryIds = Vector(otherSubjectCredential, otherTenantCredential).map { credential =>
        jsonStatus(api.submit(key = key, credential = Some(credential)), 200)("queryId").str
      }
      assertEquals((accepted("queryId").str +: queryIds).distinct.size, 3)
      assertEquals(execution.calls.get(), 3)
    }
  }

  test("readiness can fail while unauthenticated health reports only liveness") {
    val ready = new AtomicBoolean(false)
    withServer(ready = () => ready.get()) { api =>
      val blocked = api.send("/readyz", credential = None)
      val error = typedError(blocked, 503, "NOT_READY", retryable = true)
      assertEquals(
        error.obj.keySet.toSet,
        Set("error", "message", "retryable", "traceId", "requestId")
      )
      assertEquals(
        jsonStatus(api.send("/healthz", credential = None), 200),
        ujson.Obj("status" -> "ok")
      )
      ready.set(true)
      assertEquals(
        jsonStatus(api.send("/readyz", credential = None), 200),
        ujson.Obj("status" -> "ready")
      )
    }
  }

  test(
    "known evidence and explain URLs give the same public response as unknown IDs to other scopes"
  ) {
    withServer() { api =>
      val answer = jsonStatus(api.submit(), 200)
      val citation = claims(answer).head("evidenceIds").arr.head.str
      val links = answer("links")
      val paths = Vector(
        (s"/v1/evidence/$citation", s"/v1/evidence/$unknownEvidenceId"),
        (links("evidence").str, s"/v1/queries/$unknownQueryId/evidence"),
        (links("explain").str, s"/v1/explain/$unknownQueryId")
      )
      for ((known, unknown) <- paths) {
        jsonStatus(api.send(known), 200)
        typedError(api.send(unknown), 404, "NOT_FOUND", retryable = false)
        for (credential <- Vector(otherSubjectCredential, otherTenantCredential)) {
          val inaccessible = typedError(
            api.send(known, credential = Some(credential)),
            404,
            "NOT_FOUND",
            retryable = false
          )
          val absent = typedError(
            api.send(unknown, credential = Some(credential)),
            404,
            "NOT_FOUND",
            retryable = false
          )
          assertEquals(inaccessible("message"), absent("message"))
        }
      }
    }
  }

  test("graph reads forward caller scope and paginate only within the requested neighborhood") {
    val graph = new FixtureGraph
    withServer(graph = graph) { api =>
      val nodePath = s"/v1/graph/nodes/$leadId"
      val neighbors = s"$nodePath/neighbors"
      val node = jsonStatus(api.send(nodePath), 200)
      assertEquals(node("nodeId").str, leadId)
      assertEquals(node("nodeClass").str, "Researcher")
      assertEquals(node("label").str, "Inés Valdés")
      assertEquals(node("provenance")("runId").str, runId)
      typedError(api.send(s"/v1/graph/nodes/$unknownNodeId"), 404, "NOT_FOUND", retryable = false)
      typedError(
        api.send(nodePath, credential = Some(otherTenantCredential)),
        404,
        "NOT_FOUND",
        retryable = false
      )
      for (invalid <- Vector("depth=4", "limit=201", "direction=sideways", "edgeTypes=UNKNOWN")) {
        typedError(api.send(s"$neighbors?$invalid"), 400, "INVALID_REQUEST", retryable = false)
      }
      assertEquals(graph.pageCalls.size, 0)

      val parameters = "direction=both&depth=1&limit=1&edgeTypes=COAUTHORED_WITH"
      val firstReply = api.send(s"$neighbors?$parameters")
      val first = jsonStatus(firstReply, 200)
      assertEquals(first("nodeId").str, leadId)
      assertEquals(first("depth").num, 1.0)
      assertEquals(first("limit").num, 1.0)
      assertEquals(first("direction").str, "both")
      assertEquals(first("edgeTypes").arr.map(_.str).toVector, Vector("COAUTHORED_WITH"))
      val cursor = first("nextCursor").str
      assert(cursor.nonEmpty)
      assertNotEquals(cursor, backendCursor)
      val cursored = s"$neighbors?$parameters&cursor=${URLEncoder.encode(cursor, UTF_8)}"
      val foreign = api.send(cursored, credential = Some(otherSubjectCredential))
      typedError(foreign, 400, "INVALID_REQUEST", retryable = false)
      assertEquals(graph.pageCalls.size, 1)
      val second = jsonStatus(api.send(cursored), 200)
      assertEquals(second("nextCursor"), ujson.Null)

      for ((page, work) <- Vector(first, second).zip(works)) {
        val entries = page("neighbors").arr.toVector
        assertEquals(entries.size, 1)
        val entry = entries.head
        assertEquals(entry("node")("nodeId").str, work.authorId)
        assertEquals(entry("node")("label").str, work.author)
        val path = entry("path").arr.toVector
        assertEquals(path.size, 1)
        val edge = path.head
        assertEquals(edge("edgeType").str, "COAUTHORED_WITH")
        assertEquals(Set(edge("fromId").str, edge("toId").str), Set(leadId, work.authorId))
        assertEquals(edge("provenance")("runId").str, runId)
      }

      val observed = graph.pageCalls
      assertEquals(observed.map(_._1.cursor), Vector(None, Some(backendCursor)))
      assertEquals(observed.map(_._2.request.caller), Vector(owner, owner))
      assertEquals(observed.head._2.request.traceId, firstReply.header("X-Trace-Id"))
      val request = observed.head._1
      assertEquals(request.nodeId, leadId)
      assertEquals(request.direction, GraphDirection.Both)
      assertEquals(request.depth, 1)
      assertEquals(request.limit, 1)
      assertEquals(request.edgeTypes, Vector(coauthored))
    }
  }
}
