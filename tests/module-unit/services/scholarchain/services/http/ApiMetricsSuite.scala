package scholarchain.services.http

import java.io.{ByteArrayOutputStream, PrintStream}
import java.nio.charset.StandardCharsets.UTF_8
import scala.collection.mutable.ArrayBuffer

class ApiMetricsSuite extends munit.FunSuite:
  private final class Recorder extends MetricSink:
    val seen = ArrayBuffer.empty[Metric]
    def record(metrics: Vector[Metric]): Unit = seen ++= metrics

  private def dispatcher(sink: MetricSink, outcome: () => Either[ApiError, ujson.Obj]) =
    new ApiDispatcher(
      Some(new QueryRoutes:
        def submit(request: QuerySubmission, context: RequestContext) = Left(ApiError.Internal)
        def job(id: String, context: RequestContext) = outcome()
        def result(id: String, context: RequestContext) = outcome()),
      None,
      None,
      None,
      new Authorization:
        val challenge = "Bearer"
        def authorize(credentials: String, route: RouteAccess) =
          if credentials == "good" then Right(Caller("s", "t")) else Left(ApiError.Unauthorized)
      ,
      Operations(() => false),
      HttpLimits(),
      sink
    )

  private def get(path: String, auth: Boolean = true): HttpRequest =
    HttpRequest(
      "GET",
      path,
      None,
      if auth then Map("Authorization" -> Vector("good")) else Map.empty,
      _ => Right(Array.emptyByteArray)
    )

  test("5xx responses emit ApiErrors once with value 1 and unit Count") {
    val sink = new Recorder
    val api = dispatcher(sink, () => Left(ApiError.DownstreamFailure))
    assertEquals(api.dispatch(get("/v1/jobs/j1")).status, 502)
    assertEquals(sink.seen.toVector, Vector(Metric("ApiErrors", 1, "Count")))
  }

  test("an unexpected exception maps to a 500 and counts as ApiErrors") {
    val sink = new Recorder
    val api = dispatcher(sink, () => throw new IllegalStateException("private detail"))
    assertEquals(api.dispatch(get("/v1/jobs/j1")).status, 500)
    assertEquals(sink.seen.toVector, Vector(Metric("ApiErrors", 1, "Count")))
  }

  test("typed 4xx errors emit no metric at all") {
    val sink = new Recorder
    val api = dispatcher(sink, () => Right(ujson.Obj()))
    assertEquals(api.dispatch(get("/v1/jobs/j1", auth = false)).status, 401)
    assertEquals(api.dispatch(get("/nowhere")).status, 404)
    assertEquals(sink.seen.size, 0)
  }

  test("successes and readiness probe failures emit nothing") {
    val sink = new Recorder
    val api = dispatcher(sink, () => Right(ujson.Obj("state" -> "ok")))
    assertEquals(api.dispatch(get("/v1/jobs/j1")).status, 200)
    assertEquals(api.dispatch(get("/readyz", auth = false)).status, 503)
    assertEquals(api.dispatch(get("/healthz", auth = false)).status, 200)
    assertEquals(sink.seen.size, 0)
  }

  test("a failing sink never changes the response") {
    val api = dispatcher(_ => throw new IllegalStateException("sink"), () => Left(ApiError.Timeout))
    assertEquals(api.dispatch(get("/v1/jobs/j1")).status, 504)
  }

  test("EMF output uses the ScholarChain namespace and Environment dimension the alarm reads") {
    val bytes = new ByteArrayOutputStream()
    new EmfMetricSink("course", new PrintStream(bytes, true, UTF_8))
      .record(Vector(Metric("ApiErrors", 1, "Count")))
    val line = ujson.read(new String(bytes.toByteArray, UTF_8).trim)
    val directive = line("_aws")("CloudWatchMetrics")(0)
    assertEquals(directive("Namespace").str, "ScholarChain")
    assertEquals(
      directive("Dimensions").arr.map(_.arr.map(_.str).toList).toList,
      List(List("Environment"))
    )
    assertEquals(directive("Metrics")(0)("Name").str, "ApiErrors")
    assertEquals(directive("Metrics")(0)("Unit").str, "Count")
    assertEquals(line("Environment").str, "course")
    assertEquals(line("ApiErrors").num, 1.0)
    assert(line("_aws")("Timestamp").num > 0)
    assert(!new String(bytes.toByteArray, UTF_8).contains("\"Timestamp\":\""))
  }
