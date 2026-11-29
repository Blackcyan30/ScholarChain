package scholarchain.services.runtime

import scholarchain.core.ids.IdHash
import scholarchain.rag.runtime.{
  AnswerProvider,
  BedrockAnswerModel,
  MantleAnswerModel,
  MantleTokenParameter
}
import scholarchain.storage.dynamodb.Table
import software.amazon.awssdk.regions.Region

class AnswerProviderSuite extends munit.FunSuite:
  private val Nova = "amazon.nova-lite-v1:0"
  private val Luna = "openai.gpt-5.6-luna"

  private val environment: Map[String, String] =
    val api = ujson.Obj(
      "version" -> 1,
      "authorization" -> ujson.Arr(
        ujson.Obj(
          "sha256" -> IdHash.sha256Hex("local-fixture-token-for-test-use-only-12345"),
          "subject" -> "reader",
          "tenant" -> "course",
          "routes" -> ujson.Arr("query")
        )
      ),
      "dynamoTables" -> ujson.Obj.from(
        Table.values.map(table => table.toString -> ujson.Str(s"test-$table"))
      )
    )
    val graph = ujson.Obj(
      "version" -> 1,
      "tenants" -> ujson.Obj(
        "course" -> ujson.Obj(
          "runId" -> s"run:${"a" * 32}",
          "metricVersion" -> "metric-v1",
          "yearFrom" -> 2000,
          "yearTo" -> 2024,
          "snapshotId" -> "snapshot:dblp:local-test",
          "manifestUri" -> "s3://local-rag-bucket/run_id=abc/window=2000-2024/_load-manifests.ndjson",
          "manifestSha256" -> s"sha256:${"1" * 64}"
        )
      )
    )
    Map(
      "AWS_REGION" -> "us-east-2",
      "SCHOLARCHAIN_COMPONENT" -> "query",
      "SCHOLARCHAIN_PORT" -> "8080",
      "SCHOLARCHAIN_API_CONFIG" -> ujson.write(api),
      "SCHOLARCHAIN_NEPTUNE_ENDPOINT" -> "http://127.0.0.1:12345",
      "SCHOLARCHAIN_GRAPH_CONFIG" -> ujson.write(graph),
      "SCHOLARCHAIN_ANSWER_MODEL" -> Nova,
      "SCHOLARCHAIN_ANSWER_MODEL_VERSION" -> "v1",
      "SCHOLARCHAIN_EMBEDDING_MODEL" -> "amazon.titan-embed-text-v2:0",
      "SCHOLARCHAIN_VECTOR_BUCKET" -> "local-vector-bucket",
      "SCHOLARCHAIN_VECTOR_DIMENSION" -> "256",
      "SCHOLARCHAIN_RAG_BUCKET" -> "local-rag-bucket"
    )

  private def query(overrides: (String, String)*): Either[StartupIssue, ServiceBinding.Query] =
    ServiceConfig.read(environment ++ overrides).map { config =>
      config.binding match
        case binding: ServiceBinding.Query => binding
        case other                         => fail(s"unexpected binding $other")
    }

  private def luna(more: (String, String)*) =
    query(
      Seq(
        "SCHOLARCHAIN_ANSWER_PROVIDER" -> "bedrock-mantle",
        "SCHOLARCHAIN_ANSWER_MODEL" -> Luna
      ) ++
        more*
    )

  test("Nova on Converse is the default when the provider is absent or empty") {
    for binding <- Seq(query(), query("SCHOLARCHAIN_ANSWER_PROVIDER" -> "")) do
      val parsed = binding.toOption.get
      assertEquals(parsed.provider, AnswerProvider.BedrockConverse)
      assertEquals(parsed.model, Nova)
  }

  test("Converse rejects the mantle model ID form and an unpinned Nova ID") {
    val wrongForm = Left(StartupIssue.InvalidAnswerModelForProvider)
    assertEquals(query("SCHOLARCHAIN_ANSWER_MODEL" -> Luna), wrongForm)
    assertEquals(
      query(
        "SCHOLARCHAIN_ANSWER_PROVIDER" -> "bedrock-converse",
        "SCHOLARCHAIN_ANSWER_MODEL" -> Luna
      ),
      wrongForm
    )
  }

  test("mantle accepts the Luna ID with sigv4 defaults") {
    val binding = luna().toOption.get
    assertEquals(binding.provider, AnswerProvider.BedrockMantle)
    assertEquals(binding.model, Luna)
    assertEquals(binding.mantle.tokenParameter, MantleTokenParameter.MaxCompletionTokens)
    assertEquals(binding.mantle.reasoningEffort, None)
    assertEquals(
      luna("SCHOLARCHAIN_MANTLE_AUTH" -> "sigv4").map(_.provider).toOption,
      Some(binding.provider)
    )
  }

  test("mantle takes the token parameter and reasoning effort from configuration") {
    val binding = luna(
      "SCHOLARCHAIN_MANTLE_TOKEN_PARAMETER" -> "max_tokens",
      "SCHOLARCHAIN_MANTLE_REASONING_EFFORT" -> "low"
    ).toOption.get
    assertEquals(binding.mantle.tokenParameter, MantleTokenParameter.MaxTokens)
    assertEquals(binding.mantle.reasoningEffort, Some("low"))
  }

  test("mantle rejects the Nova model form and invalid mantle settings") {
    val invalid = Left(StartupIssue.InvalidModelConfig)
    val wrongForm = Left(StartupIssue.InvalidAnswerModelForProvider)
    assertEquals(
      query(
        "SCHOLARCHAIN_ANSWER_PROVIDER" -> "bedrock-mantle",
        "SCHOLARCHAIN_ANSWER_MODEL" -> Nova
      ),
      wrongForm
    )
    assertEquals(luna("SCHOLARCHAIN_ANSWER_MODEL" -> "Openai/GPT"), wrongForm)
    assertEquals(
      luna("SCHOLARCHAIN_MANTLE_AUTH" -> "api-key"),
      Left(StartupIssue.UnsupportedMantleAuth)
    )
    assertEquals(
      luna("SCHOLARCHAIN_MANTLE_AUTH" -> "other"),
      Left(StartupIssue.UnsupportedMantleAuth)
    )
    assertEquals(luna("SCHOLARCHAIN_MANTLE_TOKEN_PARAMETER" -> "max_new_tokens"), invalid)
    assertEquals(luna("SCHOLARCHAIN_MANTLE_REASONING_EFFORT" -> "extreme"), invalid)
  }

  test("an unknown provider is rejected") {
    assertEquals(
      query("SCHOLARCHAIN_ANSWER_PROVIDER" -> "openai"),
      Left(StartupIssue.UnknownAnswerProvider)
    )
  }

  test("mantle settings are ignored for the Converse provider") {
    assertEquals(
      query("SCHOLARCHAIN_MANTLE_REASONING_EFFORT" -> "extreme").map(_.provider).toOption,
      Some(AnswerProvider.BedrockConverse)
    )
  }

  test("the three model startup errors are distinct and never echo a value") {
    val issues = Seq(
      StartupIssue.UnknownAnswerProvider,
      StartupIssue.InvalidAnswerModelForProvider,
      StartupIssue.UnsupportedMantleAuth,
      StartupIssue.InvalidModelConfig
    )
    assertEquals(issues.map(_.message).distinct.size, issues.size)
  }

  test("the mantle timeout stays below the synchronous query deadline") {
    val deadline = scholarchain.services.query.QuerySettings().synchronousDeadlineMs
    assert(AnswerModels.MantleTimeout.toMillis < deadline)
  }

  test("composition builds the adapter the binding names") {
    val opened = scala.collection.mutable.ArrayBuffer.empty[AutoCloseable]
    val own = [A <: AutoCloseable] =>
      (resource: A) =>
        opened += resource
        resource
    val region = Region.US_EAST_2
    val converse = AnswerModels.create(region, query().toOption.get, own)
    val mantle = AnswerModels.create(region, luna().toOption.get, own)
    assert(converse.isInstanceOf[BedrockAnswerModel])
    assert(mantle.isInstanceOf[MantleAnswerModel])
    assert(!mantle.isInstanceOf[BedrockAnswerModel])
    assertEquals(converse.version, s"$Nova/v1")
    assertEquals(mantle.version, s"$Luna/v1")
    assertEquals(opened.size, 2)
    opened.foreach(_.close())
  }
