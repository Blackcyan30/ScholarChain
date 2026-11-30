package scholarchain.services.runtime

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.time.Duration
import scholarchain.storage.dynamodb.Table
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.regions.{Region => AwsRegion}
import software.amazon.awssdk.retries.StandardRetryStrategy
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.StartLoaderJobRequest

class NeptuneLoadConfigSuite extends munit.FunSuite:
  private val account = "123456789012"
  private val cluster = "cluster-ABCDEFGHIJ"
  private val run = "a" * 32
  private val load = "SCHOLARCHAIN_NEPTUNE_LOAD_CONFIG"
  private val fixture = "SCHOLARCHAIN_NEPTUNE_LOAD_FIXTURE_ENDPOINT"
  private val region = "us-east-2"

  private def document: ujson.Obj = ujson.Obj(
    "version" -> 1,
    "accountId" -> account,
    "clusterResourceId" -> cluster,
    "writerEndpoint" -> "course.cluster-example.us-east-2.neptune.amazonaws.com",
    "bulkRoleArn" -> s"arn:aws:iam::$account:role/course-graph-load",
    "dynamoTables" -> ujson.Obj.from(
      Table.values.map(table => table.toString -> ujson.Str(s"test-$table"))
    ),
    "runId" -> s"run:$run",
    "exportUri" -> s"s3://course-graph/pipeline-work/window-run/spark/run_id=$run/window=2000-2024",
    "publicationIndexHash" -> s"sha256:${"a" * 64}",
    "loadManifestsHash" -> s"sha256:${"b" * 64}"
  )

  private def environment(config: ujson.Obj = document): Map[String, String] =
    Map("AWS_REGION" -> region, load -> ujson.write(config))

  private def replace(field: String, value: ujson.Value): Map[String, String] =
    val config = document
    config(field) = value
    environment(config)

  test(
    "one-shot loader derives the account, cluster and table scope from pinned deployment configuration"
  ) {
    val config = NeptuneLoadConfig.read(environment()).get
    assertEquals(config.approval.runId, s"run:$run")
    assertEquals(config.ledgerPrefix, s"neptune:$account:$region:$cluster:")
    assertEquals(
      config.writerEndpoint.toString,
      "https://course.cluster-example.us-east-2.neptune.amazonaws.com:8182"
    )
    assertEquals(
      config.tables(Table.ArtifactRegistry),
      s"arn:aws:dynamodb:$region:$account:table/test-ArtifactRegistry"
    )
    assert(config.fixtureEndpoint.isEmpty)
  }

  test(
    "the runner rejects cross-account and cross-publication configuration before creating clients"
  ) {
    val invalid = Vector(
      replace("runId", ujson.Str(s"run:${"c" * 32}")),
      replace("bulkRoleArn", ujson.Str("arn:aws:iam::987654321098:role/course-graph-load")),
      replace("clusterResourceId", ujson.Str("cluster-short")),
      replace(
        "exportUri",
        ujson.Str(s"s3://course-graph/pipeline-work/%2e%2e/run_id=$run/window=2000-2024")
      ),
      replace(
        "writerEndpoint",
        ujson.Str("course.cluster-ro-example.us-east-2.neptune.amazonaws.com")
      ),
      environment().updated("AWS_REGION", "us-east-1")
    )
    invalid.foreach { env =>
      assertEquals(
        NeptuneLoadCommand.run(true, env).document,
        ujson.Obj("schemaVersion" -> 1, "outcome" -> "invalid-config")
      )
    }
  }

  test("malformed, unexpected and duplicate fields cannot select a loader target") {
    val good = ujson.write(document)
    val invalid = Vector(
      replace("version", ujson.Str("1")),
      replace("unapproved", ujson.Num(1)),
      environment().updated(load, "{\"version\":2," + good.drop(1)),
      environment().updated(
        load,
        good.replace("\"QuerySession\":", "\"ArtifactRegistry\":\"wrong-table\",\"QuerySession\":")
      ),
      environment().updated(load, " " * 8193),
      environment() - load
    )
    invalid.foreach(env => assert(NeptuneLoadConfig.read(env).isEmpty))
    assertEquals(NeptuneLoadCommand.run(false, environment()).exitCode, 1)
  }

  test("only an explicit local loopback can select the packaged fixture transport") {
    val local = environment().updated(fixture, "http://127.0.0.1:12345")
    assertEquals(
      NeptuneLoadConfig.read(local).flatMap(_.fixtureEndpoint).map(_.toString),
      Some("http://127.0.0.1:12345")
    )
    assert(
      NeptuneLoadConfig
        .read(local.updated("AWS_CONTAINER_CREDENTIALS_RELATIVE_URI", "present"))
        .isEmpty
    )
    Vector("http://192.0.2.10:12345", "http://127.0.0.1:12345/path", "http://127.0.0.1:99999")
      .foreach { endpoint =>
        assert(NeptuneLoadConfig.read(environment().updated(fixture, endpoint)).isEmpty)
      }
  }

  private val maxKey = "SCHOLARCHAIN_NEPTUNE_LOAD_MAX_SECONDS"

  test("the sample case keeps the 35 s advance and the 4 s and 3 s S3 timeouts") {
    val config = NeptuneLoadConfig.read(environment()).get
    assertEquals(config.maxSeconds, 35L)
    assertEquals((config.s3CallSeconds, config.s3AttemptSeconds), (4L, 3L))
  }

  test("an integrated-size advance bound is allowed with long S3 part reads") {
    val config = NeptuneLoadConfig.read(environment().updated(maxKey, "900")).get
    assertEquals(config.maxSeconds, 900L)
    assertEquals((config.s3CallSeconds, config.s3AttemptSeconds), (120L, 119L))
    assertEquals(
      NeptuneLoadConfig.read(environment().updated(maxKey, "1200")).map(_.maxSeconds),
      Some(1200L)
    )
  }

  test("a bound beyond the ceiling or malformed is refused") {
    Vector("1201", "34", "0", "-5", "9e2", "", "99999999").foreach { value =>
      assert(NeptuneLoadConfig.read(environment().updated(maxKey, value)).isEmpty, value)
    }
  }

  test("a loader submit acknowledged after 3 s but inside the new limit is accepted") {
    val loadId = "0123abcd-0123-0123-0123-0123456789ab"
    val server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext(
      "/",
      exchange =>
        // The fake loader acknowledges slower than the old 3 s attempt limit.
        Thread.sleep(3500)
        val body = s"""{"status":"200 OK","payload":{"loadId":"$loadId"}}""".getBytes("UTF-8")
        exchange.getResponseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(200, body.length.toLong)
        exchange.getResponseBody.write(body)
        exchange.close()
    )
    server.start()
    try
      val config = NeptuneLoadConfig
        .read(environment().updated("SCHOLARCHAIN_NEPTUNE_LOAD_MAX_SECONDS", "600"))
        .get
      assertEquals(config.neptuneCallSeconds, 60L)
      assertEquals(config.neptuneAttemptSeconds, 59L)
      val base = ClientOverrideConfiguration
        .builder()
        .apiCallTimeout(Duration.ofSeconds(4))
        .apiCallAttemptTimeout(Duration.ofSeconds(3))
        .retryStrategy(StandardRetryStrategy.builder().maxAttempts(1).build())
        .build()
      val client = NeptunedataClient
        .builder()
        .region(AwsRegion.US_EAST_2)
        .credentialsProvider(AnonymousCredentialsProvider.create())
        .endpointOverride(java.net.URI.create(s"http://127.0.0.1:${server.getAddress.getPort}"))
        .overrideConfiguration(NeptuneLoadCommand.neptuneSettings(config, base))
        .build()
      try
        val response = client.startLoaderJob(
          StartLoaderJobRequest
            .builder()
            .source("s3://b/p/")
            .format("csv")
            .iamRoleArn(s"arn:aws:iam::$account:role/course-graph-load")
            .s3BucketRegion(region)
            .build()
        )
        assertEquals(response.payload().get("loadId"), loadId)
      finally client.close()
    finally server.stop(0)
  }
