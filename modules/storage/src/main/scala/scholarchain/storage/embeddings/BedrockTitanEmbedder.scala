package scholarchain.storage.embeddings

import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

import scala.util.control.NonFatal

import software.amazon.awssdk.awscore.AwsRequestOverrideConfiguration
import software.amazon.awssdk.core.SdkBytes
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.core.exception.SdkServiceException
import software.amazon.awssdk.retries.StandardRetryStrategy
import software.amazon.awssdk.services.bedrockruntime.{
  BedrockRuntimeClient,
  BedrockRuntimeClientBuilder
}
import software.amazon.awssdk.services.bedrockruntime.model.{
  InvokeModelRequest,
  ThrottlingException
}

/** Configuration for the Titan Text Embeddings V2 request format. */
final case class BedrockEmbeddingConfig(
    modelId: String = "amazon.titan-embed-text-v2:0",
    revision: String = "v2",
    dimensions: Int = 1024,
    maxInputBytes: Int = 8192,
    maxAttempts: Int = 3,
    initialBackoffMillis: Long = 100,
    maxBackoffMillis: Long = 1000,
    totalDeadlineMillis: Long = 60000,
    maxRequestsPerMinute: Int = 50,
    callTimeoutMillis: Long = 10000
):
  private val token = "[A-Za-z0-9][A-Za-z0-9._:/-]*"
  require(modelId != null && modelId.matches(token), "invalid model ID")
  require(revision != null && revision.matches(token), "invalid model revision")
  require(Set(256, 512, 1024).contains(dimensions), "unsupported Titan dimensions")
  require(maxInputBytes > 0 && maxInputBytes <= 50000, "invalid input byte limit")
  require(maxAttempts > 0, "maxAttempts must be positive")
  require(initialBackoffMillis > 0 && maxBackoffMillis >= initialBackoffMillis)
  require(totalDeadlineMillis > 0, "totalDeadlineMillis must be positive")
  require(callTimeoutMillis > 0, "callTimeoutMillis must be positive")
  require(maxRequestsPerMinute >= 0, "maxRequestsPerMinute must not be negative (0 disables)")

/** Spaces calls at least 60000 / rate milliseconds apart in this process; 0 disables pacing. */
private[embeddings] final class RequestPacer(
    requestsPerMinute: Int,
    nanoTime: () => Long,
    sleep: Long => Unit
):
  private val intervalNanos =
    if requestsPerMinute <= 0 then 0L else 60000000000L / requestsPerMinute
  private var nextSlot = Long.MinValue

  /** Takes the next slot and waits for it, unless the wait would pass `deadlineNanos`.
    *
    * A refused request reserves no slot, so a caller that gives up never delays other threads.
    */
  def acquire(deadlineNanos: Long): Boolean =
    if intervalNanos <= 0 then true
    else
      val waitNanos = synchronized {
        val now = nanoTime()
        val slot = if nextSlot == Long.MinValue then now else math.max(now, nextSlot)
        if slot - now > deadlineNanos - now then -1L
        else
          nextSlot = slot + intervalNanos
          slot - now
      }
      if waitNanos < 0 then false
      else
        if waitNanos > 0 then sleep((waitNanos + 999999L) / 1000000L)
        true

/** Titan V2 adapter: paced calls, bounded jittered retry of throttling and 5xx only.
  *
  * `totalDeadlineMillis` is a hard bound on one embed: no pacing wait or backoff is started, and no
  * call is started, unless it can finish inside it. Each call's SDK timeout is clamped to the time
  * left. When the deadline stops a retry the last throttling or 5xx error is thrown; when the first
  * pacing slot is too far away a local `ThrottlingException` is thrown.
  *
  * Every attempt, including a retry, takes a pacing slot. Validation, access and malformed response
  * errors are never retried.
  */
final class BedrockTitanEmbedder private[embeddings] (
    client: BedrockRuntimeClient,
    config: BedrockEmbeddingConfig,
    sleep: Long => Unit = millis => Thread.sleep(millis),
    nanoTime: () => Long = () => System.nanoTime(),
    random: () => Double = () => java.util.concurrent.ThreadLocalRandom.current().nextDouble()
) extends Embedder,
      AutoCloseable:
  require(client != null && config != null && sleep != null)
  require(nanoTime != null && random != null)
  private val pacer = new RequestPacer(config.maxRequestsPerMinute, nanoTime, sleep)
  private val closed = new AtomicBoolean(false)
  private val MinCallMillis = 100L

  override val modelVersion: String = s"${config.modelId}@${config.revision}#${config.dimensions}"

  override def close(): Unit =
    if closed.compareAndSet(false, true) then client.close()

  override def embed(normalizedText: String): Vector[Float] = embedCounted(normalizedText, () => ())

  override def embedCounted(normalizedText: String, onAttempt: () => Unit): Vector[Float] =
    require(!closed.get(), "embedder is closed")
    require(onAttempt != null, "attempt callback is required")
    require(normalizedText != null && normalizedText.nonEmpty, "text must not be empty")
    require(StandardCharsets.UTF_8.newEncoder().canEncode(normalizedText), "invalid UTF-16")
    require(Normalizer.isNormalized(normalizedText, Normalizer.Form.NFC), "text must be NFC")
    require(normalizedText.codePointCount(0, normalizedText.length) <= 50000, "text too long")
    require(
      normalizedText.getBytes(StandardCharsets.UTF_8).length <= config.maxInputBytes,
      "text exceeds configured byte limit"
    )

    val body = ujson.Obj(
      "inputText" -> ujson.Str(normalizedText),
      "dimensions" -> ujson.Num(config.dimensions),
      "normalize" -> ujson.Bool(true),
      "embeddingTypes" -> ujson.Arr(ujson.Str("float"))
    )
    val started = nanoTime()
    val deadline = started + config.totalDeadlineMillis * 1000000L
    def remainingMillis: Long = (deadline - nanoTime()) / 1000000L
    var attempt = 0
    var delay = config.initialBackoffMillis
    var last: Option[SdkServiceException] = None
    def giveUp(): Nothing =
      throw last.getOrElse(
        ThrottlingException
          .builder()
          .message("local pacing wait exceeds the embedding deadline")
          .build()
      )
    while true do
      if !pacer.acquire(deadline) then giveUp()
      val remaining = remainingMillis
      if remaining < MinCallMillis then giveUp()
      val timeout = math.min(config.callTimeoutMillis, remaining)
      val request = InvokeModelRequest
        .builder()
        .modelId(config.modelId)
        .contentType("application/json")
        .accept("application/json")
        .body(SdkBytes.fromUtf8String(ujson.write(body)))
        .overrideConfiguration(
          AwsRequestOverrideConfiguration
            .builder()
            .apiCallTimeout(Duration.ofMillis(timeout))
            .apiCallAttemptTimeout(Duration.ofMillis(timeout))
            .build()
        )
        .build()
      attempt += 1
      onAttempt()
      try return decode(client.invokeModel(request).body().asUtf8String())
      catch
        case e: SdkServiceException if retryable(e) && attempt < config.maxAttempts =>
          last = Some(e)
          val jittered = math.max(1L, (delay * (0.5 + 0.5 * random())).toLong)
          if jittered + MinCallMillis > remainingMillis then throw e
          sleep(jittered)
          delay = if delay > config.maxBackoffMillis / 2 then config.maxBackoffMillis
          else math.min(config.maxBackoffMillis, delay * 2)
    throw new IllegalStateException("unreachable")

  private def retryable(e: SdkServiceException): Boolean =
    e.isInstanceOf[ThrottlingException] || e.statusCode() == 429 || e.statusCode() >= 500

  private def decode(body: String): Vector[Float] =
    try
      val result = ujson.read(body)("embedding").arr.toVector.map { value =>
        val number = value.num
        require(java.lang.Double.isFinite(number), "non-finite embedding value")
        val float = number.toFloat
        require(java.lang.Float.isFinite(float), "embedding value outside float range")
        float
      }
      require(result.size == config.dimensions, "embedding dimension mismatch")
      result
    catch case NonFatal(e) => throw IllegalArgumentException("invalid Titan embedding response", e)

object BedrockTitanEmbedder:
  /** Builds from the supplied SDK builder while limiting each invoke to one SDK attempt. */
  def create(
      builder: BedrockRuntimeClientBuilder,
      config: BedrockEmbeddingConfig
  ): BedrockTitanEmbedder =
    require(builder != null && config != null)
    val retries = StandardRetryStrategy.builder().maxAttempts(1).build()
    val original = Option(builder.overrideConfiguration())
      .getOrElse(ClientOverrideConfiguration.builder().build())
    val overrideConfig = original.toBuilder.retryStrategy(retries).build()
    val client = builder.overrideConfiguration(overrideConfig).build()
    new BedrockTitanEmbedder(client, config)
