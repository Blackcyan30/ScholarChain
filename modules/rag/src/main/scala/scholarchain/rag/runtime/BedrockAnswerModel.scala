package scholarchain.rag.runtime

import java.time.Duration
import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*
import scala.util.control.NonFatal

import software.amazon.awssdk.awscore.AwsRequestOverrideConfiguration
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.retries.StandardRetryStrategy
import software.amazon.awssdk.services.bedrockruntime.{
  BedrockRuntimeClient,
  BedrockRuntimeClientBuilder
}
import software.amazon.awssdk.services.bedrockruntime.model.*

final case class BedrockAnswerConfig(modelId: String, modelVersion: String, timeout: Duration):
  require(QueryBounds.text(modelId, 2048) && QueryBounds.label(modelVersion))
  require(!timeout.isZero && !timeout.isNegative && timeout.compareTo(Duration.ofSeconds(30)) <= 0)

/** Inject a client with one SDK attempt. The synthesis agent owns structured-output retries. */
final class BedrockAnswerModel(client: BedrockRuntimeClient, config: BedrockAnswerConfig)
    extends AnswerModel:
  require(
    client
      .serviceClientConfiguration()
      .overrideConfiguration()
      .retryStrategy()
      .toScala
      .exists(_.maxAttempts() == 1),
    "Bedrock answer client must use one SDK attempt"
  )

  override val version: String = config.modelVersion

  override def complete(input: ModelInput): Either[QueryIssue, ModelReply] =
    if input.maxTokens < 1 || input.maxTokens > 8192 then
      return Left(QueryIssue.InvalidRequest("invalid synthesis token limit"))
    try
      val request = ConverseRequest
        .builder()
        .modelId(config.modelId)
        .system(SystemContentBlock.builder().text(input.instructions).build())
        .messages(
          Message
            .builder()
            .role(ConversationRole.USER)
            .content(ContentBlock.builder().text(input.data).build())
            .build()
        )
        .inferenceConfig(
          InferenceConfiguration
            .builder()
            .maxTokens(input.maxTokens)
            .temperature(0.0f)
            .build()
        )
        .overrideConfiguration(
          AwsRequestOverrideConfiguration
            .builder()
            .apiCallTimeout(config.timeout)
            .apiCallAttemptTimeout(config.timeout)
            .build()
        )
        .build()
      val response = client.converse(request)
      val text = for
        output <- Option(response.output()) if response.stopReason() == StopReason.END_TURN
        message <- Option(output.message()) if message.role() == ConversationRole.ASSISTANT
        blocks = message.content().asScala
        if blocks.size == 1 && blocks.head.`type`() == ContentBlock.Type.TEXT
        content <- Option(blocks.head.text())
      yield content
      val usage = Option(response.usage())
      Right(
        ModelReply(
          text.getOrElse(""),
          usage.flatMap(tokens => Option(tokens.inputTokens()).map(_.intValue)),
          usage.flatMap(tokens => Option(tokens.outputTokens()).map(_.intValue))
        )
      )
    catch case NonFatal(_) => Left(QueryIssue.Unavailable("Bedrock synthesis request failed"))

object BedrockAnswerModel:
  /** Apply this configuration to the caller-owned client builder before injecting the client. */
  def singleAttempt(builder: BedrockRuntimeClientBuilder): BedrockRuntimeClientBuilder =
    val original = Option(builder.overrideConfiguration())
      .getOrElse(ClientOverrideConfiguration.builder().build())
    val strategy = StandardRetryStrategy.builder().maxAttempts(1).build()
    builder.overrideConfiguration(original.toBuilder.retryStrategy(strategy).build())
