package scholarchain.services.http

import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.{CountDownLatch, TimeUnit, TimeoutException}
import java.util.concurrent.atomic.AtomicInteger
import munit.FunSuite

class ApiDispatcherSuite extends FunSuite:
  private val caller = Caller("reader", "course")
  private val credentials = Map("Authorization" -> Vector("Test fixture-token"))
  private val jsonHeaders = credentials + ("Content-Type" -> Vector("application/json"))

  private def request(
      path: String,
      method: String = "GET",
      headers: Map[String, Vector[String]] = credentials,
      body: String = "",
      query: Option[String] = None
  ): HttpRequest =
    HttpRequest(
      method,
      path,
      query,
      headers,
      limit => {
        val bytes = body.getBytes(UTF_8)
        if bytes.length > limit then Left(ApiError.PayloadTooLarge) else Right(bytes)
      }
    )

  private class Fixture:
    var ready: () => Boolean = () => true
    var metricsEnabled = false
    var submission: (QuerySubmission, RequestContext) => Either[ApiError, ApiSuccess] =
      (_, _) => Right(ApiSuccess.Ok(ujson.Obj("queryId" -> "qry-test")))
    var calls = Vector.empty[(RouteAccess, String, RequestContext)]

    private val auth = new Authorization:
      val challenge = "Test"
      def authorize(value: String, route: RouteAccess): Either[ApiError, Caller] =
        if value == "Test scope-denied" then Left(ApiError.Forbidden)
        else if value == "Test fixture-token" then Right(caller)
        else Left(ApiError.Unauthorized)

    private def fetch(
        route: RouteAccess,
        id: String,
        context: RequestContext
    ): Either[ApiError, ujson.Obj] =
      calls :+= ((route, id, context))
      Right(ujson.Obj("id" -> id))

    def dispatcher(limits: HttpLimits = HttpLimits()): ApiDispatcher =
      new ApiDispatcher(
        new QueryRoutes:
          def submit(request: QuerySubmission, context: RequestContext) =
            submission(request, context)
          def job(id: String, context: RequestContext) = fetch(RouteAccess.Job, id, context)
          def result(id: String, context: RequestContext) =
            fetch(RouteAccess.JobResult, id, context)
        ,
        new EvidenceRoutes:
          def evidence(id: String, context: RequestContext) =
            fetch(RouteAccess.Evidence, id, context)
          def queryEvidence(id: String, context: RequestContext) =
            fetch(RouteAccess.QueryEvidence, id, context)
        ,
        new GraphRoutes:
          def node(id: String, context: RequestContext) = fetch(RouteAccess.GraphNode, id, context)
          def neighbors(
              id: String,
              parameters: Map[String, Vector[String]],
              context: RequestContext
          ) =
            fetch(RouteAccess.GraphNeighbors, id, context).map { result =>
              result("direction") = parameters("direction").head
              result("cursor") = parameters("cursor").head
              result
            }
        ,
        new ExplainRoutes:
          def explain(id: String, context: RequestContext) = fetch(RouteAccess.Explain, id, context)
        ,
        auth,
        Operations(
          () => ready(),
          Option.when(metricsEnabled)(() => Right(ujson.Obj("requestCount" -> 17)))
        ),
        limits
      )

  private def json(response: HttpResponse): ujson.Value =
    ujson.read(new String(response.body, UTF_8))

  private def assertError(response: HttpResponse, error: ApiError): Unit =
    assertEquals(response.status, error.status)
    assertEquals(json(response)("error").str, error.code)
    assertEquals(json(response)("retryable").bool, error.retryable)
    assertEquals(json(response)("traceId").str, response.headers("X-Trace-Id"))
    assertEquals(json(response)("requestId").str, response.headers("X-Request-Id"))
    assert(response.headers("X-Request-Id").nonEmpty)
    assert(response.headers("X-Trace-Id").nonEmpty)

  test("health stays live while readiness reports a typed dependency failure") {
    val fixture = new Fixture
    fixture.ready = () => throw new IllegalStateException("private dependency address")
    val api = fixture.dispatcher()
    val health = api.dispatch(request("/healthz", headers = Map.empty))
    assertEquals(health.status, 200)
    assertEquals(json(health)("status").str, "ok")
    val readiness = api.dispatch(request("/readyz", headers = Map.empty))
    assertError(readiness, ApiError.NotReady)
    assert(!new String(readiness.body, UTF_8).contains("private dependency address"))
    assertNotEquals(health.headers("X-Request-Id"), readiness.headers("X-Request-Id"))
    fixture.ready = () => true
    assertEquals(json(api.dispatch(request("/readyz")))("status").str, "ready")
  }

  test("timed-out readiness interrupts its probe and rejects new work while the slot is busy") {
    val fixture = new Fixture
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val interrupted = new CountDownLatch(1)
    val calls = new AtomicInteger(0)
    fixture.ready = () =>
      calls.incrementAndGet()
      entered.countDown()
      var finished = false
      while !finished do
        try
          release.await()
          finished = true
        catch case _: InterruptedException => interrupted.countDown()
      true
    val api = fixture.dispatcher()
    val readiness = new BoundedReadiness(timeoutMillis = 500)
    try
      assertError(api.dispatch(request("/readyz"), readiness.check), ApiError.NotReady)
      assert(entered.await(2, TimeUnit.SECONDS))
      assert(interrupted.await(2, TimeUnit.SECONDS))
      assertError(api.dispatch(request("/readyz"), readiness.check), ApiError.NotReady)
      assertEquals(calls.get(), 1)
      assertEquals(api.dispatch(request("/healthz"), readiness.check).status, 200)
    finally
      release.countDown()
      readiness.close()
  }

  test("metrics are disabled by default and authorized when enabled") {
    val fixture = new Fixture
    assertError(fixture.dispatcher().dispatch(request("/metrics")), ApiError.NotFound)
    fixture.metricsEnabled = true
    val api = fixture.dispatcher()
    assertError(api.dispatch(request("/metrics", headers = Map.empty)), ApiError.Unauthorized)
    assertEquals(json(api.dispatch(request("/metrics")))("requestCount").num, 17.0)
  }

  test("protected routes deny missing, invalid, duplicate and insufficient credentials") {
    val fixture = new Fixture
    val api = fixture.dispatcher()
    val denied = api.dispatch(request("/v1/jobs/job-test", headers = Map.empty))
    assertError(denied, ApiError.Unauthorized)
    assertEquals(denied.headers("WWW-Authenticate"), "Test")
    for value <- Vector(Vector("Test invalid"), Vector("Test fixture-token", "Test invalid")) do
      assertError(
        api.dispatch(request("/v1/jobs/job-test", headers = Map("Authorization" -> value))),
        ApiError.Unauthorized
      )
    assertError(
      api.dispatch(
        request("/v1/jobs/job-test", headers = Map("Authorization" -> Vector("Test scope-denied")))
      ),
      ApiError.Forbidden
    )
    val unread = request("/v1/query", "POST", Map.empty).copy(body = _ => fail("read before auth"))
    assertError(api.dispatch(unread), ApiError.Unauthorized)
    assertEquals(fixture.calls, Vector.empty)
  }

  test("query receives a strict JSON object, idempotency key, caller and correlation IDs") {
    val fixture = new Fixture
    var seen = Vector.empty[(QuerySubmission, RequestContext)]
    fixture.submission = (input, context) =>
      seen :+= ((input, context))
      Right(ApiSuccess.Accepted(ujson.Obj("jobId" -> "job-test", "mode" -> "asynchronous")))
    val headers = jsonHeaders ++ Map(
      "idempotency-key" -> Vector("abc-123"),
      "X-Request-Id" -> Vector("untrusted-request"),
      "X-Trace-Id" -> Vector("untrusted-trace")
    )
    val input = request("/v1/query", "POST", headers, """{"question":"Coauthors?"}""")
    val api = fixture.dispatcher()
    val first = api.dispatch(input)
    val second = api.dispatch(input)
    assertEquals(first.status, 202)
    assertEquals(json(first)("jobId").str, "job-test")
    assertEquals(seen.map(_._1.idempotencyKey), Vector.fill(2)(Some("abc-123")))
    assertEquals(seen.head._1.document("question").str, "Coauthors?")
    assertEquals(
      seen.head._2,
      RequestContext(caller, first.headers("X-Request-Id"), first.headers("X-Trace-Id"))
    )
    assertNotEquals(first.headers("X-Trace-Id"), "untrusted-trace")
    assertNotEquals(first.headers("X-Request-Id"), "untrusted-request")
    assertNotEquals(first.headers("X-Trace-Id"), second.headers("X-Trace-Id"))
    fixture.submission = (_, _) => Right(ApiSuccess.Ok(ujson.Obj("mode" -> "synchronous")))
    val synchronous = api.dispatch(input)
    assertEquals(synchronous.status, 200)
    assertEquals(json(synchronous)("mode").str, "synchronous")
  }

  test("rejects malformed and ambiguous JSON before query dispatch") {
    val fixture = new Fixture
    fixture.submission = (_, _) => fail("invalid body reached query service")
    val api = fixture.dispatcher(HttpLimits(maxJsonDepth = 2))
    val invalid = Vector(
      "{",
      "[]",
      "null",
      "${not-json}",
      """{"a":1} {}""",
      """{"a":1,"\u0061":2}""",
      """{"a":{"b":{"c":1}}}""",
      """{"a":1e900}""",
      """{"a":"\uD800"}"""
    )
    for body <- invalid do
      assertError(
        api.dispatch(request("/v1/query", "POST", jsonHeaders, body)),
        ApiError.InvalidRequest
      )
    val malformedUtf8 = request("/v1/query", "POST", jsonHeaders)
      .copy(body = _ => Right(Array(0xc0.toByte, 0x80.toByte)))
    assertError(api.dispatch(malformedUtf8), ApiError.InvalidRequest)
  }

  test("bounds input bytes and rejects incompatible media, encodings and framing") {
    val fixture = new Fixture
    fixture.submission = (_, _) => fail("invalid body reached query service")
    val api = fixture.dispatcher(HttpLimits(maxRequestBytes = 12))
    def post(headers: Map[String, Vector[String]], body: String = "{}"): HttpRequest =
      request("/v1/query", "POST", headers, body)

    val declaredOversize = post(jsonHeaders + ("Content-Length" -> Vector("13")))
      .copy(body = _ => fail("read an oversized declared body"))
    assertError(api.dispatch(declaredOversize), ApiError.PayloadTooLarge)
    assertError(api.dispatch(post(jsonHeaders, """{"long":"value"}""")), ApiError.PayloadTooLarge)
    assertError(
      api.dispatch(post(jsonHeaders + ("Content-Encoding" -> Vector("gzip")))),
      ApiError.UnsupportedMediaType
    )
    assertError(api.dispatch(post(credentials)), ApiError.UnsupportedMediaType)
    assertError(
      api.dispatch(
        post(
          jsonHeaders ++
            Map("Transfer-Encoding" -> Vector("chunked"), "Content-Length" -> Vector("2"))
        )
      ),
      ApiError.InvalidRequest
    )
    assertError(
      api.dispatch(post(jsonHeaders + ("Content-Length" -> Vector("3")))),
      ApiError.InvalidRequest
    )
    assertError(
      api.dispatch(
        post(
          jsonHeaders ++
            Map("Idempotency-Key" -> Vector("abc"), "idempotency-key" -> Vector("def"))
        )
      ),
      ApiError.InvalidRequest
    )
  }

  test("routes typed read operations and strictly decodes path IDs and query parameters once") {
    val fixture = new Fixture
    val api = fixture.dispatcher()
    val paths = Vector(
      "/v1/jobs/job-1" -> RouteAccess.Job,
      "/v1/jobs/job-1/result" -> RouteAccess.JobResult,
      "/v1/evidence/ev-1" -> RouteAccess.Evidence,
      "/v1/queries/qry-1/evidence" -> RouteAccess.QueryEvidence,
      "/v1/graph/nodes/openalex%3AA1" -> RouteAccess.GraphNode,
      "/v1/explain/qry-1" -> RouteAccess.Explain
    )
    paths.foreach { case (path, _) => assertEquals(api.dispatch(request(path)).status, 200) }
    val graph = api.dispatch(
      request(
        "/v1/graph/nodes/openalex:A1/neighbors",
        query = Some("direction=both&cursor=x%2B%2Fy")
      )
    )
    assertEquals(json(graph)("cursor").str, "x+/y")
    assertEquals(fixture.calls.map(_._1), paths.map(_._2) :+ RouteAccess.GraphNeighbors)
    assertEquals(fixture.calls.find(_._1 == RouteAccess.GraphNode).map(_._2), Some("openalex:A1"))
    assert(fixture.calls.forall(_._3.caller == caller))
    assertError(api.dispatch(request("/v1/jobs/%FF")), ApiError.InvalidRequest)
    assertError(api.dispatch(request("/v1/jobs/%0A")), ApiError.InvalidRequest)
    assertError(
      api.dispatch(request("/v1/graph/nodes/a/neighbors", query = Some("cursor=%ZZ"))),
      ApiError.InvalidRequest
    )
    assertError(
      api.dispatch(request("/v1/jobs/a", query = Some("unused=1"))),
      ApiError.InvalidRequest
    )
  }

  test("unknown paths and unsupported methods fail through the typed model") {
    val api = new Fixture().dispatcher()
    assertError(api.dispatch(request("/v2/query", "POST")), ApiError.NotFound)
    assertError(api.dispatch(request("/v1/jobs/a/result/extra")), ApiError.NotFound)
    val wrongMethod = api.dispatch(request("/v1/query"))
    assertError(wrongMethod, ApiError.MethodNotAllowed)
    assertEquals(wrongMethod.headers("Allow"), "POST")
  }

  test("mapped port failures and thrown errors carry safe messages and trace IDs") {
    val fixture = new Fixture
    val api = fixture.dispatcher()
    val input = request("/v1/query", "POST", jsonHeaders, """{"question":"Coauthors?"}""")
    for error <- Vector(
        ApiError.DownstreamFailure,
        ApiError.UnsupportedConstraint,
        ApiError.IdempotencyConflict
      )
    do
      fixture.submission = (_, _) => Left(error)
      assertError(api.dispatch(input), error)

    fixture.submission = (_, _) => throw new TimeoutException("private deadline details")
    assertError(api.dispatch(input), ApiError.Timeout)
    val lateBody = input.copy(body = _ => Left(ApiError.Timeout))
    assertError(api.dispatch(lateBody), ApiError.Timeout)
    fixture.submission = (_, _) => throw new IllegalStateException("private credential")
    val internal = api.dispatch(input)
    assertError(internal, ApiError.Internal)
    assert(!new String(internal.body, UTF_8).contains("private credential"))
  }

  test("serialized success bodies are capped in UTF-8 bytes") {
    val fixture = new Fixture
    fixture.submission = (_, _) => Right(ApiSuccess.Ok(ujson.Obj("answer" -> ("é" * 160))))
    val api = fixture.dispatcher(HttpLimits(maxResponseBytes = 256))
    val response = api.dispatch(request("/v1/query", "POST", jsonHeaders, "{}"))
    assertError(response, ApiError.Internal)
    assert(response.body.length <= 256)
  }
