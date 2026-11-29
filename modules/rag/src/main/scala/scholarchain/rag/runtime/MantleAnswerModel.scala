package scholarchain.rag.runtime

import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8
import java.time.Duration
import java.util.concurrent.{CompletableFuture, Flow, Semaphore, TimeUnit, TimeoutException}
import java.util.concurrent.ExecutionException
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.http.{ContentStreamProvider, SdkHttpMethod, SdkHttpRequest}
import software.amazon.awssdk.http.auth.aws.signer.{AwsV4FamilyHttpSigner, AwsV4HttpSigner}
import software.amazon.awssdk.http.auth.spi.signer.SignRequest

/** The answer-model backends. Nova Lite through Converse stays the default. */
enum AnswerProvider(val wire: String):
  case BedrockConverse extends AnswerProvider("bedrock-converse")
  case BedrockMantle extends AnswerProvider("bedrock-mantle")

object AnswerProvider:
  val Default: AnswerProvider = BedrockConverse

  /** An absent switch selects the default. Any unknown value is rejected, never guessed. */
  def parse(value: Option[String]): Either[QueryIssue, AnswerProvider] =
    value match
      case None       => Right(Default)
      case Some(text) =>
        values
          .find(_.wire == text)
          .toRight(QueryIssue.InvalidRequest("unknown answer provider"))

/** The fixed Chat Completions location of the OpenAI-compatible bedrock-mantle surface. */
final class MantleEndpoint private (val chatCompletionsUri: URI):
  override def toString: String = s"MantleEndpoint($chatCompletionsUri)"

object MantleEndpoint:
  private val RegionPattern = "^[a-z]{2}(-[a-z]+)+-[0-9]$".r
  // GPT-5.6 Luna is served under /openai/v1 on bedrock-mantle, not /v1.
  private val Path = "/openai/v1/chat/completions"

  def forRegion(region: String): MantleEndpoint =
    require(RegionPattern.matches(region), "invalid AWS Region")
    new MantleEndpoint(URI.create(s"https://bedrock-mantle.$region.api.aws$Path"))

  /** Local stand-in servers only; production composes through [[forRegion]]. */
  private[runtime] def loopback(port: Int): MantleEndpoint =
    require(port > 0 && port < 65536)
    new MantleEndpoint(URI.create(s"http://127.0.0.1:$port$Path"))

/** The request body field that bounds generated tokens. */
enum MantleTokenParameter(val wire: String):
  case MaxCompletionTokens extends MantleTokenParameter("max_completion_tokens")
  case MaxTokens extends MantleTokenParameter("max_tokens")

final case class MantleAnswerConfig(
    modelId: String,
    modelVersion: String,
    endpoint: MantleEndpoint,
    timeout: Duration,
    maxInFlight: Int = 1,
    maxResponseBytes: Int = 262144,
    tokenParameter: MantleTokenParameter = MantleTokenParameter.MaxCompletionTokens,
    reasoningEffort: Option[String] = Some(MantleAnswerConfig.DefaultReasoningEffort)
):
  require(MantleAnswerConfig.ModelIdPattern.matches(modelId), "invalid model ID")
  require(QueryBounds.label(modelVersion), "invalid model version")
  require(!timeout.isZero && !timeout.isNegative && timeout.compareTo(Duration.ofSeconds(30)) <= 0)
  require(maxInFlight >= 1 && maxInFlight <= 4)
  require(maxResponseBytes >= 1024 && maxResponseBytes <= 1048576)
  require(reasoningEffort.forall(MantleAnswerConfig.ReasoningEfforts.contains))

object MantleAnswerConfig:
  /** The bedrock-mantle model ID of GPT-5.6 Luna. */
  val LunaModelId = "openai.gpt-5.6-luna"

  /** Low effort keeps reasoning tokens from consuming the small completion cap of a synthesis.
    *
    * AWS documents the `reasoning_effort` request field for GPT-6 Luna only (none, low, medium,
    * high, xhigh, max; default medium):
    * https://docs.aws.amazon.com/bedrock/latest/userguide/model-card-openai-gpt-6-luna.html The
    * GPT-5.6 Luna model card does not list it, so the first approved live smoke must confirm that
    * the endpoint accepts it for this model.
    */
  val DefaultReasoningEffort = "low"
  val ReasoningEfforts: Set[String] = Set("none", "minimal", "low", "medium", "high")
  private val ModelIdPattern = "^[a-z0-9][a-z0-9._:-]{1,127}$".r

/** Typed failures. Every failure is one fixed message, so no response body or secret escapes. */
enum MantleFailure(val message: String):
  case Saturated extends MantleFailure("Mantle synthesis is at its in-flight limit")
  case AuthFailed extends MantleFailure("Mantle synthesis request could not be authorized")
  case TimedOut extends MantleFailure("Mantle synthesis timed out")
  case TransportFailed extends MantleFailure("Mantle synthesis transport failed")
  case Throttled extends MantleFailure("Mantle synthesis was throttled")
  case Overloaded extends MantleFailure("Mantle synthesis service is unavailable")
  case Unauthorized extends MantleFailure("Mantle synthesis credentials were rejected")
  case Rejected extends MantleFailure("Mantle synthesis request was rejected")
  case Refused extends MantleFailure("Mantle synthesis model refused the request")
  case Truncated
      extends MantleFailure("Mantle synthesis output was cut off by the completion token limit")
  case Malformed extends MantleFailure("Mantle synthesis response was malformed")

  def issue: QueryIssue = QueryIssue.Unavailable(message)

final case class MantleRequest(uri: URI, headers: Map[String, String], body: String)
final case class MantleResponse(status: Int, body: String)

enum MantleTransportError:
  case TimedOut, TooLarge, Failed

/** One bounded POST. The transport never retries and never follows a redirect. */
trait MantleTransport:
  def post(
      request: MantleRequest,
      timeout: Duration,
      maxResponseBytes: Int
  ): Either[MantleTransportError, MantleResponse]

/** Adds authentication headers to one request. Implementations may throw on any failure. */
trait MantleAuth:
  def authorize(uri: URI, headers: Map[String, String], body: String): Map[String, String]

object MantleAuth:
  /** An Amazon Bedrock API key. The supplier reads it from Secrets Manager at runtime. */
  def bearer(token: () => String): MantleAuth = new BearerMantleAuth(token)

  /** SigV4 with the signing name `bedrock-mantle` and the Region of the endpoint. */
  def sigV4(credentials: AwsCredentialsProvider, region: String): MantleAuth =
    new SigV4MantleAuth(credentials, region)

  private[runtime] def regionOk(region: String): Boolean =
    "^[a-z]{2}(-[a-z]+)+-[0-9]$".r.matches(region)

private final class BearerMantleAuth(token: () => String) extends MantleAuth:
  override def authorize(
      uri: URI,
      headers: Map[String, String],
      body: String
  ): Map[String, String] =
    val value = token()
    require(
      value != null && value.nonEmpty && value.length <= 8192 &&
        value.forall(c => c > 0x20 && c < 0x7f)
    )
    headers + ("authorization" -> s"Bearer $value")

  override def toString: String = "BearerMantleAuth(redacted)"

private final class SigV4MantleAuth(credentials: AwsCredentialsProvider, region: String)
    extends MantleAuth:
  require(credentials != null && MantleAuth.regionOk(region))
  private val signer = AwsV4HttpSigner.create()

  override def authorize(
      uri: URI,
      headers: Map[String, String],
      body: String
  ): Map[String, String] =
    val builder = SdkHttpRequest
      .builder()
      .uri(uri)
      .method(SdkHttpMethod.POST)
    headers.foreach((name, value) => builder.putHeader(name, value))
    val request = SignRequest
      .builder(credentials.resolveCredentials())
      .request(builder.build())
      .payload(ContentStreamProvider.fromUtf8String(body))
      .putProperty(AwsV4FamilyHttpSigner.SERVICE_SIGNING_NAME, "bedrock-mantle")
      .putProperty(AwsV4HttpSigner.REGION_NAME, region)
      .build()
    val signed = signer.sign(request).request()
    signed.headers().asScala.iterator.map((name, values) => name.toLowerCase -> values.get(0)).toMap

  override def toString: String = "SigV4MantleAuth(redacted)"

/** JDK HTTP client transport. One deadline covers connection, headers and the whole bounded body.
  */
final class JdkMantleTransport(client: HttpClient) extends MantleTransport:
  require(client.followRedirects() == HttpClient.Redirect.NEVER, "redirects must be disabled")

  override def post(
      request: MantleRequest,
      timeout: Duration,
      maxResponseBytes: Int
  ): Either[MantleTransportError, MantleResponse] =
    val builder = HttpRequest
      .newBuilder(request.uri)
      .timeout(timeout)
      .POST(HttpRequest.BodyPublishers.ofString(request.body, UTF_8))
    request.headers
      .filterNot((name, _) => JdkMantleTransport.Restricted.contains(name.toLowerCase))
      .foreach((name, value) => builder.header(name, value))
    val pending = client.sendAsync(
      builder.build(),
      (_: HttpResponse.ResponseInfo) => new JdkMantleTransport.BoundedBody(maxResponseBytes)
    )
    try
      val response = pending.get(timeout.toMillis, TimeUnit.MILLISECONDS)
      Right(MantleResponse(response.statusCode(), new String(response.body(), UTF_8)))
    catch
      case _: TimeoutException =>
        pending.cancel(true)
        Left(MantleTransportError.TimedOut)
      case failure: ExecutionException =>
        failure.getCause match
          case _: java.net.http.HttpTimeoutException => Left(MantleTransportError.TimedOut)
          case _: JdkMantleTransport.TooLarge        => Left(MantleTransportError.TooLarge)
          case _                                     => Left(MantleTransportError.Failed)
      case _: InterruptedException =>
        pending.cancel(true)
        Thread.currentThread().interrupt()
        Left(MantleTransportError.Failed)
      case NonFatal(_) => Left(MantleTransportError.Failed)

object JdkMantleTransport:
  private val Restricted = Set("host", "content-length", "connection", "expect", "upgrade")

  def default(connectTimeout: Duration): JdkMantleTransport =
    new JdkMantleTransport(
      HttpClient
        .newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(connectTimeout)
        .build()
    )

  private final class TooLarge extends RuntimeException("response too large", null, false, false)

  private final class BoundedBody(limit: Int) extends HttpResponse.BodySubscriber[Array[Byte]]:
    private val result = new CompletableFuture[Array[Byte]]()
    private val out = new ByteArrayOutputStream()
    @volatile private var subscription: Flow.Subscription = null

    override def getBody: java.util.concurrent.CompletionStage[Array[Byte]] = result
    override def onSubscribe(s: Flow.Subscription): Unit =
      subscription = s
      s.request(Long.MaxValue)
    override def onNext(items: java.util.List[ByteBuffer]): Unit =
      items.forEach { buffer =>
        if !result.isDone then
          if out.size.toLong + buffer.remaining() > limit then
            subscription.cancel()
            result.completeExceptionally(new TooLarge)
          else
            val bytes = new Array[Byte](buffer.remaining())
            buffer.get(bytes)
            out.write(bytes)
      }
    override def onError(failure: Throwable): Unit = result.completeExceptionally(failure)
    override def onComplete(): Unit = result.complete(out.toByteArray)

/** GPT-5.6 Luna (or another OpenAI-compatible model) on the bedrock-mantle Chat Completions API.
  *
  * Same contract as [[BedrockAnswerModel]]: one bounded attempt, a typed [[QueryIssue]] on every
  * failure, no hidden retry. The synthesis agent owns the structured-output retries, and it stops
  * at once on any failure returned here. The model only proposes; claim verification checks every
  * claim against the evidence bundle.
  */
final class MantleAnswerModel(
    transport: MantleTransport,
    auth: MantleAuth,
    config: MantleAnswerConfig
) extends AnswerModel:
  override val version: String = config.modelVersion
  private val permits = new Semaphore(config.maxInFlight)

  override def complete(input: ModelInput): Either[QueryIssue, ModelReply] =
    if input.maxTokens < 1 || input.maxTokens > 8192 then
      return Left(QueryIssue.InvalidRequest("invalid synthesis token limit"))
    if !permits.tryAcquire() then return Left(MantleFailure.Saturated.issue)
    try attempt(input).left.map(_.issue)
    catch case NonFatal(_) => Left(MantleFailure.TransportFailed.issue)
    finally permits.release()

  private def attempt(input: ModelInput): Either[MantleFailure, ModelReply] =
    val body = MantleAnswerModel.requestBody(config, input)
    val base = Map("content-type" -> "application/json", "accept" -> "application/json")
    val headers =
      try auth.authorize(config.endpoint.chatCompletionsUri, base, body)
      catch case NonFatal(_) => return Left(MantleFailure.AuthFailed)
    transport
      .post(
        MantleRequest(config.endpoint.chatCompletionsUri, headers, body),
        config.timeout,
        config.maxResponseBytes
      )
      .left
      .map {
        case MantleTransportError.TimedOut => MantleFailure.TimedOut
        case MantleTransportError.TooLarge => MantleFailure.Malformed
        case MantleTransportError.Failed   => MantleFailure.TransportFailed
      }
      .flatMap(response => MantleAnswerModel.interpret(response))

object MantleAnswerModel:
  private val MaxJsonDepth = 16

  private[runtime] def requestBody(config: MantleAnswerConfig, input: ModelInput): String =
    val message = (role: String, content: String) => ujson.Obj("role" -> role, "content" -> content)
    val body = ujson.Obj(
      "model" -> config.modelId,
      "messages" -> ujson.Arr(message("system", input.instructions), message("user", input.data)),
      config.tokenParameter.wire -> input.maxTokens,
      "stream" -> false
    )
    // GPT-5 reasoning models accept only the default temperature, so none is sent.
    config.reasoningEffort.foreach(effort => body("reasoning_effort") = effort)
    ujson.write(body)

  private[runtime] def interpret(response: MantleResponse): Either[MantleFailure, ModelReply] =
    response.status match
      case 200                     => parse(response.body)
      case 429                     => Left(MantleFailure.Throttled)
      case 408 | 504               => Left(MantleFailure.TimedOut)
      case 401 | 403               => Left(MantleFailure.Unauthorized)
      case status if status >= 500 => Left(MantleFailure.Overloaded)
      case _                       => Left(MantleFailure.Rejected)

  private def parse(body: String): Either[MantleFailure, ModelReply] =
    if !depthWithin(body, MaxJsonDepth) then return Left(MantleFailure.Malformed)
    try
      val root = ujson.read(body).obj
      val choices = root("choices").arr
      if choices.size != 1 then return Left(MantleFailure.Malformed)
      val choice = choices.head.obj
      val message = choice("message").obj
      val refused = message.get("refusal").exists {
        case ujson.Str(text) => text.nonEmpty
        case ujson.Null      => false
        case _               => true
      }
      val finish = choice.get("finish_reason").collect { case ujson.Str(reason) => reason }
      if refused || finish.contains("content_filter") then return Left(MantleFailure.Refused)
      val usage = root.get("usage").collect { case value: ujson.Obj => value.value }
      def tokens(name: String): Option[Int] =
        usage
          .flatMap(_.get(name))
          .collect { case ujson.Num(n) if n.isWhole && n >= 0 && n <= 1000000 => n.toInt }
      // Reasoning fields (`reasoning_content`, `reasoning`) are never read: only `content` counts.
      // A cut-off output is a typed failure, not an empty reply that would read as a bad answer.
      if finish.contains("length") then return Left(MantleFailure.Truncated)
      val text = message.get("content") match
        case Some(ujson.Str(content)) if finish.contains("stop") => content
        // Incomplete output carries no usable structured text.
        case Some(ujson.Str(_)) | Some(ujson.Null) | None => ""
        case _                                            => return Left(MantleFailure.Malformed)
      Right(ModelReply(text, tokens("prompt_tokens"), tokens("completion_tokens")))
    catch case NonFatal(_) => Left(MantleFailure.Malformed)

  /** Bound nesting before parsing, since the recursive parser would otherwise overflow the stack.
    */
  private def depthWithin(body: String, limit: Int): Boolean =
    var depth = 0
    var inString = false
    var escaped = false
    var index = 0
    while index < body.length do
      val c = body.charAt(index)
      if inString then
        if escaped then escaped = false
        else if c == '\\' then escaped = true
        else if c == '"' then inString = false
      else if c == '"' then inString = true
      else if c == '{' || c == '[' then
        depth += 1
        if depth > limit then return false
      else if c == '}' || c == ']' then depth -= 1
      index += 1
    true
