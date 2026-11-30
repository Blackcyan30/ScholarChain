package scholarchain.storage.embeddings

import java.lang.reflect.{InvocationHandler, Method, Proxy}
import java.time.Duration

import software.amazon.awssdk.core.SdkBytes
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.services.bedrockruntime.{
  BedrockRuntimeClient,
  BedrockRuntimeClientBuilder
}
import software.amazon.awssdk.services.bedrockruntime.model.{
  InvokeModelRequest,
  InvokeModelResponse,
  AccessDeniedException,
  ServiceUnavailableException,
  ThrottlingException,
  ValidationException
}

class BedrockTitanEmbedderSuite extends munit.FunSuite:
  private val config =
    BedrockEmbeddingConfig(dimensions = 256, maxInputBytes = 10, maxRequestsPerMinute = 0)
  private def response(values: ujson.Value): InvokeModelResponse =
    val body = ujson.Obj("embedding" -> values, "inputTextTokenCount" -> ujson.Num(1))
    InvokeModelResponse.builder().body(SdkBytes.fromUtf8String(ujson.write(body))).build()

  private def client(respond: InvokeModelRequest => InvokeModelResponse): BedrockRuntimeClient =
    val handler = new InvocationHandler:
      override def invoke(proxy: Object, method: Method, args: Array[Object]): Object =
        if method.getName == "invokeModel" && args.length == 1 &&
          args(0).isInstanceOf[InvokeModelRequest]
        then respond(args(0).asInstanceOf[InvokeModelRequest])
        else if method.getName == "serviceName" then "bedrockruntime"
        else if method.getName == "close" then null
        else throw UnsupportedOperationException(method.getName)
    Proxy
      .newProxyInstance(
        classOf[BedrockRuntimeClient].getClassLoader,
        Array(classOf[BedrockRuntimeClient]),
        handler
      )
      .asInstanceOf[BedrockRuntimeClient]

  test("Titan request uses configured model and produces the configured finite vector") {
    var observed: Option[InvokeModelRequest] = None
    val values = ujson.Arr.from(Vector.fill(256)(0.25))
    val adapter = new BedrockTitanEmbedder(
      client { request =>
        observed = Some(request)
        response(values)
      },
      config
    )
    assertEquals(adapter.modelVersion, "amazon.titan-embed-text-v2:0@v2#256")
    assertEquals(adapter.embed("hello"), Vector.fill(256)(0.25f))
    val request = observed.get
    assertEquals(request.modelId(), config.modelId)
    assertEquals(request.contentType(), "application/json")
    assertEquals(request.accept(), "application/json")
    val body = ujson.read(request.body().asUtf8String())
    assertEquals(body("inputText").str, "hello")
    assertEquals(body("dimensions").num.toInt, 256)
    assertEquals(body("normalize").bool, true)
    assertEquals(body("embeddingTypes").arr.toVector.map(_.str), Vector("float"))
  }

  test("throttling uses bounded exponential backoff and succeeds") {
    var calls = 0
    var delays = Vector.empty[Long]
    val adapter = new BedrockTitanEmbedder(
      client { _ =>
        calls += 1
        if calls < 3 then throw ThrottlingException.builder().message("slow down").build()
        response(ujson.Arr.from(Vector.fill(256)(0.5)))
      },
      config.copy(initialBackoffMillis = 2, maxBackoffMillis = 3),
      millis => delays :+= millis,
      () => 0L,
      () => 1.0
    )
    var recorded = 0
    assertEquals(adapter.embedCounted("hello", () => recorded += 1).size, 256)
    assertEquals(calls, 3)
    assertEquals(recorded, 3)
    assertEquals(delays, Vector(2L, 3L))
  }

  test("exhausted throttling and token validation propagate without extra retries") {
    var calls = 0
    val throttled = new BedrockTitanEmbedder(
      client { _ =>
        calls += 1
        throw ThrottlingException.builder().message("slow down").build()
      },
      config,
      _ => (),
      () => 0L,
      () => 1.0
    )
    var recorded = 0
    intercept[ThrottlingException](throttled.embedCounted("hello", () => recorded += 1))
    assertEquals(calls, 3)
    assertEquals(recorded, 3)
    calls = 0
    val badTokens = new BedrockTitanEmbedder(
      client { _ =>
        calls += 1
        throw ValidationException.builder().message("input too long").build()
      },
      config,
      _ => (),
      () => 0L,
      () => 1.0
    )
    intercept[ValidationException](badTokens.embed("hello"))
    assertEquals(calls, 1)
  }

  test("factory preserves caller overrides, bounds SDK retries, and closes exactly once") {
    var closes = 0
    val mockClient = Proxy
      .newProxyInstance(
        classOf[BedrockRuntimeClient].getClassLoader,
        Array(classOf[BedrockRuntimeClient]),
        new InvocationHandler:
          override def invoke(proxy: Object, method: Method, args: Array[Object]): Object =
            if method.getName == "close" then
              closes += 1
              null
            else throw UnsupportedOperationException(method.getName)
      )
      .asInstanceOf[BedrockRuntimeClient]
    var overrides = ClientOverrideConfiguration
      .builder()
      .apiCallTimeout(Duration.ofSeconds(8))
      .putHeader("x-example", "value")
      .build()
    val builder = Proxy
      .newProxyInstance(
        classOf[BedrockRuntimeClientBuilder].getClassLoader,
        Array(classOf[BedrockRuntimeClientBuilder]),
        new InvocationHandler:
          override def invoke(proxy: Object, method: Method, args: Array[Object]): Object =
            if method.getName == "overrideConfiguration" && method.getParameterCount == 0 then
              overrides
            else if method.getName == "overrideConfiguration" && method.getParameterCount == 1 then
              overrides = args(0).asInstanceOf[ClientOverrideConfiguration]
              proxy
            else if method.getName == "build" then mockClient
            else throw UnsupportedOperationException(method.getName)
      )
      .asInstanceOf[BedrockRuntimeClientBuilder]
    val adapter = BedrockTitanEmbedder.create(builder, config)
    assertEquals(overrides.apiCallTimeout().get(), Duration.ofSeconds(8))
    assertEquals(overrides.headers().get("x-example").get(0), "value")
    assertEquals(overrides.retryStrategy().get().maxAttempts(), 1)
    adapter.close()
    adapter.close()
    assertEquals(closes, 1)
    intercept[IllegalArgumentException](adapter.embed("hello"))
  }

  test("input limits, malformed Unicode and malformed responses fail closed") {
    var calls = 0
    val adapter = new BedrockTitanEmbedder(
      client { _ =>
        calls += 1
        response(ujson.Arr(ujson.Num(1)))
      },
      config
    )
    intercept[IllegalArgumentException](adapter.embed("abcdefghijk"))
    intercept[IllegalArgumentException](adapter.embed("\ud800"))
    intercept[IllegalArgumentException](adapter.embed("e\u0301"))
    assertEquals(calls, 0)
    intercept[IllegalArgumentException](adapter.embed("hello"))
    assertEquals(calls, 1)
    intercept[IllegalArgumentException](BedrockEmbeddingConfig(dimensions = 384))
  }

  private class FakeClock:
    var nanos = 0L
    var sleeps = Vector.empty[Long]
    def sleep(millis: Long): Unit =
      sleeps :+= millis
      nanos += millis * 1000000L

  private def embedder(
      clock: FakeClock,
      cfg: BedrockEmbeddingConfig,
      respond: InvokeModelRequest => InvokeModelResponse
  ) = new BedrockTitanEmbedder(client(respond), cfg, clock.sleep, () => clock.nanos, () => 0.0)

  private val ok = ujson.Arr.from(Vector.fill(256)(0.5))

  test("5xx and 429 status errors are retried with jittered backoff inside the deadline") {
    val clock = FakeClock()
    var calls = 0
    val adapter = embedder(
      clock,
      config.copy(initialBackoffMillis = 100),
      { _ =>
        calls += 1
        if calls == 1 then throw ServiceUnavailableException.builder().statusCode(503).build()
        if calls == 2 then
          throw AccessDeniedException.builder().statusCode(429).message("rate").build()
        response(ok)
      }
    )
    assertEquals(adapter.embed("hello").size, 256)
    assertEquals(calls, 3)
    assertEquals(clock.sleeps, Vector(50L, 100L))
  }

  test("throttling past the attempt cap or the deadline fails clean") {
    val clock = FakeClock()
    var calls = 0
    val capped = embedder(
      clock,
      config.copy(maxAttempts = 4),
      { _ =>
        calls += 1
        throw ThrottlingException.builder().message("slow").build()
      }
    )
    intercept[ThrottlingException](capped.embed("hello"))
    assertEquals(calls, 4)
    val late = FakeClock()
    calls = 0
    val deadline = embedder(
      late,
      config.copy(
        maxAttempts = 10,
        initialBackoffMillis = 100,
        maxBackoffMillis = 400,
        totalDeadlineMillis = 250
      ),
      { _ =>
        calls += 1
        throw ThrottlingException.builder().message("slow").build()
      }
    )
    intercept[ThrottlingException](deadline.embed("hello"))
    assertEquals(calls, 3)
    assert(late.nanos / 1000000L <= 250)
  }

  test("validation and access errors are not retried") {
    var calls = 0
    val adapter = embedder(
      FakeClock(),
      config,
      { _ =>
        calls += 1
        throw AccessDeniedException.builder().statusCode(403).message("no").build()
      }
    )
    intercept[AccessDeniedException](adapter.embed("hello"))
    assertEquals(calls, 1)
  }

  test("pacing holds calls at or below the configured rate, retries included") {
    val clock = FakeClock()
    val stamps = scala.collection.mutable.ArrayBuffer.empty[Long]
    val adapter = embedder(
      clock,
      config.copy(maxRequestsPerMinute = 50),
      { _ =>
        stamps += clock.nanos
        response(ok)
      }
    )
    (1 to 120).foreach(_ => adapter.embed("hello"))
    val window = 60000000000L
    stamps.indices.foreach { i =>
      val inWindow = stamps.drop(i).takeWhile(_ < stamps(i) + window).size
      assert(inWindow <= 50, s"$inWindow calls in one minute")
    }
    assert(clock.nanos >= 119L * 1200000000L)
  }

  private def timeoutMillis(request: InvokeModelRequest): Long =
    request.overrideConfiguration().get().apiCallTimeout().get().toMillis

  test("a slow 5xx brownout ends inside the hard deadline with the 5xx cause") {
    val clock = FakeClock()
    var timeouts = Vector.empty[Long]
    val adapter = embedder(
      clock,
      config.copy(
        maxAttempts = 5,
        initialBackoffMillis = 500,
        maxBackoffMillis = 8000,
        totalDeadlineMillis = 17000
      ),
      { request =>
        val timeout = timeoutMillis(request)
        timeouts :+= timeout
        clock.nanos += timeout * 1000000L
        throw ServiceUnavailableException.builder().statusCode(503).build()
      }
    )
    intercept[ServiceUnavailableException](adapter.embed("hello"))
    assertEquals(timeouts, Vector(10000L, 6750L))
    assert(clock.nanos <= 17000L * 1000000L, s"took ${clock.nanos / 1000000L} ms")
  }

  test("the pacing wait counts toward the deadline and a refused wait takes no slot") {
    val clock = FakeClock()
    var calls = 0
    val adapter = embedder(
      clock,
      config.copy(maxRequestsPerMinute = 6, totalDeadlineMillis = 15000, maxAttempts = 5),
      { _ =>
        calls += 1
        throw ServiceUnavailableException.builder().statusCode(503).build()
      }
    )
    intercept[ServiceUnavailableException](adapter.embed("hello"))
    assertEquals(calls, 2)
    assert(clock.nanos <= 15000L * 1000000L)

    val first = FakeClock()
    var ok1 = 0
    val paced = embedder(
      first,
      config.copy(maxRequestsPerMinute = 1, totalDeadlineMillis = 5000),
      { _ =>
        ok1 += 1
        response(ok)
      }
    )
    assertEquals(paced.embed("hello").size, 256)
    intercept[ThrottlingException](paced.embed("hello"))
    assertEquals(ok1, 1)
    assertEquals(first.sleeps, Vector.empty[Long])
  }

  test("the call timeout is clamped to the time left and passed to the request") {
    var seen = Vector.empty[Long]
    val record = (request: InvokeModelRequest) =>
      seen :+= timeoutMillis(request)
      response(ok)
    embedder(FakeClock(), config.copy(totalDeadlineMillis = 3000), record).embed("hello")
    embedder(FakeClock(), config.copy(totalDeadlineMillis = 60000), record).embed("hello")
    embedder(
      FakeClock(),
      config.copy(totalDeadlineMillis = 60000, callTimeoutMillis = 4000),
      record
    ).embed("hello")
    assertEquals(seen, Vector(3000L, 10000L, 4000L))
  }

  test("one pacer reserves distinct, evenly spaced slots across threads") {
    // The clock is frozen, so every wait equals the reserved slot offset and no scheduler
    // jitter can change it: 600 per minute means slots 0, 100, 200 ... milliseconds ahead.
    val waits = new java.util.concurrent.ConcurrentLinkedQueue[java.lang.Long]()
    val adapter = new BedrockTitanEmbedder(
      client(_ => response(ok)),
      config.copy(maxRequestsPerMinute = 600),
      millis => waits.add(millis),
      () => 0L,
      () => 0.0
    )
    val threads = (1 to 4).map { _ =>
      new Thread(() => (1 to 6).foreach(_ => adapter.embed("hello")))
    }
    threads.foreach(_.start())
    threads.foreach(_.join(30000))
    val sorted = waits.toArray.map(_.asInstanceOf[java.lang.Long].longValue).sorted.toVector
    // The first slot needs no wait, so 23 of the 24 calls sleep.
    assertEquals(sorted, (1L to 23L).map(_ * 100L).toVector)
  }
