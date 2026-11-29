package scholarchain.services.http

enum ApiError(val status: Int, val code: String, val message: String, val retryable: Boolean):
  case InvalidRequest extends ApiError(400, "INVALID_REQUEST", "Invalid request.", false)
  case Unauthorized extends ApiError(401, "UNAUTHORIZED", "Authentication is required.", false)
  case Forbidden extends ApiError(403, "FORBIDDEN", "Permission is required.", false)
  case NotFound extends ApiError(404, "NOT_FOUND", "Resource was not found.", false)
  case MethodNotAllowed extends ApiError(405, "METHOD_NOT_ALLOWED", "Method is not allowed.", false)
  case IdempotencyConflict
      extends ApiError(
        409,
        "IDEMPOTENCY_CONFLICT",
        "Idempotency key conflicts with a request.",
        false
      )
  case IncompatibleState
      extends ApiError(409, "INCOMPATIBLE_STATE", "Operation is unavailable in this state.", false)
  case PayloadTooLarge
      extends ApiError(413, "PAYLOAD_TOO_LARGE", "Request body is too large.", false)
  case UnsupportedMediaType
      extends ApiError(415, "UNSUPPORTED_MEDIA_TYPE", "Expected uncompressed UTF-8 JSON.", false)
  case UnsupportedConstraint
      extends ApiError(422, "UNSUPPORTED_CONSTRAINT", "A request constraint is unsupported.", false)
  case UnsupportedRetrievalMode
      extends ApiError(422, "UNSUPPORTED_RETRIEVAL_MODE", "Retrieval mode is unsupported.", false)
  case RateLimited extends ApiError(429, "RATE_LIMITED", "Request limit was reached.", true)
  case Internal extends ApiError(500, "INTERNAL_ERROR", "Internal service error.", false)
  case DownstreamFailure
      extends ApiError(502, "DOWNSTREAM_FAILURE", "A dependency request failed.", true)
  case NotReady extends ApiError(503, "NOT_READY", "Service is not ready.", true)
  case Unavailable extends ApiError(503, "UNAVAILABLE", "Service is temporarily unavailable.", true)
  case Timeout extends ApiError(504, "TIMEOUT", "Request timed out.", true)

  def document(requestId: String, traceId: String): ujson.Obj =
    ujson.Obj(
      "error" -> code,
      "message" -> message,
      "requestId" -> requestId,
      "traceId" -> traceId,
      "retryable" -> retryable
    )

enum ApiSuccess(val status: Int, val document: ujson.Obj):
  case Ok(body: ujson.Obj) extends ApiSuccess(200, body)
  case Accepted(body: ujson.Obj) extends ApiSuccess(202, body)

enum RouteAccess:
  case Query, Job, JobResult, Evidence, QueryEvidence, GraphNode, GraphNeighbors, Explain, Metrics

final case class Caller(subject: String, tenant: String)

/** `storedFailure` is set by a route that answers with a failure already stored by an earlier
  * request, so the dispatcher does not count the same failure again for each replay. It is a body
  * field, so it takes no part in equality.
  */
final case class RequestContext(caller: Caller, requestId: String, traceId: String):
  val storedFailure: java.util.concurrent.atomic.AtomicBoolean =
    new java.util.concurrent.atomic.AtomicBoolean(false)

/** Verify credentials and permissions for the named operation. Application ports can use Caller for
  * resource-level authorization.
  */
trait Authorization:
  def challenge: String
  def authorize(credentials: String, route: RouteAccess): Either[ApiError, Caller]

final case class QuerySubmission(document: ujson.Obj, idempotencyKey: Option[String])

trait QueryRoutes:
  def submit(request: QuerySubmission, context: RequestContext): Either[ApiError, ApiSuccess]
  def job(id: String, context: RequestContext): Either[ApiError, ujson.Obj]
  def result(id: String, context: RequestContext): Either[ApiError, ujson.Obj]

trait EvidenceRoutes:
  def evidence(id: String, context: RequestContext): Either[ApiError, ujson.Obj]
  def queryEvidence(id: String, context: RequestContext): Either[ApiError, ujson.Obj]

trait GraphRoutes:
  def node(id: String, context: RequestContext): Either[ApiError, ujson.Obj]
  def neighbors(
      id: String,
      parameters: Map[String, Vector[String]],
      context: RequestContext
  ): Either[ApiError, ujson.Obj]

trait ExplainRoutes:
  def explain(id: String, context: RequestContext): Either[ApiError, ujson.Obj]

/** The readiness check and optional, authorized metrics snapshot come from composition. */
final case class Operations(
    ready: () => Boolean,
    metrics: Option[() => Either[ApiError, ujson.Obj]] = None
)

final case class HttpLimits(
    maxRequestBytes: Int = 64 * 1024,
    maxResponseBytes: Int = 1024 * 1024,
    maxJsonDepth: Int = 24
):
  require(maxRequestBytes >= 2 && maxRequestBytes <= 1024 * 1024)
  require(maxResponseBytes >= 256 && maxResponseBytes <= 16 * 1024 * 1024)
  require(maxJsonDepth >= 1 && maxJsonDepth <= 32)

/** The body source must return at most the requested number of bytes or a typed error. */
final case class HttpRequest(
    method: String,
    rawPath: String,
    rawQuery: Option[String],
    headers: Map[String, Vector[String]],
    body: Int => Either[ApiError, Array[Byte]]
):
  private[http] def header(name: String): Vector[String] =
    headers.iterator
      .collect { case (key, values) if key.equalsIgnoreCase(name) => values }
      .flatten
      .toVector

final case class HttpResponse(status: Int, headers: Map[String, String], body: Array[Byte])
