package scholarchain.entityresolution

import java.nio.file.{Files, NoSuchFileException, Path}
import java.util.UUID
import scala.jdk.CollectionConverters.*
import scala.util.Using
import munit.FunSuite
import scholarchain.core.model.{MatchDecision, MatchOutcome, RunManifest}
import scholarchain.core.wire.Wire
import software.amazon.awssdk.core.exception.SdkClientException
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient
import software.amazon.awssdk.services.bedrockruntime.model.{
  ContentBlock,
  ConversationRole,
  ConverseOutput,
  ConverseRequest,
  ConverseResponse,
  Message,
  StopReason
}

class ResolutionBatchBedrockSuite extends FunSuite:
  import BatchFixtures.*

  private val modelId = "test.adjudication-v1:0"

  private def abstain(request: ConverseRequest): ConverseResponse =
    val input = ujson.read(request.messages().get(0).content().get(0).text())
    val reply = ujson.write(
      ujson.Obj(
        "candidateId" -> input("candidateId"),
        "sourceId" -> input("sourceId"),
        "targetId" -> input("targetId"),
        "outcome" -> "abstain",
        "citedFields" -> ujson.Arr("titleSimilarity"),
        "confidence" -> 0.9,
        "reasonCodes" -> ujson.Arr("INSUFFICIENT_EVIDENCE")
      )
    )
    val message = Message
      .builder()
      .role(ConversationRole.ASSISTANT)
      .content(ContentBlock.fromText(reply))
      .build()
    ConverseResponse
      .builder()
      .stopReason(StopReason.END_TURN)
      .output(ConverseOutput.fromMessage(message))
      .build()

  private def manifest(output: Path): RunManifest =
    Wire
      .readValidated[RunManifest](Files.readString(output.resolve("run-manifest.json")))
      .fold(error => fail(error.toString), identity)

  private def withBatch(use: (Path, Array[String]) => Unit): Unit =
    val root = Files.createTempDirectory("resolution-bedrock-cli")
    try
      val third = work("candidate-three", second.title, "Aida Lee")
      val fourth = work("candidate-four", second.title, "Aida Lee")
      val works = Files.write(
        root.resolve("works.jsonl"),
        Vector(first, second, third, fourth).map(Wire.write(_)).asJava
      )
      val candidates = Files.write(
        root.resolve("candidates.jsonl"),
        Vector(second, third, fourth).map(other => Wire.write(pair(first, other))).asJava
      )
      use(
        root,
        Array(
          "review",
          "review-v1",
          "0.85",
          "0.55",
          "0.55",
          "0.8",
          "2026-11-22T15:13:00Z",
          works.toString,
          "-",
          candidates.toString
        )
      )
    finally
      Using.resource(Files.walk(root))(_.iterator().asScala.toVector.reverse.foreach(Files.delete))

  test("the opted-in batch counts attempted Converse calls and preserves unresolved rows") {
    withBatch { (root, args) =>
      val output = root.resolve("bedrock")
      var opened = 0
      var closed = 0
      var calls = 0
      val client = new BedrockRuntimeClient:
        override def serviceName(): String = "bedrockruntime"
        override def close(): Unit = closed += 1
        override def converse(request: ConverseRequest): ConverseResponse =
          calls += 1
          assertEquals(request.modelId(), modelId)
          if calls == 1 then throw SdkClientException.create("private transport diagnostic")
          abstain(request)
      ResolutionBatchMain.run(
        Array("--bedrock", modelId, "2", output.toString) ++ args,
        () => {
          opened += 1
          client
        }
      )
      assertEquals((opened, calls, closed), (1, 2, 1))
      val summary = ujson.read(Files.readString(output.resolve("summary.json")))
      assertEquals(summary("modelCalls").num, 2.0)
      assertEquals(summary("modelCallsSkipped").num, 1.0)
      val run = manifest(output)
      assertEquals(run.parameters("adjudicationEnabled"), "true")
      assertEquals(run.parameters("modelId"), modelId)
      assertEquals(run.parameters("promptVersion"), AdjudicationPrompt.bundled.version)
      assertEquals(run.parameters("policyVersion"), "review-v1")
      assertEquals(run.parameters("modelCallLimit"), "2")
      val rows =
        Files.readAllLines(output.resolve("unresolved.jsonl")).asScala.toVector.map { row =>
          Wire.read[MatchDecision](row).fold(error => fail(error.toString), identity)
        }
      assertEquals(rows.size, 3)
      assert(rows.forall(_.decision == MatchOutcome.Unresolved))
      assertEquals(
        rows.map(_.reasonCodes.last),
        Vector(
          "ADJUDICATION_TRANSPORT_FAILURE",
          "ADJUDICATION_INSUFFICIENT_EVIDENCE",
          "ADJUDICATION_CALL_LIMIT_REACHED"
        )
      )
      assertEquals(rows.flatMap(_.modelId), Vector(modelId))
      assertEquals(
        rows.flatMap(_.provenance.promptVersion),
        Vector(AdjudicationPrompt.bundled.version)
      )
      assert(rows.forall(_.provenance.runId == run.runId))
      assert(
        !Files
          .readString(output.resolve("predictions.jsonl"))
          .contains("private transport diagnostic")
      )
    }
  }

  test("offline arguments never open a client and keep the original manifest parameters") {
    withBatch { (root, args) =>
      val output = root.resolve("offline")
      ResolutionBatchMain.run(Array(output.toString) ++ args, () => fail("opened Bedrock client"))
      val summary = ujson.read(Files.readString(output.resolve("summary.json")))
      assertEquals(summary("modelCalls").num, 0.0)
      assert(!summary.obj.contains("modelCallsSkipped"))
      val run = manifest(output)
      assertEquals(run.runId, "run:9632c3d95ae2cb36ce50ebcd73e64b07")
      assertEquals(run.parameters("adjudicationEnabled"), "false")
      assert(!run.parameters.contains("modelId"))
      assert(!run.parameters.contains("modelCallLimit"))
      assert(!run.parameters.contains("modelExecutionId"))
    }
  }

  test("separate live executions with identical inputs have separate run IDs") {
    withBatch { (root, args) =>
      def invoke(name: String)(reply: ConverseRequest => ConverseResponse): RunManifest =
        val output = root.resolve(name)
        val client = new BedrockRuntimeClient:
          override def serviceName(): String = "bedrockruntime"
          override def close(): Unit = ()
          override def converse(request: ConverseRequest): ConverseResponse = reply(request)
        ResolutionBatchMain.run(
          Array("--bedrock", modelId, "1", output.toString) ++ args,
          () => client
        )
        manifest(output)

      val firstRun = invoke("abstained")(abstain)
      val secondRun = invoke("failed")(_ => throw SdkClientException.create("fixture failure"))
      assertNotEquals(firstRun.runId, secondRun.runId)
      assertEquals(firstRun.configDigest, secondRun.configDigest)
      val executionIds = Vector(firstRun, secondRun).map { run =>
        UUID.fromString(run.parameters("modelExecutionId"))
      }
      assertNotEquals(executionIds.head, executionIds.last)
    }
  }

  test("the CLI reserves staging before it opens the live client") {
    withBatch { (root, args) =>
      val output = root.resolve("missing-parent").resolve("output")
      var opens = 0
      var calls = 0
      val client = new BedrockRuntimeClient:
        override def serviceName(): String = "bedrockruntime"
        override def close(): Unit = ()
        override def converse(request: ConverseRequest): ConverseResponse =
          calls += 1
          abstain(request)
      intercept[NoSuchFileException] {
        ResolutionBatchMain.run(
          Array("--bedrock", modelId, "1", output.toString) ++ args,
          () => {
            opens += 1
            client
          }
        )
      }
      assertEquals((opens, calls), (0, 0))
      assert(!Files.exists(output))
    }
  }

  test("a client setup failure leaves no final output or staging directory") {
    withBatch { (root, args) =>
      val output = root.resolve("failed-setup")
      intercept[IllegalStateException] {
        ResolutionBatchMain.run(
          Array("--bedrock", modelId, "1", output.toString) ++ args,
          () => throw IllegalStateException("fixture setup failure")
        )
      }
      assert(!Files.exists(output))
      Using.resource(Files.list(root)) { files =>
        assert(!files.iterator().asScala.exists(_.getFileName.toString.startsWith(".resolution-")))
      }
    }
  }

  test("invalid live options fail before the SDK client opens") {
    withBatch { (root, args) =>
      val output = root.resolve("invalid")
      Vector(("", "1"), (modelId, "bad"), (modelId, "0"), (modelId, "21")).foreach { (model, cap) =>
        intercept[IllegalArgumentException] {
          ResolutionBatchMain.run(
            Array("--bedrock", model, cap, output.toString) ++ args,
            () => fail("opened Bedrock client")
          )
        }
        assert(!Files.exists(output))
      }
    }
  }
