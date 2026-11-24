package scholarchain.entityresolution

import java.time.Duration
import software.amazon.awssdk.awscore.AwsRequestOverrideConfiguration
import software.amazon.awssdk.core.exception.SdkException
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient
import software.amazon.awssdk.services.bedrockruntime.model.{
  ContentBlock,
  ConversationRole,
  ConverseRequest,
  InferenceConfiguration,
  Message,
  StopReason,
  SystemContentBlock
}

/** A text-only Converse adapter. The caller owns the SDK client and its retry configuration.
  */
final class BedrockAdjudicationPort(
    modelId: String,
    client: BedrockRuntimeClient
) extends AdjudicationPort:
  require(modelId != null && !modelId.isBlank && modelId == modelId.trim, "model ID is required")
  require(client != null, "Bedrock client is required")

  private val inference = InferenceConfiguration.builder().maxTokens(512).temperature(0.0f).build()
  private val timeouts = AwsRequestOverrideConfiguration
    .builder()
    .apiCallTimeout(Duration.ofSeconds(15))
    .apiCallAttemptTimeout(Duration.ofSeconds(10))
    .build()

  override def complete(prompt: AdjudicationPrompt, evidenceJson: String): Either[String, String] =
    val evidence = Message
      .builder()
      .role(ConversationRole.USER)
      .content(ContentBlock.fromText(evidenceJson))
      .build()
    val request = ConverseRequest
      .builder()
      .modelId(modelId)
      .system(SystemContentBlock.fromText(prompt.text))
      .messages(evidence)
      .inferenceConfig(inference)
      .overrideConfiguration(timeouts)
      .build()

    try
      val response = client.converse(request)
      if response == null || response.stopReason() != StopReason.END_TURN then
        Left("Bedrock Converse reply did not complete")
      else
        Option(response.output())
          .flatMap(output => Option(output.message()))
          .filter(_.role() == ConversationRole.ASSISTANT)
          .map(_.content())
          .filter(_.size() == 1)
          .flatMap(blocks => Option(blocks.get(0).text()))
          .filterNot(_.isBlank)
          .toRight("Bedrock Converse reply must contain one assistant text block")
    catch case _: SdkException => Left("Bedrock Converse transport failed")
