package scholarchain.entityresolution

import java.time.Duration
import munit.FunSuite
import software.amazon.awssdk.core.exception.SdkClientException
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient
import software.amazon.awssdk.services.bedrockruntime.model.{
  ContentBlock,
  ConversationRole,
  ConverseOutput,
  ConverseRequest,
  ConverseResponse,
  Message,
  StopReason,
  ToolUseBlock
}

class BedrockAdjudicationPortSuite extends FunSuite:
  private val modelId = "test.adjudication-model-v1:0"
  private val prompt = AdjudicationPrompt("test-v1", "Review the evidence.")
  private val evidence = """{"candidateId":"candidate:test","fields":{"leftTitle":"Example"}}"""
  private val reply = """{"outcome":"abstain"}"""

  private def client(send: ConverseRequest => ConverseResponse): BedrockRuntimeClient =
    new BedrockRuntimeClient:
      override def serviceName(): String = "bedrockruntime"
      override def close(): Unit = ()
      override def converse(request: ConverseRequest): ConverseResponse = send(request)

  private def response(
      reason: StopReason,
      role: ConversationRole,
      blocks: ContentBlock*
  ): ConverseResponse =
    val message = Message.builder().role(role).content(blocks*).build()
    ConverseResponse
      .builder()
      .stopReason(reason)
      .output(ConverseOutput.fromMessage(message))
      .build()

  test("a single bounded request sends the prompt and JSON evidence separately") {
    var calls = 0
    val port = new BedrockAdjudicationPort(
      modelId,
      client { request =>
        calls += 1
        assertEquals(request.modelId(), modelId)
        assertEquals(request.system().size(), 1)
        assertEquals(request.system().get(0).text(), prompt.text)
        assertEquals(request.messages().size(), 1)
        val message = request.messages().get(0)
        assertEquals(message.role(), ConversationRole.USER)
        assertEquals(message.content().size(), 1)
        assertEquals(message.content().get(0).text(), evidence)
        assertEquals(request.inferenceConfig().maxTokens().intValue(), 512)
        assertEquals(request.inferenceConfig().temperature().floatValue(), 0.0f)
        val timeouts = request.overrideConfiguration().orElseThrow()
        assertEquals(timeouts.apiCallTimeout().orElseThrow(), Duration.ofSeconds(15))
        assertEquals(timeouts.apiCallAttemptTimeout().orElseThrow(), Duration.ofSeconds(10))
        response(StopReason.END_TURN, ConversationRole.ASSISTANT, ContentBlock.fromText(reply))
      }
    )
    assertEquals(port.complete(prompt, evidence), Right(reply))
    assertEquals(calls, 1)
  }

  test("a truncated or incomplete reply is rejected even when its text looks complete") {
    val text = ContentBlock.fromText(reply)
    Vector(StopReason.MAX_TOKENS, StopReason.CONTENT_FILTERED, StopReason.STOP_SEQUENCE)
      .foreach { reason =>
        val port = new BedrockAdjudicationPort(
          modelId,
          client(_ => response(reason, ConversationRole.ASSISTANT, text))
        )
        assert(port.complete(prompt, evidence).isLeft)
      }
  }

  test("the response must contain one nonblank assistant text block") {
    val stop = StopReason.END_TURN
    val assistant = ConversationRole.ASSISTANT
    val text = ContentBlock.fromText(reply)
    val tool = ContentBlock.fromToolUse(
      ToolUseBlock.builder().name("test").toolUseId("test-1").build()
    )
    Vector(
      ConverseResponse.builder().stopReason(stop).build(),
      response(stop, ConversationRole.USER, text),
      response(stop, assistant),
      response(stop, assistant, ContentBlock.fromText("   ")),
      response(stop, assistant, tool),
      response(stop, assistant, text, tool),
      response(stop, assistant, text, text)
    ).foreach { badResponse =>
      val port = new BedrockAdjudicationPort(modelId, client(_ => badResponse))
      assert(port.complete(prompt, evidence).isLeft)
    }
  }

  test("SDK failures return a generic error after one client call") {
    var calls = 0
    val port = new BedrockAdjudicationPort(
      modelId,
      client { _ =>
        calls += 1
        throw SdkClientException.create("SDK diagnostic")
      }
    )
    assertEquals(port.complete(prompt, evidence), Left("Bedrock Converse transport failed"))
    assertEquals(calls, 1)
  }

  test("the caller must select a nonblank model ID") {
    intercept[IllegalArgumentException] {
      new BedrockAdjudicationPort("   ", client(_ => fail("unexpected call")))
    }
  }
