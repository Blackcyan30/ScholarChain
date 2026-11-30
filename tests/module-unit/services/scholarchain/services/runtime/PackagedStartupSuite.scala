package scholarchain.services.runtime

import com.sun.net.httpserver.HttpServer
import java.lang.reflect.Modifier
import java.nio.charset.StandardCharsets.UTF_8
import java.time.{Clock, Instant, ZoneId, ZoneOffset}
import java.util.concurrent.{CompletableFuture, CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import munit.FunSuite
import org.slf4j.LoggerFactory
import scala.util.{Try, Using}
import scholarchain.core.ids.IdHash
import scholarchain.services.http.*
import scholarchain.services.query.CompletedQueryFixture
import scholarchain.storage.dynamodb.{DynamoPort, DynamoStore, StoredItem, Table, TableKey}
import software.amazon.awssdk.core.exception.{
  ApiCallAttemptTimeoutException,
  ApiCallTimeoutException
}

class PackagedStartupSuite extends FunSuite:
  private val token = "local-fixture-token-for-test-use-only-12345"
  private val queryId = s"query:${"1" * 32}"
  private val queryEvidence = s"/v1/queries/$queryId/evidence"
  private val explain = s"/v1/explain/$queryId"
  private val missingExplain = s"/v1/explain/query:${"2" * 32}"
  private val itemEvidence = s"/v1/evidence/evidence:${"3" * 32}"

  private def apiConfig: ujson.Obj = ujson.Obj(
    "version" -> 1,
    "authorization" -> ujson.Arr(
      ujson.Obj(
        "sha256" -> IdHash.sha256Hex(token),
        "subject" -> "reader",
        "tenant" -> "course",
        "routes" -> ujson.Arr("evidence", "query-evidence")
      )
    ),
    "dynamoTables" -> ujson.Obj.from(
      Table.values.map(table => table.toString -> ujson.Str(s"test-$table"))
    )
  )

  private def environment(secret: String = ujson.write(apiConfig)): Map[String, String] = Map(
    "AWS_REGION" -> "us-east-2",
    "SCHOLARCHAIN_COMPONENT" -> "evidence",
    "SCHOLARCHAIN_PORT" -> "8080",
    "SCHOLARCHAIN_API_CONFIG" -> secret
  )

  test("services exposes a JVM entry point for the packaged runtime") {
    val entry = Try(
      Class.forName("scholarchain.services.runtime.Main").getMethod("main", classOf[Array[String]])
    ).toOption
    assert(
      entry.exists(method =>
        Modifier.isStatic(method.getModifiers) && method.getReturnType == java.lang.Void.TYPE
      ),
      "the service jar needs a public static main method"
    )
  }

  test("SDK and transport logging are disabled by default for the entry point") {
    val finder = System.LoggerFinder.getLoggerFinder
    val transport = finder.getLogger("com.sun.net.httpserver", classOf[HttpServer].getModule)
    assert(Class.forName("scholarchain.services.runtime.Main$") != null)
    val loggers = Seq(
      "software.amazon.awssdk.request",
      "org.apache.hc.client5.http.headers",
      "org.apache.hc.client5.http.wire"
    )
    loggers.foreach { name =>
      assert(!LoggerFactory.getLogger(name).isErrorEnabled, clues(name))
    }
    assert(!transport.isLoggable(System.Logger.Level.ERROR))
  }

  test("startup requires bounded, unambiguous injected configuration") {
    val config = ServiceConfig.read(environment()).toOption.get
    val evidence = evidenceConfig(config)
    assertEquals(evidence.bind.getPort, 8080)
    assertEquals(evidence.dynamoTables.size, 5)
    assertEquals(config.region.id(), "us-east-2")
    val duplicate = ujson.write(apiConfig).replace("\"version\":1", "\"version\":2,\"version\":1")
    assertEquals(ServiceConfig.read(environment(duplicate)), Left(StartupIssue.InvalidApiConfig))
    assertEquals(ServiceConfig.read(environment(" " * 32769)), Left(StartupIssue.InvalidApiConfig))
    val invalidTable = apiConfig
    invalidTable("dynamoTables")("EvidenceBundle") = invalidTable("dynamoTables")("QuerySession")
    assertEquals(
      ServiceConfig.read(environment(ujson.write(invalidTable))),
      Left(StartupIssue.InvalidApiConfig)
    )
    assertEquals(
      ServiceConfig.read(environment() - "SCHOLARCHAIN_API_CONFIG"),
      Left(StartupIssue.InvalidApiConfig)
    )
    assertEquals(
      ServiceConfig.read(environment().updated("SCHOLARCHAIN_PORT", "0")),
      Left(StartupIssue.InvalidPort)
    )
    assert(ServiceConfig.read(environment().updated("SCHOLARCHAIN_COMPONENT", "worker")).isLeft)
  }

  test("query, graph and worker accept deployable local bindings") {
    val api = apiConfig
    api("authorization")(0)("routes").arr ++= Seq(ujson.Str("query"), ujson.Str("graph-node"))
    api("graphCursorKey") = ujson.Str("01" * 32)
    val graphConfig = ujson.Obj(
      "version" -> 1,
      "tenants" -> ujson.Obj(
        "course" -> ujson.Obj(
          "runId" -> s"run:${"a" * 32}",
          "metricVersion" -> "metric-v1",
          "yearFrom" -> 2000,
          "yearTo" -> 2024,
          "snapshotId" -> "snapshot:dblp:local-test",
          "manifestUri" -> "s3://local-rag-bucket/run_id=abc/window=2000-2024/_load-manifests.ndjson",
          "manifestSha256" -> s"sha256:${"1" * 64}"
        )
      )
    )
    val common = environment(ujson.write(api)) ++ Map(
      "SCHOLARCHAIN_NEPTUNE_ENDPOINT" -> "http://127.0.0.1:12345",
      "SCHOLARCHAIN_GRAPH_CONFIG" -> ujson.write(graphConfig),
      "SCHOLARCHAIN_ANSWER_MODEL" -> "amazon.nova-lite-v1:0",
      "SCHOLARCHAIN_ANSWER_MODEL_VERSION" -> "v1",
      "SCHOLARCHAIN_EMBEDDING_MODEL" -> "amazon.titan-embed-text-v2:0",
      "SCHOLARCHAIN_VECTOR_BUCKET" -> "local-vector-bucket",
      "SCHOLARCHAIN_VECTOR_DIMENSION" -> "256",
      "SCHOLARCHAIN_RAG_BUCKET" -> "local-rag-bucket"
    )
    for role <- Seq("query", "graph") do
      val parsed = ServiceConfig.read(common.updated("SCHOLARCHAIN_COMPONENT", role))
      assert(parsed.isRight, clues(role, parsed.left.toOption))

    def scopeOf(value: Option[String]) =
      ServiceConfig
        .read(
          value
            .fold(common)(v => common.updated("SCHOLARCHAIN_GRAPH_REPLAY_SCOPE", v))
            .updated("SCHOLARCHAIN_COMPONENT", "query")
        )
        .map(_.binding match
          case q: ServiceBinding.Query => q.graph.replayScope
          case _                       => null)
    assertEquals(scopeOf(None), Right(scholarchain.rag.runtime.ReplayScope.Full))
    assertEquals(scopeOf(Some("  ")), Right(scholarchain.rag.runtime.ReplayScope.Full))
    assertEquals(scopeOf(Some("full")), Right(scholarchain.rag.runtime.ReplayScope.Full))
    assertEquals(
      scopeOf(Some("metrics-only")),
      Right(scholarchain.rag.runtime.ReplayScope.MetricsOnly)
    )
    for bad <- Seq("Full", "metrics", "none", "full,metrics-only") do
      assertEquals(scopeOf(Some(bad)), Left(StartupIssue.InvalidGraphConfig), bad)
    assertEquals(
      ProductionRuntime.pathUnavailable(scholarchain.rag.runtime.ReplayScope.MetricsOnly),
      "not loaded (metrics-only replay scope)"
    )
    assertEquals(
      ProductionRuntime.pathUnavailable(scholarchain.rag.runtime.ReplayScope.Full),
      "no approved path view for this window"
    )
    assert(
      ProductionRuntime
        .replayScopeLine(scholarchain.rag.runtime.ReplayScope.MetricsOnly)
        .contains("MetricsOnly")
    )

    val worker = (common - "SCHOLARCHAIN_API_CONFIG" - "SCHOLARCHAIN_PORT") ++ Map(
      "SCHOLARCHAIN_COMPONENT" -> "worker",
      "SCHOLARCHAIN_EMBEDDING_QUEUE" -> "https://sqs.us-east-2.amazonaws.com/123456789012/test",
      "SCHOLARCHAIN_DYNAMO_TABLES" -> ujson.write(api("dynamoTables"))
    )
    assert(ServiceConfig.read(worker).isRight)
    assert(ServiceConfig.read(worker - "SCHOLARCHAIN_EMBEDDING_QUEUE").isLeft)
    def workerRpm(value: Option[String]) =
      ServiceConfig.read(value.fold(worker)(v => worker.updated("SCHOLARCHAIN_EMBEDDING_RPM", v)))
    def rpmOf(value: Option[String]) = workerRpm(value).map(_.binding match
      case w: ServiceBinding.Worker => w.embeddingRpm
      case _                        => -1)
    assertEquals(rpmOf(None), Right(50))
    assertEquals(rpmOf(Some("25")), Right(25))
    assertEquals(rpmOf(Some("4")), Right(4))
    assert(60000L / 4 < ProductionRuntime.WorkerEmbedDeadlineMs, "smallest rpm gap fits deadline")
    assert(
      60000L / 3 >= ProductionRuntime.WorkerEmbedDeadlineMs,
      "floor is the smallest fitting rpm"
    )
    assertEquals(rpmOf(Some("60")), Right(60))
    for bad <- Seq("0", "1", "2", "3", "-5", "61", "abc", "", "5.5", "99999999999") do
      assertEquals(workerRpm(Some(bad)), Left(StartupIssue.InvalidWorkerConfig), bad)
    def regionsOf(value: Option[String]) =
      ServiceConfig
        .read(
          value.fold(worker)(v => worker.updated("SCHOLARCHAIN_EMBEDDING_REGIONS", v))
        )
        .map(_.binding match
          case w: ServiceBinding.Worker => w.embeddingRegions
          case _                        => Vector.empty)
    assertEquals(regionsOf(None), Right(Vector("us-east-2")))
    assertEquals(regionsOf(Some("")), Right(Vector("us-east-2")))
    assertEquals(regionsOf(Some("   ")), Right(Vector("us-east-2")))
    assertEquals(
      regionsOf(Some("us-east-2, us-east-1,us-west-2")),
      Right(Vector("us-east-2", "us-east-1", "us-west-2"))
    )
    for bad <- Seq("us-east-2,us-east-2", "nowhere", "us-east-2,", ",us-east-2", "a,b")
    do assertEquals(regionsOf(Some(bad)), Left(StartupIssue.InvalidWorkerConfig), bad)
    assertEquals(
      regionsOf(Some("us-east-1,us-east-2")),
      Left(StartupIssue.InvalidWorkerConfig),
      "primary must be the data region"
    )
    val attempts = new AtomicReference(Map("us-east-1" -> 0L, "us-east-2" -> 0L))
    val denied = new AtomicReference(Map("us-east-1" -> 0L, "us-east-2" -> 0L))
    val unhealthy = new AtomicReference(Set.empty[String])
    val shards = new ProductionRuntime.ShardEvidence(attempts.get, denied.get, unhealthy.get)
    attempts.set(Map("us-east-1" -> 2L, "us-east-2" -> 5L))
    assertEquals(
      ujson.read(shards.line("run:abc")),
      ujson.read(
        """{"event":"embedding_attempts_per_region","runId":"run:abc","attemptsPerRegion":{"us-east-1":2,"us-east-2":5},"deniedPerRegion":{"us-east-1":0,"us-east-2":0},"unhealthyRegions":[]}"""
      )
    )
    attempts.set(Map("us-east-1" -> 3L, "us-east-2" -> 9L))
    denied.set(Map("us-east-1" -> 1L, "us-east-2" -> 0L))
    unhealthy.set(Set("us-east-1"))
    assertEquals(
      ujson.read(shards.line("run:def")),
      ujson.read(
        """{"event":"embedding_attempts_per_region","runId":"run:def","attemptsPerRegion":{"us-east-1":1,"us-east-2":4},"deniedPerRegion":{"us-east-1":1,"us-east-2":0},"unhealthyRegions":["us-east-1"]}"""
      )
    )
    val failure = new ProductionRuntime.InvalidPublication(
      Some(scholarchain.rag.runtime.QueryIssue.InvalidData("replay shard is corrupt"))
    )
    assertEquals(
      ujson.read(ProductionRuntime.invalidPublicationLine(failure)),
      ujson.read(
        """{"event":"graph_publication_load_failed","issueKind":"InvalidData","message":"replay shard is corrupt"}"""
      )
    )
    assert(failure.getMessage.contains("replay shard is corrupt"))
    assertEquals(
      ujson
        .read(ProductionRuntime.invalidPublicationLine(new ProductionRuntime.InvalidPublication()))(
          "issueKind"
        )
        .str,
      "MissingPublication"
    )
    val request = ProductionRuntime.sdkSettings(3000)
    assertEquals(request.apiCallTimeout().get.toMillis, 3000L)
    assertEquals(request.apiCallAttemptTimeout().get.toMillis, 2900L)
    val resources = new ProductionRuntime.Resources
    try
      val vectorsForEmbed = VectorConfig("b", "r", "amazon.titan-embed-text-v2:0", 256)
      val multi = ProductionRuntime.workerEmbedding(
        ServiceBinding.Worker(
          "q",
          Map.empty,
          vectorsForEmbed,
          25,
          Vector("us-east-2", "us-east-1", "us-west-2")
        ),
        resources
      )
      assertEquals(
        multi.attemptsPerRegion().keySet,
        Set("us-east-2", "us-east-1", "us-west-2")
      )
      val single = ProductionRuntime.embedding(
        software.amazon.awssdk.regions.Region.US_EAST_2,
        vectorsForEmbed,
        resources,
        None
      )
      assertEquals(single.attemptsPerRegion().keySet, Set("us-east-2"))
    finally resources.close()
    val vectorsConfig = VectorConfig("b", "r", "amazon.titan-embed-text-v2:0", 256)
    val workerEmbed = ProductionRuntime.embeddingConfig(vectorsConfig, Some(25))
    assertEquals(workerEmbed.maxAttempts, 5)
    assertEquals(workerEmbed.initialBackoffMillis, 500L)
    assertEquals(workerEmbed.maxBackoffMillis, 8000L)
    assertEquals(workerEmbed.totalDeadlineMillis, 17000L)
    assertEquals(workerEmbed.callTimeoutMillis, 8000L)
    assert(workerEmbed.callTimeoutMillis <= ProductionRuntime.WorkerEmbeddingTimeoutMs)
    val sliceMillis = EmbeddingWorker.SliceNanos / 1000000
    assert(
      workerEmbed.totalDeadlineMillis * EmbeddingWorker.JobsPerSlice <= sliceMillis,
      "worker embed deadline times slice size must fit the slice budget"
    )
    assertEquals(workerEmbed.maxRequestsPerMinute, 25)
    val queryEmbed = ProductionRuntime.embeddingConfig(vectorsConfig, None)
    assertEquals(queryEmbed.maxAttempts, 1)
    assertEquals(queryEmbed.callTimeoutMillis, ProductionRuntime.QueryEmbeddingTimeoutMs)
    assertEquals(queryEmbed.callTimeoutMillis, 2500L)
    assertEquals(queryEmbed.maxRequestsPerMinute, 0)
    assert(ProductionRuntime.WorkerEmbeddingTimeoutMs > ProductionRuntime.QueryEmbeddingTimeoutMs)
    assertEquals(
      ServiceConfig.read(
        common ++ Map(
          "SCHOLARCHAIN_COMPONENT" -> "graph",
          "SCHOLARCHAIN_API_CONFIG" -> ujson.write(apiConfig)
        )
      ),
      Left(StartupIssue.InvalidApiConfig)
    )
    assertEquals(
      ServiceConfig.read(
        common ++ Map(
          "SCHOLARCHAIN_COMPONENT" -> "query",
          "SCHOLARCHAIN_NEPTUNE_ENDPOINT" -> "http://192.0.2.10:8182"
        )
      ),
      Left(StartupIssue.InvalidGraphConfig)
    )
  }

  test("evidence-only composition enforces scoped authorization and readiness") {
    val config = evidenceConfig(ServiceConfig.read(environment()).toOption.get)
    val store = fixtureStore { key =>
      assertEquals(key.table, Table.QuerySession: Table)
      None
    }
    Using.resource(
      ServiceRuntime.evidenceApplication(
        store,
        config.authorization,
        Operations(() => false),
        ServiceRuntimeSettings()
      )
    ) { application =>
      assertEquals(request(application, "/healthz", None).status, 200)
      error(request(application, "/readyz", None), ApiError.NotReady)
      error(request(application, queryEvidence, None), ApiError.Unauthorized)
      error(request(application, explain), ApiError.Forbidden)
      error(request(application, queryEvidence, Some(s"bearer $token")), ApiError.NotFound)
      error(request(application, "/v1/query"), ApiError.NotFound)
      error(request(application, "/v1/graph/nodes/any"), ApiError.NotFound)
    }
  }

  test("query evidence retries an SDK attempt timeout during the session read") {
    val attempts = new AtomicInteger()
    val store = fixtureStore { key =>
      assertEquals(key.table, Table.QuerySession: Table)
      if attempts.incrementAndGet() == 1 then throw ApiCallAttemptTimeoutException.create(900L)
      None
    }
    withEvidence(store) { application =>
      error(request(application, queryEvidence), ApiError.NotFound)
      assertEquals(attempts.get(), 2)
    }
  }

  test("explain returns a traced timeout after two exhausted SDK calls") {
    val attempts = new AtomicInteger()
    val store = fixtureStore { key =>
      assertEquals(key.table, Table.QuerySession: Table)
      attempts.incrementAndGet()
      throw ApiCallTimeoutException.create(1000L)
    }
    withEvidence(store) { application =>
      error(request(application, explain), ApiError.Timeout)
      assertEquals(attempts.get(), 2)
    }
  }

  test("explain opens the evidence circuit after SDK timeouts with cancelled retries") {
    val evidenceReads = new AtomicInteger()
    val session = CompletedQueryFixture.session(Caller("reader", "course"), queryId)
    val blockUntilCancelled = new CountDownLatch(1)
    val (clock, now) = adjustableClock()
    val recoverAt = now.get().plusMillis(30000)
    val store = fixtureStore { key =>
      if key == session.key then Some(session)
      else
        assertEquals(key.table, Table.EvidenceBundle: Table)
        val attempt = evidenceReads.incrementAndGet()
        if !now.get().isBefore(recoverAt) then None
        else if attempt % 2 == 1 then throw ApiCallAttemptTimeoutException.create(100L)
        else
          assert(blockUntilCancelled.await(5, TimeUnit.SECONDS))
          None
    }
    val settings = ServiceRuntimeSettings(readTimeoutMs = 500, readWorkers = 1)
    withEvidence(store, clock = clock, settings = settings) { application =>
      for _ <- 1 to 3 do error(request(application, explain), ApiError.Timeout)
      error(request(application, explain), ApiError.Unavailable)
      assertEquals(evidenceReads.get(), 6)
      now.set(recoverAt)
      error(request(application, explain), ApiError.NotFound)
      error(request(application, explain), ApiError.NotFound)
      assertEquals(evidenceReads.get(), 8)
    }
  }

  test("explain cancellation before any evidence failure leaves the circuit closed") {
    val evidenceReads = new AtomicInteger()
    val session = CompletedQueryFixture.session(Caller("reader", "course"), queryId)
    val blockUntilCancelled = new CountDownLatch(1)
    val store = fixtureStore { key =>
      if key == session.key then Some(session)
      else
        assertEquals(key.table, Table.EvidenceBundle: Table)
        if evidenceReads.incrementAndGet() <= 3 then
          assert(blockUntilCancelled.await(5, TimeUnit.SECONDS))
        None
    }
    val settings = ServiceRuntimeSettings(readTimeoutMs = 500, readWorkers = 1)
    withEvidence(store, settings = settings) { application =>
      for _ <- 1 to 3 do error(request(application, explain), ApiError.Timeout)
      error(request(application, explain), ApiError.NotFound)
      assertEquals(evidenceReads.get(), 4)
    }
  }

  test("explain opens the evidence circuit before a timed-out retry finishes cleanup") {
    val evidenceReads = new AtomicInteger()
    val session = CompletedQueryFixture.session(Caller("reader", "course"), queryId)
    val waitForCancellation = new CountDownLatch(1)
    val retryInterrupted = new CountDownLatch(1)
    val releaseRetry = new CountDownLatch(1)
    val retryFinished = new CountDownLatch(1)
    val store = fixtureStore { key =>
      if key == session.key then Some(session)
      else
        assertEquals(key.table, Table.EvidenceBundle: Table)
        if evidenceReads.incrementAndGet() == 6 then
          try
            waitForCancellation.await(5, TimeUnit.SECONDS)
            throw new AssertionError("retry did not receive cancellation")
          catch
            case interrupted: InterruptedException =>
              retryInterrupted.countDown()
              if !releaseRetry.await(5, TimeUnit.SECONDS) then
                throw new AssertionError("retry cleanup was not released")
              throw interrupted
          finally retryFinished.countDown()
        throw ApiCallAttemptTimeoutException.create(100L)
    }
    val settings = ServiceRuntimeSettings(readTimeoutMs = 1000, readWorkers = 4)
    withEvidence(store, settings = settings) { application =>
      try
        for _ <- 1 to 2 do error(request(application, explain), ApiError.Timeout)
        assertEquals(evidenceReads.get(), 4)
        error(request(application, explain), ApiError.Timeout)
        val retryWasInterrupted = retryInterrupted.await(2, TimeUnit.SECONDS)
        assert(retryWasInterrupted)
        val followUp = request(application, explain)
        assertEquals((followUp.status, evidenceReads.get()), (503, 6))
        error(followUp, ApiError.Unavailable)
        assertEquals(retryFinished.getCount, 1L)
      finally releaseRetry.countDown()
    }
  }

  test("explain holds the half-open evidence probe until cancellation cleanup ends") {
    val evidenceReads = new AtomicInteger()
    val session = CompletedQueryFixture.session(Caller("reader", "course"), queryId)
    val waitForCancellation = new CountDownLatch(1)
    val probeInterrupted = new CountDownLatch(1)
    val releaseProbe = new CountDownLatch(1)
    val (clock, now) = adjustableClock()
    val store = fixtureStore { key =>
      if key == session.key then Some(session)
      else
        assertEquals(key.table, Table.EvidenceBundle: Table)
        evidenceReads.incrementAndGet() match
          case attempt if attempt <= 3 =>
            throw new IllegalStateException("fixture evidence table outage")
          case 4 =>
            try
              waitForCancellation.await(5, TimeUnit.SECONDS)
              throw new AssertionError("probe did not receive cancellation")
            catch
              case interrupted: InterruptedException =>
                probeInterrupted.countDown()
                if !releaseProbe.await(5, TimeUnit.SECONDS) then
                  throw new AssertionError("probe cleanup was not released")
                throw interrupted
          case _ => None
    }
    val settings = ServiceRuntimeSettings(readTimeoutMs = 1000, readWorkers = 2)
    withEvidence(store, clock = clock, settings = settings) { application =>
      try
        for _ <- 1 to 3 do error(request(application, explain), ApiError.DownstreamFailure)
        assertEquals(evidenceReads.get(), 3)

        now.set(now.get().plusSeconds(30))
        error(request(application, explain), ApiError.Timeout)
        assert(probeInterrupted.await(2, TimeUnit.SECONDS))

        val followUp = request(application, explain)
        assertEquals((followUp.status, evidenceReads.get()), (503, 4))
        error(followUp, ApiError.Unavailable)
      finally releaseProbe.countDown()
    }
  }

  test("missing query sessions cannot reset or probe an open evidence table circuit") {
    val (clock, now) = adjustableClock()
    val initialTime = now.get()
    val evidenceReads = new AtomicInteger()
    val probeEntered = new CountDownLatch(1)
    val releaseProbe = new CountDownLatch(1)
    val store = fixtureStore { key =>
      if key.table == Table.EvidenceBundle then
        if evidenceReads.incrementAndGet() == 4 then
          probeEntered.countDown()
          releaseProbe.await(5, TimeUnit.SECONDS)
        throw new IllegalStateException("fixture evidence table outage")
      None
    }
    withEvidence(store, clock = clock) { application =>
      for _ <- 1 to 3 do
        error(request(application, itemEvidence), ApiError.DownstreamFailure)
        error(request(application, missingExplain), ApiError.NotFound)
      error(request(application, itemEvidence), ApiError.Unavailable)
      assertEquals(evidenceReads.get(), 3)

      now.set(initialTime.plusMillis(30000))
      error(request(application, missingExplain), ApiError.NotFound)
      val probe = CompletableFuture.supplyAsync(() => request(application, itemEvidence))
      try
        assert(probeEntered.await(5, TimeUnit.SECONDS))
        error(request(application, itemEvidence), ApiError.Unavailable)
        error(request(application, missingExplain), ApiError.NotFound)
      finally releaseProbe.countDown()
      error(probe.get(5, TimeUnit.SECONDS), ApiError.DownstreamFailure)
      error(request(application, missingExplain), ApiError.NotFound)
      error(request(application, itemEvidence), ApiError.Unavailable)
      assertEquals(evidenceReads.get(), 4)
    }
  }

  test("readiness expiry cannot open the circuit for authorized reads") {
    val probeReads = new CountDownLatch(1)
    val store = fixtureStore { key =>
      if key.partition == "service-readiness" then probeReads.await(150, TimeUnit.MILLISECONDS)
      None
    }
    val operations = Operations(() =>
      store.read(TableKey.querySession("service-readiness", "probe"))
      store.read(TableKey.evidenceBundle("service-readiness", "probe"))
      true
    )
    withEvidence(store, operations) { application =>
      for _ <- 1 to 3 do
        error(BoundedReadinessFixture.dispatch(application.dispatcher), ApiError.NotReady)
      error(request(application, missingExplain), ApiError.NotFound)
      error(request(application, itemEvidence), ApiError.NotFound)
    }
  }

  test("readiness observes the query session cooldown and leaves recovery to traffic") {
    val reads = new AtomicInteger()
    val probes = new AtomicInteger()
    val (clock, now) = adjustableClock()
    val initialTime = now.get()
    val store = fixtureStore { key =>
      reads.incrementAndGet()
      if key.partition == queryId then throw new IllegalStateException("fixture outage")
      None
    }
    val operations = Operations(() =>
      probes.incrementAndGet()
      true
    )
    withEvidence(store, operations, clock) { application =>
      for _ <- 1 to 3 do
        error(request(application, queryEvidence, None), ApiError.Unauthorized)
        error(request(application, "/v1/explain/invalid-id"), ApiError.NotFound)
        error(request(application, missingExplain), ApiError.NotFound)
      assertEquals(reads.get(), 3)
      for path <- Seq(queryEvidence, explain) do
        error(request(application, path), ApiError.DownstreamFailure)
        assertEquals(request(application, "/readyz").status, 200)
      error(request(application, queryEvidence), ApiError.DownstreamFailure)
      error(request(application, explain), ApiError.Unavailable)
      error(request(application, itemEvidence), ApiError.NotFound)
      error(request(application, "/readyz"), ApiError.NotReady)
      error(request(application, "/v1/explain/invalid-id"), ApiError.NotFound)
      assertEquals(request(application, "/healthz").status, 200)
      assertEquals(reads.get(), 7)
      assertEquals(probes.get(), 2)
      now.set(initialTime.plusMillis(29999))
      error(request(application, "/readyz"), ApiError.NotReady)
      assertEquals(probes.get(), 2)
      now.set(initialTime.plusMillis(30000))
      assertEquals(request(application, "/readyz").status, 200)
      assertEquals(probes.get(), 3)
      error(request(application, explain), ApiError.DownstreamFailure)
      error(request(application, missingExplain), ApiError.Unavailable)
      assertEquals(reads.get(), 8)
      now.set(initialTime.plusMillis(60000))
      error(request(application, missingExplain), ApiError.NotFound)
      error(request(application, explain), ApiError.DownstreamFailure)
      assertEquals(reads.get(), 10)
    }
  }

  private def adjustableClock(): (Clock, AtomicReference[Instant]) =
    val now = new AtomicReference(Instant.parse("2026-01-01T00:00:00Z"))
    val clock = new Clock:
      def instant(): Instant = now.get()
      def getZone: ZoneId = ZoneOffset.UTC
      override def withZone(zone: ZoneId): Clock = Clock.fixed(instant(), zone)
    (clock, now)

  private def fixtureStore(getItem: TableKey => Option[StoredItem]): DynamoStore =
    new DynamoStore(new DynamoPort:
      def get(key: TableKey): Option[StoredItem] = getItem(key)
      def putIfAbsent(item: StoredItem): Boolean = fail("unexpected write")
      def putIfRevision(item: StoredItem, expected: Long): Boolean = fail("unexpected write"))

  private def withEvidence(
      store: DynamoStore,
      operations: Operations = Operations(() => true),
      clock: Clock = Clock.systemUTC(),
      settings: ServiceRuntimeSettings = ServiceRuntimeSettings()
  )(test: ServiceApplication => Unit): Unit =
    val config = apiConfig
    config("authorization")(0)("routes").arr += ujson.Str("explain")
    val parsed = evidenceConfig(ServiceConfig.read(environment(ujson.write(config))).toOption.get)
    Using.resource(
      ServiceRuntime.evidenceApplication(
        store,
        parsed.authorization,
        operations,
        settings,
        clock
      )
    )(test)

  private def evidenceConfig(config: ServiceConfig): HttpConfig = config.binding match
    case ServiceBinding.Evidence(http) => http
    case _                             => fail("expected the evidence component")

  private def request(
      application: ServiceApplication,
      path: String,
      authorization: Option[String] = Some(s"Bearer $token")
  ): HttpResponse =
    application.dispatcher.dispatch(
      HttpRequest(
        "GET",
        path,
        None,
        authorization.map(value => "Authorization" -> Vector(value)).toMap,
        _ => Right(Array.empty[Byte])
      )
    )

  private def error(response: HttpResponse, expected: ApiError): Unit =
    assertEquals(response.status, expected.status)
    val body = ujson.read(new String(response.body, UTF_8))
    assertEquals(body("error").str, expected.code)
    assertEquals(body("traceId").str, response.headers("X-Trace-Id"))
    assertEquals(body("requestId").str, response.headers("X-Request-Id"))
