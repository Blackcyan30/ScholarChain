package scholarchain.storage.embeddings

import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.concurrent.atomic.AtomicBoolean

import scala.util.control.NonFatal

import software.amazon.awssdk.core.SdkBytes
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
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
    maxBackoffMillis: Long = 1000
):
  private val token = "[A-Za-z0-9][A-Za-z0-9._:/-]*"
  require(modelId != null && modelId.matches(token), "invalid model ID")
  require(revision != null && revision.matches(token), "invalid model revision")
  require(Set(256, 512, 1024).contains(dimensions), "unsupported Titan dimensions")
  require(maxInputBytes > 0 && maxInputBytes <= 50000, "invalid input byte limit")
  require(maxAttempts > 0, "maxAttempts must be positive")
  require(initialBackoffMillis > 0 && maxBackoffMillis >= initialBackoffMillis)

/** Titan V2 adapter with a single SDK attempt per bounded adapter attempt. */
final class BedrockTitanEmbedder private[embeddings] (
    client: BedrockRuntimeClient,
    config: BedrockEmbeddingConfig,
    sleep: Long => Unit = millis => Thread.sleep(millis)
) extends Embedder,
      AutoCloseable:
  require(client != null && config != null && sleep != null)
  private val closed = new AtomicBoolean(false)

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
    val request = InvokeModelRequest
      .builder()
      .modelId(config.modelId)
      .contentType("application/json")
      .accept("application/json")
      .body(SdkBytes.fromUtf8String(ujson.write(body)))
      .build()
    var attempt = 1
    var delay = config.initialBackoffMillis
    while attempt < config.maxAttempts do
      try
        onAttempt()
        return decode(client.invokeModel(request).body().asUtf8String())
      catch
        case _: ThrottlingException =>
          sleep(delay)
          delay = if delay > config.maxBackoffMillis / 2 then config.maxBackoffMillis
          else math.min(config.maxBackoffMillis, delay * 2)
          attempt += 1
    onAttempt()
    decode(client.invokeModel(request).body().asUtf8String())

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
