package scholarchain.services.http

import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference
import scala.util.control.NonFatal

final class ApiDispatcher private[services] (
    queries: Option[QueryRoutes],
    evidence: Option[EvidenceRoutes],
    graph: Option[GraphRoutes],
    explain: Option[ExplainRoutes],
    authorization: Authorization,
    operations: Operations,
    limits: HttpLimits,
    metrics: MetricSink = MetricSink.Noop
):
  def this(
      queries: QueryRoutes,
      evidence: EvidenceRoutes,
      graph: GraphRoutes,
      explain: ExplainRoutes,
      authorization: Authorization,
      operations: Operations,
      limits: HttpLimits
  ) = this(
    Some(queries),
    Some(evidence),
    Some(graph),
    Some(explain),
    authorization,
    operations,
    limits
  )

  def this(
      queries: QueryRoutes,
      evidence: EvidenceRoutes,
      graph: GraphRoutes,
      explain: ExplainRoutes,
      authorization: Authorization,
      operations: Operations
  ) = this(queries, evidence, graph, explain, authorization, operations, HttpLimits())

  private type Result = Either[ApiError, ApiSuccess]
  private val challenge = authorization.challenge
  require(challenge.matches("[a-zA-Z][a-zA-Z0-9_-]{0,31}"), "expected an authentication scheme")

  private sealed trait Endpoint:
    def method: String

  private case class PublicEndpoint(run: () => Result) extends Endpoint:
    val method = "GET"

  private case class ProtectedEndpoint(
      method: String,
      access: RouteAccess,
      run: (HttpRequest, RequestContext) => Result
  ) extends Endpoint

  def dispatch(request: HttpRequest): HttpResponse =
    dispatch(request, probe => probe())

  private[http] def dispatch(
      request: HttpRequest,
      checkReadiness: (() => Boolean) => Boolean
  ): HttpResponse =
    val requestId = s"req-${UUID.randomUUID()}"
    val traceId = s"trace-${UUID.randomUUID()}"
    val headers = Map(
      "Content-Type" -> "application/json; charset=utf-8",
      "Cache-Control" -> "no-store",
      "X-Content-Type-Options" -> "nosniff",
      "X-Request-Id" -> requestId,
      "X-Trace-Id" -> traceId
    )

    val stored = new AtomicReference[RequestContext]()

    def failure(error: ApiError, extra: Map[String, String] = Map.empty): HttpResponse =
      val authHeader =
        if error == ApiError.Unauthorized then Map("WWW-Authenticate" -> challenge) else Map.empty
      if !Option(stored.get()).exists(_.storedFailure.get()) then recordError(error)
      HttpResponse(
        error.status,
        headers ++ extra ++ authHeader,
        HttpJson.encode(error.document(requestId, traceId), limits.maxResponseBytes)
      )

    try
      if request.rawPath.length > 2048 || request.rawQuery.exists(_.length > 4096) then
        failure(ApiError.InvalidRequest)
      else
        endpoint(request.rawPath, checkReadiness) match
          case None                                          => failure(ApiError.NotFound)
          case Some(route) if request.method != route.method =>
            failure(ApiError.MethodNotAllowed, Map("Allow" -> route.method))
          case Some(route) =>
            run(route, request, requestId, traceId, stored) match
              case Left(error)    => failure(error)
              case Right(success) =>
                HttpResponse(
                  success.status,
                  headers,
                  HttpJson.encode(success.document, limits.maxResponseBytes)
                )
    catch
      case _: TimeoutException | _: SocketTimeoutException => failure(ApiError.Timeout)
      case NonFatal(_)                                     => failure(ApiError.Internal)

  /** Server-side failures feed the `ApiErrors` alarm. Client errors are not metered, so scanner
    * traffic costs nothing. Readiness probe failures are not counted, so a load balancer probe
    * cannot trip the alarm.
    */
  private def recordError(error: ApiError): Unit =
    if error.status >= 500 && error != ApiError.NotReady then
      try metrics.record(Vector(Metric(MetricSink.Names.ApiErrors, 1, "Count")))
      catch case NonFatal(_) => ()

  private def endpoint(
      path: String,
      checkReadiness: (() => Boolean) => Boolean
  ): Option[Endpoint] =
    def byId(
        raw: String,
        access: RouteAccess,
        handler: (String, RequestContext) => Either[ApiError, ujson.Obj]
    ): ProtectedEndpoint =
      ProtectedEndpoint("GET", access, (_, context) => id(raw).flatMap(handler(_, context)).map(ok))

    path.split("/", -1).toList match
      case "" :: "healthz" :: Nil =>
        Some(PublicEndpoint(() => Right(ok(ujson.Obj("status" -> "ok")))))
      case "" :: "readyz" :: Nil =>
        Some(PublicEndpoint(() =>
          val ready =
            try checkReadiness(operations.ready)
            catch case NonFatal(_) => false
          Either.cond(ready, ok(ujson.Obj("status" -> "ready")), ApiError.NotReady)
        ))
      case "" :: "metrics" :: Nil =>
        operations.metrics.map(fetch =>
          ProtectedEndpoint("GET", RouteAccess.Metrics, (_, _) => fetch().map(ok))
        )
      case "" :: "v1" :: "query" :: Nil =>
        queries.map(routes =>
          ProtectedEndpoint(
            "POST",
            RouteAccess.Query,
            (request, context) =>
              HttpJson.submission(request, limits).flatMap(routes.submit(_, context))
          )
        )
      case "" :: "v1" :: "jobs" :: raw :: Nil =>
        queries.map(routes => byId(raw, RouteAccess.Job, routes.job))
      case "" :: "v1" :: "jobs" :: raw :: "result" :: Nil =>
        queries.map(routes => byId(raw, RouteAccess.JobResult, routes.result))
      case "" :: "v1" :: "evidence" :: raw :: Nil =>
        evidence.map(routes => byId(raw, RouteAccess.Evidence, routes.evidence))
      case "" :: "v1" :: "queries" :: raw :: "evidence" :: Nil =>
        evidence.map(routes => byId(raw, RouteAccess.QueryEvidence, routes.queryEvidence))
      case "" :: "v1" :: "graph" :: "nodes" :: raw :: Nil =>
        graph.map(routes => byId(raw, RouteAccess.GraphNode, routes.node))
      case "" :: "v1" :: "graph" :: "nodes" :: raw :: "neighbors" :: Nil =>
        graph.map(routes =>
          ProtectedEndpoint(
            "GET",
            RouteAccess.GraphNeighbors,
            (request, context) =>
              for
                nodeId <- id(raw)
                parameters <- queryParameters(request.rawQuery)
                result <- routes.neighbors(nodeId, parameters, context)
              yield ok(result)
          )
        )
      case "" :: "v1" :: "explain" :: raw :: Nil =>
        explain.map(routes => byId(raw, RouteAccess.Explain, routes.explain))
      case _ => None

  private def run(
      route: Endpoint,
      request: HttpRequest,
      requestId: String,
      traceId: String,
      stored: AtomicReference[RequestContext]
  ): Result =
    def suitableRequest(access: Option[RouteAccess]): Either[ApiError, Unit] =
      if request.rawQuery.exists(_.nonEmpty) && !access.contains(RouteAccess.GraphNeighbors) then
        Left(ApiError.InvalidRequest)
      else if route.method == "GET" then HttpJson.checkEmptyBody(request)
      else Right(())

    route match
      case PublicEndpoint(run)               => suitableRequest(None).flatMap(_ => run())
      case ProtectedEndpoint(_, access, run) =>
        for
          caller <- authorize(request, access)
          _ <- suitableRequest(Some(access))
          context = RequestContext(caller, requestId, traceId)
          _ = stored.set(context)
          result <- run(request, context)
        yield result

  private def authorize(request: HttpRequest, access: RouteAccess): Either[ApiError, Caller] =
    request.header("Authorization") match
      case Vector(value)
          if value.length <= 8192 && value.trim.nonEmpty && value
            .forall(c => c >= ' ' && c <= '~') =>
        authorization.authorize(value, access)
      case _ => Left(ApiError.Unauthorized)

  private def id(raw: String): Either[ApiError, String] =
    HttpJson.decodeComponent(raw, plusAsSpace = false).flatMap { value =>
      Either.cond(
        value.nonEmpty && value.length <= 256 && value == value.trim && value != "." && value != "..",
        value,
        ApiError.InvalidRequest
      )
    }

  private def queryParameters(raw: Option[String]): Either[ApiError, Map[String, Vector[String]]] =
    val parts = raw.filter(_.nonEmpty).fold(Array.empty[String])(_.split("&", -1))
    if parts.length > 16 then Left(ApiError.InvalidRequest)
    else
      parts.foldLeft[Either[ApiError, Map[String, Vector[String]]]](Right(Map.empty)) {
        (acc, pair) =>
          for
            result <- acc
            field <- pair.split("=", 2) match
              case Array(key, value) =>
                for
                  k <- HttpJson.decodeComponent(key, plusAsSpace = true)
                  v <- HttpJson.decodeComponent(value, plusAsSpace = true)
                  _ <- Either.cond(k.nonEmpty, (), ApiError.InvalidRequest)
                yield k -> v
              case _ => Left(ApiError.InvalidRequest)
            (key, value) = field
          yield result.updated(key, result.getOrElse(key, Vector.empty) :+ value)
      }

  private def ok(document: ujson.Obj): ApiSuccess = ApiSuccess.Ok(document)
