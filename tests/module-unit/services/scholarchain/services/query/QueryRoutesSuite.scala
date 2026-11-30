package scholarchain.services.query

import java.nio.charset.StandardCharsets.UTF_8
import java.time.{Clock, Instant, ZoneId, ZoneOffset}
import java.util.concurrent.{
  CompletableFuture,
  ConcurrentLinkedQueue,
  CountDownLatch,
  ScheduledFuture,
  ScheduledThreadPoolExecutor,
  TimeUnit,
  TimeoutException
}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger, AtomicReference}
import munit.FunSuite
import scala.collection.mutable
import scala.util.Using
import scholarchain.core.ids.StableIds
import scholarchain.core.model.{
  AnswerClaim,
  AnswerResponse,
  EvidenceType,
  Provenance,
  ResearcherMetrics,
  SourceType,
  VerificationStatus
}
import scholarchain.core.wire.StrictJson.read
import scholarchain.services.http.*
import scholarchain.storage.dynamodb.{DynamoPort, DynamoStore, StoredItem, TableKey}

class QueryRoutesSuite extends FunSuite:
  private class MemoryDynamo extends DynamoPort:
    private val rows = mutable.Map.empty[TableKey, StoredItem]
    val completed = new CountDownLatch(1)

    def get(key: TableKey): Option[StoredItem] = synchronized(rows.get(key))

    def putIfAbsent(item: StoredItem): Boolean = synchronized {
      if rows.contains(item.key) then false
      else
        rows(item.key) = item
        true
    }

    def putIfRevision(item: StoredItem, expected: Long): Boolean = synchronized {
      if rows.get(item.key).exists(_.revision == expected) then
        rows(item.key) = item
        if item.revision >= 3 then completed.countDown()
        true
      else false
    }

  private class Fixture(
      settings: QuerySettings = QuerySettings(),
      execute: QueryExecutionInput => Either[ApiError, QueryExecutionResult] = successful,
      port: MemoryDynamo = new MemoryDynamo,
      clock: Clock = Clock.systemUTC(),
      deadlineScheduler: Option[ScheduledThreadPoolExecutor] = None,
      metrics: MetricSink = MetricSink.Noop
  ) extends AutoCloseable:
    val calls = new AtomicInteger()
    val completed: CountDownLatch = port.completed
    val routes = new QueryService(
      input => {
        calls.incrementAndGet()
        execute(input)
      },
      new DynamoStore(port),
      settings,
      clock,
      deadlineScheduler.fold(new QueryWorkers(settings))(new QueryWorkers(settings, _)),
      metrics
    )
    override def close(): Unit = routes.close()

    val authorization = new Authorization:
      val challenge = "Test"
      def authorize(credentials: String, route: RouteAccess) = credentials match
        case "Test owner"         => Right(Caller("reader", "course"))
        case "Test other"         => Right(Caller("writer", "course"))
        case "Test tenant"        => Right(Caller("reader", "other"))
        case "Test broken"        => Right(Caller("\ud800", "course"))
        case "Test question-mark" => Right(Caller("?", "course"))
        case _                    => Left(ApiError.Unauthorized)

    val dispatcher = new ApiDispatcher(
      Some(routes),
      Some(new EvidenceRoutes:
        def evidence(id: String, context: RequestContext) = Left(ApiError.NotFound)
        def queryEvidence(id: String, context: RequestContext) = Left(ApiError.NotFound)),
      Some(new GraphRoutes:
        def node(id: String, context: RequestContext) = Left(ApiError.NotFound)
        def neighbors(id: String, params: Map[String, Vector[String]], context: RequestContext) =
          Left(ApiError.NotFound)),
      Some(new ExplainRoutes:
        def explain(id: String, context: RequestContext) = Left(ApiError.NotFound)),
      authorization,
      Operations(() => true),
      HttpLimits(),
      metrics
    )

    def post(
        body: String = """{"question":"Who collaborated?"}""",
        key: String = "request-1",
        caller: String = "owner"
    ) =
      request("/v1/query", "POST", body, caller, Some(key))

    def get(path: String, caller: String = "owner") = request(path, "GET", "", caller, None)

    private def request(
        path: String,
        method: String,
        body: String,
        caller: String,
        key: Option[String]
    ): HttpResponse =
      val headers = Map(
        "Authorization" -> Vector(s"Test $caller"),
        "Content-Type" -> Vector("application/json")
      ) ++ key.map(value => "Idempotency-Key" -> Vector(value))
      dispatcher.dispatch(
        HttpRequest(method, path, None, headers, _ => Right(body.getBytes(UTF_8)))
      )

  private def json(response: HttpResponse) = ujson.read(response.body)

  private val async = """{"question":"Who collaborated?","mode":"asynchronous"}"""

  private def successful(input: QueryExecutionInput): Either[ApiError, QueryExecutionResult] =
    val evidence =
      StableIds.evidenceId(EvidenceType.Metric, None, "s3://test/metric", None, None)
    val provenance = Provenance(
      SourceType.ScholarChain,
      Vector(evidence),
      None,
      "run:0123456789abcdef0123456789abcdef",
      Some("test-policy-v1"),
      None
    )
    val text = "Two researchers collaborated."
    val claim = AnswerClaim(
      StableIds.claimId(input.queryId, 0, text),
      text,
      Vector(evidence),
      VerificationStatus.Verified,
      None,
      provenance
    )
    Right(
      QueryExecutionResult(
        AnswerResponse(
          input.queryId,
          text,
          Vector(claim),
          Vector(evidence),
          false,
          None,
          provenance
        )
      )
    )

  private def await(latch: CountDownLatch): Unit =
    // MUnit holds the suite monitor while evaluating assert's by-name condition.
    val released = latch.await(5L, TimeUnit.SECONDS)
    assert(released)

  private def assertError(response: HttpResponse, error: ApiError): Unit =
    assertEquals(response.status, error.status)
    assertEquals(json(response)("error").str, error.code)
    assertEquals(json(response)("traceId").str, response.headers("X-Trace-Id"))
    assertEquals(json(response)("requestId").str, response.headers("X-Request-Id"))

  test("synchronous query returns a cited answer and an evidence link") {
    Using.resource(new Fixture()) { fixture =>
      val response = fixture.post()
      assertEquals(response.status, 200)
      assertEquals(json(response)("mode").str, "synchronous")
      assertEquals(json(response)("claims")(0)("verificationStatus").str, "VERIFIED")
      assert(json(response)("claims")(0)("evidenceIds")(0).str.nonEmpty)
      val queryId = json(response)("queryId").str
      assertEquals(json(response)("links")("evidence").str, s"/v1/queries/$queryId/evidence")
    }
  }

  test("asynchronous query returns an owner-scoped status and result") {
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val port = new MemoryDynamo
    val submission = Using.resource(
      new Fixture(
        port = port,
        execute = input => {
          entered.countDown()
          if release.await(5L, TimeUnit.SECONDS) then successful(input) else Left(ApiError.Timeout)
        }
      )
    ) { fixture =>
      val accepted = fixture.post(async)
      assertEquals(accepted.status, 202)
      val document = json(accepted)
      val statusUrl = document("statusUrl").str
      await(entered)
      val running = json(fixture.get(statusUrl))
      assertEquals(running("queryId").str, document("queryId").str)
      assertEquals(running("state").str, "RUNNING")
      assertEquals(running("stage").str, "QUERY_EXECUTION")
      assertError(fixture.get(s"$statusUrl/result"), ApiError.IncompatibleState)
      assertError(fixture.get(statusUrl, "other"), ApiError.NotFound)
      release.countDown()
      await(fixture.completed)
      document
    }
    Using.resource(new Fixture(port = port)) { reader =>
      val statusUrl = submission("statusUrl").str
      val status = json(reader.get(statusUrl))
      assertEquals(status("state").str, "SUCCEEDED")
      assert(
        !Instant.parse(status("updatedAt").str).isBefore(Instant.parse(status("createdAt").str))
      )
      val resultUrl = status("resultUrl").str
      assertError(reader.get(resultUrl, "tenant"), ApiError.NotFound)
      val result = reader.get(resultUrl)
      assertEquals(result.status, 200)
      assertEquals(json(result)("queryId"), submission("queryId"))
      assertEquals(json(result)("mode").str, "asynchronous")
      assertEquals(reader.calls.get(), 0)
    }
  }

  test("unsupported constraint and malformed input have distinct typed errors") {
    Using.resource(new Fixture()) { fixture =>
      assertError(
        fixture.post("""{"question":"Who?","constraints":{"countries":["US"]}}"""),
        ApiError.UnsupportedConstraint
      )
      assertError(
        fixture.post("""{"question":"Who?","retrieval":{"graphLimit":-1}}"""),
        ApiError.InvalidRequest
      )
      assertError(fixture.post("{"), ApiError.InvalidRequest)
      assertEquals(fixture.calls.get(), 0)
    }
  }

  test("equivalent requests replay and changed requests conflict") {
    Using.resource(new Fixture()) { fixture =>
      val first = fixture.post("""{"question":" Who collaborated? "}""")
      assertEquals(first.status, 200)
      val replay = fixture.post("""{"mode":"synchronous","question":"Who collaborated?"}""")
      assertEquals(replay.status, 200)
      assertEquals(json(replay), json(first))
      assertError(fixture.post("""{"question":"When?"}"""), ApiError.IdempotencyConflict)
      assertEquals(fixture.calls.get(), 1)
      val other = fixture.post(caller = "other")
      val otherTenant = fixture.post(caller = "tenant")
      assertEquals(other.status, 200)
      assertEquals(otherTenant.status, 200)
      assertEquals(
        Set(json(first)("queryId"), json(other)("queryId"), json(otherTenant)("queryId")).size,
        3
      )
    }
  }

  test("query authentication runs before resource access") {
    Using.resource(new Fixture()) { fixture =>
      assertError(fixture.get("/v1/jobs/job-missing", "unauthorized"), ApiError.Unauthorized)
      assertError(fixture.post(caller = "unauthorized"), ApiError.Unauthorized)
      assertEquals(fixture.calls.get(), 0)
    }
  }

  test("a timed-out synchronous query returns a traceable timeout") {
    Using.resource(new Fixture(execute = _ => throw new TimeoutException("private host"))) {
      fixture =>
        assertError(fixture.post(), ApiError.Timeout)
        assertError(fixture.post(), ApiError.Timeout)
        assertEquals(fixture.calls.get(), 1)
    }
  }

  test("a dependency failure returns a sanitized downstream error") {
    Using.resource(new Fixture(execute = _ => throw new IllegalStateException("private host"))) {
      fixture =>
        val response = fixture.post()
        assertError(response, ApiError.DownstreamFailure)
        assert(!new String(response.body, UTF_8).contains("private host"))
        assertError(fixture.post(), ApiError.DownstreamFailure)
        assertEquals(fixture.calls.get(), 1)
    }
  }

  private final class CountingSink extends MetricSink:
    val names = new java.util.concurrent.ConcurrentLinkedQueue[String]()
    val first = new CountDownLatch(1)
    def record(metrics: Vector[Metric]): Unit =
      metrics.foreach(m => names.add(m.name))
      first.countDown()
    def count(name: String): Int =
      names.toArray.count(_ == name)

  test("a stored synchronous failure counts once however often the client retries") {
    val sink = new CountingSink
    Using.resource(
      new Fixture(execute = _ => throw new IllegalStateException("private"), metrics = sink)
    ) { fixture =>
      (1 to 6).foreach(_ => assertError(fixture.post(), ApiError.DownstreamFailure))
      assertEquals(fixture.calls.get(), 1)
      assertEquals(sink.count("ApiErrors"), 1)
    }
  }

  test("an asynchronous failure counts when it happens and never when it is fetched") {
    val sink = new CountingSink
    Using.resource(new Fixture(execute = _ => Left(ApiError.DownstreamFailure), metrics = sink)) {
      fixture =>
        val accepted = fixture.post(async)
        assertEquals(accepted.status, 202)
        await(fixture.completed)
        await(sink.first)
        val statusUrl = json(accepted)("statusUrl").str
        assertError(fixture.get(s"$statusUrl/result"), ApiError.DownstreamFailure)
        assertError(fixture.get(s"$statusUrl/result"), ApiError.DownstreamFailure)
        assertEquals(json(fixture.get(statusUrl))("state").str, "FAILED")
        assertEquals(fixture.post(async).status, 202)
        assertEquals(sink.count("ApiErrors"), 1)
    }
  }

  test("concurrent replay across API instances never dispatches paid work twice") {
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val port = new MemoryDynamo
    Using.resource(
      new Fixture(
        port = port,
        execute = input => {
          entered.countDown()
          if release.await(5L, TimeUnit.SECONDS) then successful(input) else Left(ApiError.Timeout)
        }
      )
    ) { primary =>
      Using.resource(new Fixture(port = port)) { replica =>
        val first = CompletableFuture.supplyAsync(() => primary.post())
        try
          await(entered)
          val replay = replica.post()
          assertEquals(replay.status, 202)
          assertEquals(json(replay)("status").str, "RUNNING")
          assertError(replica.post("""{"question":"different"}"""), ApiError.IdempotencyConflict)
          release.countDown()
          val original = first.get(5L, TimeUnit.SECONDS)
          assertEquals(original.status, 200)
          assertEquals(json(replay)("queryId"), json(original)("queryId"))
          assertEquals(json(replica.post()), json(original))
          assertEquals(primary.calls.get(), 1)
          assertEquals(replica.calls.get(), 0)
        finally release.countDown()
      }
    }
  }

  test("the queue has a fixed admission limit and persists the rejection") {
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    Using.resource(
      new Fixture(
        settings = QuerySettings(workerCount = 1, queueCapacity = 1),
        execute = input => {
          entered.countDown()
          if release.await(5L, TimeUnit.SECONDS) then successful(input) else Left(ApiError.Timeout)
        }
      )
    ) { fixture =>
      try
        assertEquals(fixture.post(async).status, 202)
        await(entered)
        val queued = fixture.post(async, "queued")
        assertEquals(queued.status, 202)
        assertEquals(json(fixture.get(json(queued)("statusUrl").str))("state").str, "QUEUED")
        assertError(fixture.post(async, "rejected"), ApiError.RateLimited)
        assertError(fixture.post(async, "rejected"), ApiError.RateLimited)
        assertEquals(fixture.calls.get(), 1)
      finally release.countDown()
    }
  }

  test("the circuit opens on dependency failure and permits a recovery probe") {
    val now = new AtomicReference(Instant.parse("2026-11-23T16:00:00Z"))
    val clock = new Clock:
      def getZone: ZoneId = ZoneOffset.UTC
      override def withZone(zone: ZoneId): Clock = Clock.fixed(instant(), zone)
      def instant(): Instant = now.get()
    val attempts = new AtomicInteger()
    Using.resource(
      new Fixture(
        settings = QuerySettings(circuitFailureThreshold = 1, circuitResetMs = 1000),
        clock = clock,
        execute = input =>
          if attempts.getAndIncrement() == 0 then Left(ApiError.DownstreamFailure)
          else successful(input)
      )
    ) { fixture =>
      assertError(fixture.post(), ApiError.DownstreamFailure)
      assertError(fixture.post(key = "while-open"), ApiError.Unavailable)
      assertEquals(fixture.calls.get(), 1)
      now.set(now.get().plusSeconds(2))
      assertEquals(fixture.post(key = "probe").status, 200)
      assertEquals(fixture.post(key = "after-probe").status, 200)
    }
  }

  test("deadline cancellation makes late answers ineligible for the result") {
    val entered = new CountDownLatch(1)
    val interrupted = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val firstExecution = new AtomicBoolean(true)
    Using.resource(
      new Fixture(
        settings = QuerySettings(synchronousDeadlineMs = 1000, workerCount = 1),
        execute = input => {
          if firstExecution.getAndSet(false) then
            entered.countDown()
            try release.await(5L, TimeUnit.SECONDS)
            catch
              case _: InterruptedException =>
                interrupted.countDown()
                release.await(5L, TimeUnit.SECONDS)
          successful(input)
        }
      )
    ) { fixture =>
      val request = CompletableFuture.supplyAsync(() => fixture.post())
      try
        await(entered)
        assertError(request.get(5L, TimeUnit.SECONDS), ApiError.Timeout)
        await(interrupted)
        assertError(fixture.post(), ApiError.Timeout)
        release.countDown()
        assertEquals(fixture.post(key = "after-expiration").status, 200)
        assertError(fixture.post(), ApiError.Timeout)
        assertEquals(fixture.calls.get(), 2)
      finally release.countDown()
    }
  }

  test("an ambiguous conditional create is retried with the same durable submission") {
    val loseFirstReply = new AtomicBoolean(true)
    val port = new MemoryDynamo:
      override def putIfAbsent(item: StoredItem): Boolean =
        val written = super.putIfAbsent(item)
        if loseFirstReply.getAndSet(false) then throw new TimeoutException("write reply lost")
        written
    Using.resource(new Fixture(port = port)) { fixture =>
      val original = fixture.post()
      assertEquals(original.status, 200)
      assertEquals(json(fixture.post()), json(original))
      assertEquals(fixture.calls.get(), 1)
    }
  }

  test("an accepted async job that expires in the queue still replays its job reference") {
    val now = new AtomicReference(Instant.parse("2026-11-23T16:00:00Z"))
    val clock = new Clock:
      def getZone: ZoneId = ZoneOffset.UTC
      override def withZone(zone: ZoneId): Clock = Clock.fixed(instant(), zone)
      def instant(): Instant = now.get()
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    Using.resource(
      new Fixture(
        settings = QuerySettings(workerCount = 1, queueCapacity = 1),
        clock = clock,
        execute = input => {
          entered.countDown()
          if release.await(5L, TimeUnit.SECONDS) then successful(input) else Left(ApiError.Timeout)
        }
      )
    ) { fixture =>
      try
        assertEquals(fixture.post(async).status, 202)
        await(entered)
        val accepted = fixture.post(async, "expired")
        assertEquals(accepted.status, 202)
        val statusUrl = json(accepted)("statusUrl").str
        now.set(now.get().plusSeconds(61))
        val status = json(fixture.get(statusUrl))
        assertEquals(status("state").str, "FAILED")
        assertEquals(status("error")("error").str, "TIMEOUT")
        assertEquals(status("error")("traceId").str, accepted.headers("X-Trace-Id"))
        val replay = fixture.post(async, "expired")
        assertEquals(replay.status, 202)
        assertEquals(json(replay)("statusUrl").str, statusUrl)
        assertError(fixture.get(s"$statusUrl/result"), ApiError.Timeout)
        assertEquals(fixture.calls.get(), 1)
      finally release.countDown()
    }
  }

  test("a stalled conditional admission respects the synchronous POST deadline") {
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val writes = new AtomicInteger()
    val port = new MemoryDynamo:
      override def putIfAbsent(item: StoredItem): Boolean =
        writes.incrementAndGet()
        entered.countDown()
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
        while release.getCount > 0 && System.nanoTime() < end do
          try release.await(4L, TimeUnit.SECONDS)
          catch case _: InterruptedException => ()
        super.putIfAbsent(item)
    Using.resource(
      new Fixture(
        settings = QuerySettings(
          synchronousDeadlineMs = 150,
          storageTimeoutMs = 300,
          storageWorkerCount = 1,
          storageQueueCapacity = 1
        ),
        port = port
      )
    ) { fixture =>
      val request = CompletableFuture.supplyAsync(() => fixture.post())
      try
        await(entered)
        assertError(request.get(1L, TimeUnit.SECONDS), ApiError.Timeout)
        assertError(fixture.post(key = "queued-behind-storage"), ApiError.Timeout)
        assertEquals(writes.get(), 1)
        assertEquals(fixture.calls.get(), 0)
      finally release.countDown()
    }
  }

  test("queued async deadline is persisted without an HTTP poll") {
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val terminal = new CountDownLatch(1)
    val port = new MemoryDynamo:
      override def putIfRevision(item: StoredItem, expected: Long): Boolean =
        val written = super.putIfRevision(item, expected)
        if written && read[QuerySession](item.payload).mode == QueryMode.Asynchronous then
          terminal.countDown()
        written
    Using.resource(
      new Fixture(
        settings = QuerySettings(workerCount = 1, queueCapacity = 1, asynchronousDeadlineMs = 250),
        port = port,
        execute = input => {
          entered.countDown()
          if release.await(5L, TimeUnit.SECONDS) then successful(input) else Left(ApiError.Timeout)
        }
      )
    ) { fixture =>
      val running = CompletableFuture.supplyAsync(() => fixture.post())
      try
        await(entered)
        val accepted = fixture.post(async, "expiring")
        assertEquals(accepted.status, 202)
        assert(terminal.await(2L, TimeUnit.SECONDS))
        val key = TableKey.querySession(json(accepted)("queryId").str, "service-query-v1")
        val row = read[QuerySession](port.get(key).get.payload)
        assertEquals(row.state, JobState.FAILED)
        assertEquals(row.error, ApiError.Timeout)
        assertEquals(fixture.calls.get(), 1)
      finally
        release.countDown()
        running.get(5L, TimeUnit.SECONDS)
    }
  }

  test("a replica cannot replay an acceptance for an admission rejected by the queue") {
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val persisted = new CountDownLatch(1)
    val allowReply = new CountDownLatch(1)
    val creates = new AtomicInteger()
    val port = new MemoryDynamo:
      override def putIfAbsent(item: StoredItem): Boolean =
        val written = super.putIfAbsent(item)
        if written && creates.incrementAndGet() == 3 then
          persisted.countDown()
          allowReply.await(5L, TimeUnit.SECONDS)
        written
    Using.resource(
      new Fixture(
        settings = QuerySettings(workerCount = 1, queueCapacity = 1),
        port = port,
        execute = input => {
          entered.countDown()
          if release.await(5L, TimeUnit.SECONDS) then successful(input) else Left(ApiError.Timeout)
        }
      )
    ) { primary =>
      Using.resource(new Fixture(port = port)) { replica =>
        try
          assertEquals(primary.post(async).status, 202)
          await(entered)
          assertEquals(primary.post(async, "queued").status, 202)
          val rejected = CompletableFuture.supplyAsync(() => primary.post(async, "rejection"))
          await(persisted)
          val replay = replica.post(async, "rejection")
          allowReply.countDown()
          assertError(rejected.get(5L, TimeUnit.SECONDS), ApiError.RateLimited)
          assertError(replay, ApiError.RateLimited)
          assertEquals(replica.calls.get(), 0)
        finally
          allowReply.countDown()
          release.countDown()
      }
    }
  }

  test("omitted retrieval limits replay across a deployment limit change") {
    val port = new MemoryDynamo
    Using.resource(new Fixture(port = port)) { primary =>
      val original = primary.post()
      assertEquals(original.status, 200)
      Using.resource(
        new Fixture(
          port = port,
          settings = QuerySettings(
            requestLimits = QueryRequestLimits(graphLimit = 90)
          )
        )
      ) { replica =>
        val replay = replica.post()
        assertEquals(replay.status, 200)
        assertEquals(json(replay), json(original))
        assertEquals(replica.calls.get(), 0)
      }
    }
  }

  test("a non-abstaining summary without evidence cannot become a stored result") {
    Using.resource(
      new Fixture(execute =
        input =>
          successful(input).map { output =>
            output.copy(answer =
              output.answer.copy(claims = Vector.empty, evidenceIds = Vector.empty)
            )
          }
      )
    ) { fixture =>
      assertError(fixture.post(), ApiError.DownstreamFailure)
      assertError(fixture.post(), ApiError.DownstreamFailure)
      assertEquals(fixture.calls.get(), 1)
    }
  }

  test("a malformed authenticated actor cannot access a replacement character owner's result") {
    Using.resource(new Fixture()) { fixture =>
      val submitted = fixture.post(async, caller = "question-mark")
      assertEquals(submitted.status, 202)
      await(fixture.completed)
      val statusUrl = json(submitted)("statusUrl").str
      assertError(fixture.get(s"$statusUrl/result", "broken"), ApiError.Unauthorized)
      assertError(fixture.post(async, caller = "broken"), ApiError.Unauthorized)
      assertEquals(fixture.get(s"$statusUrl/result", "question-mark").status, 200)
    }
  }

  test("a queued admission is reconciled without a poll after its write acknowledgement is lost") {
    val persisted = new CountDownLatch(1)
    val loseReply = new CountDownLatch(1)
    val terminal = new CountDownLatch(1)
    val port = new MemoryDynamo:
      override def putIfAbsent(item: StoredItem): Boolean =
        val written = super.putIfAbsent(item)
        if written then
          persisted.countDown()
          await(loseReply)
          throw new InterruptedException("create acknowledgement lost")
        written

      override def putIfRevision(item: StoredItem, expected: Long): Boolean =
        val written = super.putIfRevision(item, expected)
        if written && read[QuerySession](item.payload).state == JobState.FAILED then
          terminal.countDown()
        written

    Using.resource(
      new Fixture(
        settings = QuerySettings(asynchronousDeadlineMs = 350),
        execute = _ => Left(ApiError.Timeout),
        port = port
      )
    ) { primary =>
      Using.resource(new Fixture(port = port)) { replica =>
        val first = CompletableFuture.supplyAsync(() => primary.post(async))
        try
          await(persisted)
          val accepted = replica.post(async)
          loseReply.countDown()
          assertEquals(accepted.status, 202)
          assertEquals(first.get(5L, TimeUnit.SECONDS).status, 202)
          assert(terminal.await(2L, TimeUnit.SECONDS), "the acknowledged job needs a terminal row")
          assertError(replica.get(s"${json(accepted)("statusUrl").str}/result"), ApiError.Timeout)
          assertEquals(replica.calls.get(), 0)
          assert(primary.calls.get() <= 1)
        finally loseReply.countDown()
      }
    }
  }

  test("a blocked expiration read leaves other jobs able to expire and release admission") {
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val blockedRead = new CountDownLatch(1)
    val releaseRead = new CountDownLatch(1)
    val secondExpired = new CountDownLatch(1)
    val firstKey = new AtomicReference[TableKey]()
    val secondKey = new AtomicReference[TableKey]()
    val deadlines = new ConcurrentLinkedQueue[ScheduledFuture[?]]()
    val holdReplacementLeases = new AtomicBoolean(false)
    val scheduler = new ScheduledThreadPoolExecutor(1):
      override def schedule(
          command: Runnable,
          delay: Long,
          unit: TimeUnit
      ): ScheduledFuture[?] =
        val scheduled =
          if holdReplacementLeases.get() then super.schedule(command, 1L, TimeUnit.HOURS)
          else super.schedule(command, delay, unit)
        deadlines.add(scheduled)
        scheduled

    val port = new MemoryDynamo:
      override def get(key: TableKey): Option[StoredItem] =
        if key == firstKey.get() then
          blockedRead.countDown()
          while releaseRead.getCount > 0 do
            try releaseRead.await()
            catch case _: InterruptedException => ()
        super.get(key)

      override def putIfRevision(item: StoredItem, expected: Long): Boolean =
        val written = super.putIfRevision(item, expected)
        if written && item.key == secondKey.get() &&
          read[QuerySession](item.payload).errorCode.contains("TIMEOUT")
        then secondExpired.countDown()
        written

    Using.resource(
      new Fixture(
        settings = QuerySettings(
          workerCount = 1,
          queueCapacity = 2,
          asynchronousDeadlineMs = 500,
          storageTimeoutMs = 200
        ),
        execute = input => {
          entered.countDown()
          if release.await(15L, TimeUnit.SECONDS) then successful(input) else Left(ApiError.Timeout)
        },
        port = port,
        deadlineScheduler = Some(scheduler)
      )
    ) { fixture =>
      val running = CompletableFuture.supplyAsync(() => fixture.post())
      try
        await(entered)
        deadlines.remove() // The running query holds the worker throughout this test.
        val first = fixture.post(async, "first-expiry")
        assertEquals(first.status, 202)
        val firstDeadline = deadlines.remove()
        firstKey.set(TableKey.querySession(json(first)("queryId").str, "service-query-v1"))
        await(blockedRead)
        val second = fixture.post(async, "second-expiry")
        assertEquals(second.status, 202)
        val secondDeadline = deadlines.remove()
        secondKey.set(TableKey.querySession(json(second)("queryId").str, "service-query-v1"))
        val expired = secondExpired.await(2L, TimeUnit.SECONDS)
        assert(expired, "the other expiration was blocked")
        // Durable expiry can commit before the worker deadline callback releases admission.
        firstDeadline.get(2L, TimeUnit.SECONDS)
        secondDeadline.get(2L, TimeUnit.SECONDS)
        // Keep both replacement leases held until the assertions have observed both admissions.
        holdReplacementLeases.set(true)
        assertEquals(fixture.post(async, "fresh").status, 202)
        assertEquals(fixture.post(async, "fresh-again").status, 202)
        assert(!running.isDone)
        assertEquals(fixture.calls.get(), 1)
      finally
        releaseRead.countDown()
        release.countDown()
        running.get(5L, TimeUnit.SECONDS)
    }
  }

  test("a synchronous caller gets a job reference while its successful write is unresolved") {
    val publishing = new CountDownLatch(1)
    val releaseWrite = new CountDownLatch(1)
    val committed = new CountDownLatch(1)
    val port = new MemoryDynamo:
      override def get(key: TableKey): Option[StoredItem] =
        if publishing.getCount == 0 then await(committed)
        super.get(key)

      override def putIfRevision(item: StoredItem, expected: Long): Boolean =
        if read[QuerySession](item.payload).state == JobState.SUCCEEDED then
          publishing.countDown()
          while releaseWrite.getCount > 0 do
            try await(releaseWrite)
            catch case _: InterruptedException => ()
          val written = super.putIfRevision(item, expected)
          committed.countDown()
          written
        else super.putIfRevision(item, expected)

    Using.resource(
      new Fixture(
        settings = QuerySettings(synchronousDeadlineMs = 500),
        port = port
      )
    ) { fixture =>
      val running = CompletableFuture.supplyAsync(() => fixture.post())
      try
        await(publishing)
        val pending = running.get(2L, TimeUnit.SECONDS)
        assertEquals(pending.status, 202)
        val statusUrl = json(pending)("statusUrl").str
        releaseWrite.countDown()
        await(committed)
        val replay = fixture.post()
        assertEquals(replay.status, 200)
        assertEquals(json(replay), json(fixture.get(s"$statusUrl/result")))
        assertEquals(fixture.calls.get(), 1)
      finally
        releaseWrite.countDown()
        committed.countDown()
    }
  }

  test("a synchronous failure written after the client got 202 still counts once") {
    val publishing = new CountDownLatch(1)
    val releaseWrite = new CountDownLatch(1)
    val committed = new CountDownLatch(1)
    val sink = new CountingSink
    val port = new MemoryDynamo:
      override def get(key: TableKey): Option[StoredItem] =
        if publishing.getCount == 0 then await(committed)
        super.get(key)

      override def putIfRevision(item: StoredItem, expected: Long): Boolean =
        if read[QuerySession](item.payload).state == JobState.FAILED then
          publishing.countDown()
          while releaseWrite.getCount > 0 do
            try await(releaseWrite)
            catch case _: InterruptedException => ()
          val written = super.putIfRevision(item, expected)
          committed.countDown()
          written
        else super.putIfRevision(item, expected)

    Using.resource(
      new Fixture(
        settings = QuerySettings(synchronousDeadlineMs = 500),
        execute = _ => Left(ApiError.DownstreamFailure),
        port = port,
        metrics = sink
      )
    ) { fixture =>
      val running = CompletableFuture.supplyAsync(() => fixture.post())
      try
        await(publishing)
        val pending = running.get(2L, TimeUnit.SECONDS)
        assertEquals(pending.status, 202)
        val statusUrl = json(pending)("statusUrl").str
        releaseWrite.countDown()
        await(committed)
        assertError(fixture.get(s"$statusUrl/result"), ApiError.DownstreamFailure)
        assertError(fixture.get(s"$statusUrl/result"), ApiError.DownstreamFailure)
        assertEquals(sink.count("ApiErrors"), 1)
      finally
        releaseWrite.countDown()
        committed.countDown()
    }
  }

  test("researcher metrics need supported claim references even when the summary is cited") {
    Using.resource(
      new Fixture(execute =
        input =>
          successful(input).map { output =>
            val metrics = ResearcherMetrics(
              "researcher:sc1:0123456789abcdef0123456789abcdef",
              2L,
              1L,
              2L,
              1.0,
              1L,
              Vector.empty,
              2.0,
              "component-1",
              2L,
              None,
              None,
              None,
              2015,
              2026,
              output.answer.provenance
            )
            output.copy(researchers =
              Vector(QueryResearcher("Example Researcher", metrics, Vector.empty))
            )
          }
      )
    ) { fixture =>
      assertError(fixture.post(), ApiError.DownstreamFailure)
      assertError(fixture.post(), ApiError.DownstreamFailure)
      assertEquals(fixture.calls.get(), 1)
    }
  }

  test("a workflow cancelled before enqueue releases its admission while a worker is occupied") {
    val running = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val waitForDeadline = new AtomicBoolean(false)
    val scheduler = new ScheduledThreadPoolExecutor(1):
      override def schedule(
          command: Runnable,
          delay: Long,
          unit: TimeUnit
      ): ScheduledFuture[?] =
        val scheduled = super.schedule(command, delay, unit)
        if waitForDeadline.getAndSet(false) then scheduled.get(5L, TimeUnit.SECONDS)
        scheduled

    Using.resource(new QueryWorkers(QuerySettings(workerCount = 1, queueCapacity = 1), scheduler)) {
      workers =>
        try
          val workerLease = workers.reserve().getOrElse(fail("running admission rejected"))
          val active = workers.submit(workerLease, QueryTime.after(10000L)) {
            running.countDown()
            await(release)
            Left(ApiError.Timeout)
          }(())
          assert(active.isRight)
          await(running)
          val queuedLease = workers.reserve().getOrElse(fail("queued admission rejected"))
          waitForDeadline.set(true)
          val queued = workers.submit(queuedLease, QueryTime.after(50L)) {
            fail("expired workflow ran")
          }(())
          assert(queued.exists(_.isCancelled))
          val replacement =
            workers.reserve().getOrElse(fail("cancelled workflow retained admission"))
          replacement.release()
        finally release.countDown()
    }
  }
