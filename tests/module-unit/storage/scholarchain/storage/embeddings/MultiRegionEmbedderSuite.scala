package scholarchain.storage.embeddings

import java.lang.reflect.{InvocationHandler, Method, Proxy}

import software.amazon.awssdk.core.SdkBytes
import software.amazon.awssdk.core.exception.SdkServiceException
import software.amazon.awssdk.core.exception.ApiCallAttemptTimeoutException
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient
import software.amazon.awssdk.services.bedrockruntime.model.{
  InvokeModelRequest,
  AccessDeniedException,
  InvokeModelResponse,
  ThrottlingException
}

class MultiRegionEmbedderSuite extends munit.FunSuite:
  private val ok = ujson.Arr.from(Vector.fill(256)(0.5))
  private val base = BedrockEmbeddingConfig(
    dimensions = 256,
    maxRequestsPerMinute = 60,
    maxAttempts = 5,
    totalDeadlineMillis = 17000
  )

  private class FakeClock:
    var nanos = 0L
    var sleeps = Vector.empty[Long]
    def sleep(millis: Long): Unit =
      sleeps :+= millis
      nanos += millis * 1000000L

  /** A region's client: records the clock time of each call and delegates to `respond`. */
  private class Region(val name: String, clock: FakeClock, respond: Int => InvokeModelResponse):
    var stamps = Vector.empty[Long]
    val client: BedrockRuntimeClient =
      val handler = new InvocationHandler:
        override def invoke(proxy: Object, method: Method, args: Array[Object]): Object =
          method.getName match
            case "invokeModel" =>
              stamps :+= clock.nanos
              respond(stamps.size)
            case "close"       => null
            case "serviceName" => "bedrockruntime"
            case other         => throw UnsupportedOperationException(other)
      Proxy
        .newProxyInstance(
          classOf[BedrockRuntimeClient].getClassLoader,
          Array(classOf[BedrockRuntimeClient]),
          handler
        )
        .asInstanceOf[BedrockRuntimeClient]

  private def success(n: Int): InvokeModelResponse =
    InvokeModelResponse
      .builder()
      .body(SdkBytes.fromUtf8String(ujson.write(ujson.Obj("embedding" -> ok))))
      .build()

  private def throttled(n: Int): InvokeModelResponse =
    throw ThrottlingException.builder().statusCode(429).message("slow down").build()

  private def build(clock: FakeClock, cfg: BedrockEmbeddingConfig, regions: Vector[Region]) =
    new BedrockTitanEmbedder(
      regions.head.client,
      cfg,
      clock.sleep,
      () => clock.nanos,
      () => 0.0,
      regions.head.name,
      regions.tail.map(r => r.name -> r.client)
    )

  test("calls spread across regions and each region stays at or under its own rate") {
    val clock = FakeClock()
    val regions = Vector("us-east-2", "us-east-1", "us-west-2").map(Region(_, clock, success))
    val adapter = build(clock, base, regions)
    (1 to 90).foreach(_ => adapter.embed("hello"))
    assertEquals(adapter.attemptsPerRegion().values.sum, 90L)
    regions.foreach { r =>
      assertEquals(r.stamps.size, 30, r.name)
      // 60 rpm means one call per second per region, measured on the fake clock only.
      r.stamps.sliding(2).foreach(w => assert(w(1) - w(0) >= 1000000000L, r.name))
    }
    // Three regions at 1 rps each: 90 calls take about 30 s, not 90 s.
    assert(clock.nanos < 31L * 1000000000L, s"took ${clock.nanos / 1000000L} ms")
    assert(clock.nanos >= 29L * 1000000000L)
  }

  test("a throttle in one region is retried in another inside the same deadline") {
    val clock = FakeClock()
    val first = Region("us-east-2", clock, throttled)
    val second = Region("us-east-1", clock, success)
    val adapter = build(clock, base, Vector(first, second))
    assertEquals(adapter.embed("hello").size, 256)
    assertEquals(first.stamps.size, 1)
    assertEquals(second.stamps.size, 1)
    assert(clock.nanos < 17000L * 1000000L)
  }

  test("an attempt timeout is retried in another region, but not with a single region") {
    val timeout = (_: Int) => throw ApiCallAttemptTimeoutException.create(1000L)
    val clock = FakeClock()
    val slow = Region("us-east-2", clock, timeout)
    val fast = Region("us-west-2", clock, success)
    assertEquals(build(clock, base, Vector(slow, fast)).embed("hello").size, 256)
    assertEquals(fast.stamps.size, 1)
    val alone = Region("us-east-2", FakeClock(), timeout)
    intercept[ApiCallAttemptTimeoutException](
      build(FakeClock(), base, Vector(alone)).embed("hello")
    )
    assertEquals(alone.stamps.size, 1)
  }

  private def denied(n: Int): InvokeModelResponse =
    throw AccessDeniedException.builder().statusCode(403).message("no access").build()

  test("a 403 from a non-primary region retries elsewhere and the region is skipped after") {
    val clock = FakeClock()
    val primary = Region("us-east-2", clock, success)
    val noAccess = Region("us-east-1", clock, denied)
    val other = Region("us-west-2", clock, success)
    val adapter = build(clock, base, Vector(primary, noAccess, other))
    (1 to 30).foreach(_ => assertEquals(adapter.embed("hello").size, 256))
    assertEquals(noAccess.stamps.size, 1)
    assertEquals(adapter.unhealthyRegions(), Set("us-east-1"))
    assertEquals(adapter.deniedPerRegion()("us-east-1"), 1L)
    assertEquals(primary.stamps.size + other.stamps.size, 30)
    assert(clock.nanos < 17000L * 1000000L * 3)
  }

  test("a 403 from every region, or from the primary, fails fast without looping") {
    val clock = FakeClock()
    val regions = Vector("us-east-2", "us-east-1").map(Region(_, clock, denied))
    intercept[AccessDeniedException](build(clock, base, regions).embed("hello"))
    assert(regions.map(_.stamps.size).sum <= 2)
    val c2 = FakeClock()
    val primary = Region("us-east-2", c2, denied)
    val fine = Region("us-east-1", c2, success)
    val adapter = build(c2, base, Vector(primary, fine))
    intercept[AccessDeniedException](adapter.embed("hello"))
    assertEquals(primary.stamps.size, 1)
    assertEquals(adapter.unhealthyRegions(), Set.empty[String])
  }

  test("a non-AccessDenied 403 retries elsewhere without marking the region unhealthy") {
    val clock = FakeClock()
    val expired =
      (_: Int) => throw SdkServiceException.builder().statusCode(403).message("expired").build()
    val flaky = Region("us-east-1", clock, expired)
    val primary = Region("us-east-2", clock, success)
    val adapter = build(clock, base, Vector(primary, flaky))
    (1 to 10).foreach(_ => assertEquals(adapter.embed("hello").size, 256))
    assert(flaky.stamps.size >= 1)
    assertEquals(adapter.unhealthyRegions(), Set.empty[String])
    assertEquals(adapter.deniedPerRegion().values.sum, 0L)
    // Single region: the same 403 is not retried.
    val alone = Region("us-east-2", FakeClock(), expired)
    intercept[SdkServiceException](build(FakeClock(), base, Vector(alone)).embed("hello"))
    assertEquals(alone.stamps.size, 1)
  }

  test("every region throttling fails inside the hard deadline with the throttle cause") {
    val clock = FakeClock()
    val regions = Vector("us-east-2", "us-east-1").map(Region(_, clock, throttled))
    val adapter =
      build(clock, base.copy(initialBackoffMillis = 500, maxBackoffMillis = 8000), regions)
    intercept[ThrottlingException](adapter.embed("hello"))
    assert(clock.nanos <= 17000L * 1000000L, s"took ${clock.nanos / 1000000L} ms")
    assert(regions.map(_.stamps.size).sum <= base.maxAttempts)
  }

  test("a single region behaves as before and the model version does not name a region") {
    val clock = FakeClock()
    val only = Region("us-east-2", clock, success)
    val adapter = build(clock, base, Vector(only))
    (1 to 3).foreach(_ => adapter.embed("hello"))
    assertEquals(only.stamps, Vector(0L, 1000000000L, 2000000000L))
    assertEquals(adapter.modelVersion, "amazon.titan-embed-text-v2:0@v2#256")
    assertEquals(adapter.attemptsPerRegion(), Map("us-east-2" -> 3L))
    val multi =
      build(FakeClock(), base, Vector("us-east-2", "us-east-1").map(Region(_, clock, success)))
    assertEquals(multi.modelVersion, adapter.modelVersion)
  }

  test("region lists refuse empty, duplicate and malformed names; blank means the default") {
    assertEquals(EmbeddingRegions.parse(""), Right(Vector("us-east-2")))
    assertEquals(
      EmbeddingRegions.parse("us-east-2, us-east-1,us-west-2"),
      Right(Vector("us-east-2", "us-east-1", "us-west-2"))
    )
    assert(EmbeddingRegions.validate(Vector.empty).isLeft)
    assert(EmbeddingRegions.parse("us-east-2,us-east-2").isLeft)
    assert(EmbeddingRegions.parse("us-east-2,,us-west-2").isLeft)
    assert(EmbeddingRegions.parse("US-EAST-1").isLeft)
    assert(EmbeddingRegions.parse("us-east-2;us-west-2").isLeft)
    assert(EmbeddingRegions.parse("us-east-2,../x").isLeft)
    val clock = FakeClock()
    val dup = Region("us-east-2", clock, success)
    intercept[IllegalArgumentException](
      build(clock, base, Vector(dup, Region("us-east-2", clock, success)))
    )
  }
