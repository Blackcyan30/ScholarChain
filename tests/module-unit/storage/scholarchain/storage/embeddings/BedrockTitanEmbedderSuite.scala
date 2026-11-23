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
  ThrottlingException,
  ValidationException
}

class BedrockTitanEmbedderSuite extends munit.FunSuite:
  private val config = BedrockEmbeddingConfig(dimensions = 256, maxInputBytes = 10)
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
      millis => delays :+= millis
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
      _ => ()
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
      _ => ()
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
