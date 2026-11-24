package scholarchain.storage.neptune

import java.io.{ByteArrayInputStream, IOException}
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

import munit.FunSuite
import scholarchain.core.model.{GraphNode, LoadManifest}
import scholarchain.core.wire.Wire
import scholarchain.storage.dynamodb.{DynamoPort, DynamoStore, StoredItem, TableKey}
import scholarchain.storage.s3.StoredObject
import software.amazon.awssdk.auth.credentials.{AwsBasicCredentials, StaticCredentialsProvider}
import software.amazon.awssdk.core.ResponseInputStream
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.http.{
  AbortableInputStream,
  ExecutableHttpRequest,
  HttpExecuteRequest,
  HttpExecuteResponse,
  SdkHttpClient,
  SdkHttpResponse
}
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.retries.StandardRetryStrategy
import software.amazon.awssdk.retries.api.BackoffStrategy
import software.amazon.awssdk.services.neptunedata.{
  NeptunedataClient,
  NeptunedataServiceClientConfiguration
}
import software.amazon.awssdk.services.neptunedata.model.{
  StartLoaderJobRequest,
  StartLoaderJobResponse
}
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.{
  GetObjectRequest,
  GetObjectResponse,
  ListObjectsV2Request,
  ListObjectsV2Response,
  S3Exception,
  S3Object
}

class S3NeptuneArtifactVerifierSuite extends FunSuite:
  private val bucket = "scholarchain-graph-fixture"
  private val root = "spark/dedicated-test/2010-2020"
  private val uri = s"s3://$bucket/$root"
  private val csvDir = "replay/neptune/"
  private val csvIndex = "replay/neptune-files.ndjson"
  private val vertices = s"${csvDir}vertices-part-00000.csv"
  private val edges = s"${csvDir}edges-part-00000.csv"
  private val typedPart = "replay/graph/part-00000"
  private val node = Wire
    .readValidated[GraphNode](
      Files.readString(
        Path.of("tests/contracts/resources/wire/GraphNode.v1.json")
      )
    )
    .toOption
    .get
  private val graph = GraphBatch(
    Vector(node.copy(properties = node.properties.updated("graphRunId", node.provenance.runId))),
    Vector.empty,
    Vector.empty,
    Vector.empty
  )

  private def hash(bytes: Array[Byte]): String = StoredObject.contentHash(bytes)
  private def ndjson(rows: String*): Array[Byte] = rows.mkString("", "\n", "\n").getBytes(UTF_8)

  private def retries(maxAttempts: Int): ClientOverrideConfiguration =
    ClientOverrideConfiguration
      .builder()
      .retryStrategy(
        StandardRetryStrategy
          .builder()
          .maxAttempts(maxAttempts)
          .backoffStrategy(BackoffStrategy.retryImmediately())
          .build()
      )
      .build()

  private final class LostLoaderReply extends SdkHttpClient:
    var accepted = 0

    override def close(): Unit = ()
    override def prepareRequest(request: HttpExecuteRequest): ExecutableHttpRequest =
      new ExecutableHttpRequest:
        override def abort(): Unit = ()
        override def call(): HttpExecuteResponse =
          assertEquals(request.httpRequest().encodedPath(), "/loader")
          accepted += 1
          if accepted == 1 then throw IOException("accepted load, response lost")
          val json = """{"status":"200 OK","payload":{"loadId":"repeated-load"}}"""
          HttpExecuteResponse
            .builder()
            .response(
              SdkHttpResponse
                .builder()
                .statusCode(200)
                .putHeader("Content-Type", "application/json")
                .build()
            )
            .responseBody(
              AbortableInputStream.create(new ByteArrayInputStream(json.getBytes(UTF_8)))
            )
            .build()

    def client(maxAttempts: Int): NeptunedataClient = NeptunedataClient
      .builder()
      .region(Region.US_EAST_2)
      .endpointOverride(URI.create("http://127.0.0.1:19099"))
      .credentialsProvider(
        StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"))
      )
      .httpClient(this)
      .overrideConfiguration(retries(maxAttempts))
      .build()

  private final class Fixture:
    private val csv = NeptuneCsv.encode(graph)
    private val csvPayload = Vector(vertices -> csv.vertices.toArray, edges -> csv.edges.toArray)
    private val indexedCsv = ndjson(csvPayload.map { (key, bytes) =>
      ujson.write(ujson.Obj("artifactUri" -> s"$uri/$key", "contentHash" -> hash(bytes)))
    }*)
    private val typedPayload = ndjson(Wire.write(graph.nodes.head))
    val manifest = LoadManifest(
      node.provenance.runId,
      "NEPTUNE",
      s"$uri/$csvDir",
      hash(indexedCsv),
      1L,
      Vector(s"$uri/$csvIndex"),
      node.provenance
    )
    private val part = manifest.copy(
      destination = "S3",
      artifactUri = s"$uri/$typedPart",
      contentHash = hash(typedPayload),
      sourcePointers = Vector(node.provenance.runId)
    )
    private val published = csvPayload ++ Vector(
      csvIndex -> indexedCsv,
      typedPart -> typedPayload,
      "_load-manifests.ndjson" -> ndjson(Wire.write(part), Wire.write(manifest))
    )
    private val index = ndjson(published.map { (key, bytes) =>
      ujson.write(ujson.Obj("path" -> key, "sha256" -> hash(bytes).stripPrefix("sha256:")))
    }*)
    val publicationHash = hash(index)
    var objects = (published ++ Vector(
      "_publication-index.ndjson" -> index,
      "_SUCCESS" -> s"$publicationHash\n".getBytes(UTF_8)
    )).map { (key, bytes) =>
      s"$root/$key" -> bytes
    }.toMap
    var claims = 0
    var lists = 0
    var startRequests = Vector.empty[StartLoaderJobRequest]
    var betweenClaimAndStart: () => Unit = () => ()
    var repeatToken = false
    var failNextList = false
    private def etag(bytes: Array[Byte]): String = "\"" + hash(bytes) + "\""

    private val s3 = new S3Client:
      override def serviceName(): String = "fixture-s3"
      override def close(): Unit = ()

      override def listObjectsV2(r: ListObjectsV2Request): ListObjectsV2Response =
        assertEquals(r.bucket(), bucket)
        assertEquals(r.prefix(), s"$root/$csvDir")
        lists += 1
        if failNextList then
          failNextList = false
          throw IOException("S3 inventory temporarily unavailable")
        val rows =
          objects.iterator.filter(_._1.startsWith(r.prefix())).toVector.sortBy(_._1).reverse.map {
            (key, bytes) =>
              S3Object.builder().key(key).size(bytes.length.toLong).eTag(etag(bytes)).build()
          }
        // Realistic page tokens. Keep the fixture deliberately smaller than AWS page sizes.
        val offset = Option(r.continuationToken()).fold(0)(_.toInt)
        val more = rows.length > offset + 1 || repeatToken
        val result = ListObjectsV2Response
          .builder()
          .contents(rows.slice(offset, offset + 1).asJava)
          .isTruncated(more)
        if more then result.nextContinuationToken((if repeatToken then 1 else offset + 1).toString)
        result.build()

      override def getObject(r: GetObjectRequest): ResponseInputStream[GetObjectResponse] =
        assertEquals(r.bucket(), bucket)
        val bytes = objects.getOrElse(r.key(), throw S3Exception.builder().statusCode(404).build())
        if r.key().startsWith(s"$root/$csvDir") then assertEquals(r.ifMatch(), etag(bytes))
        val response = GetObjectResponse
          .builder()
          .contentLength(bytes.length.toLong)
          .eTag(etag(bytes))
          .build()
        new ResponseInputStream(
          response,
          AbortableInputStream.create(new ByteArrayInputStream(bytes))
        )

    private val neptune = new NeptunedataClient:
      override def serviceName(): String = "fixture-neptune"
      override def close(): Unit = ()
      override def serviceClientConfiguration(): NeptunedataServiceClientConfiguration =
        NeptunedataServiceClientConfiguration.builder().overrideConfiguration(retries(1)).build()
      override def startLoaderJob(request: StartLoaderJobRequest): StartLoaderJobResponse =
        startRequests :+= request
        StartLoaderJobResponse.builder().payload(java.util.Map.of("loadId", "test-load")).build()

    private val port = new DynamoPort:
      private var row = Option.empty[StoredItem]

      def get(key: TableKey): Option[StoredItem] = row.filter(_.key == key)
      def putIfAbsent(item: StoredItem): Boolean =
        claims += 1
        if row.nonEmpty then false
        else
          row = Some(item)
          betweenClaimAndStart()
          true
      def putIfRevision(item: StoredItem, expectedRevision: Long): Boolean =
        if !row.exists(_.revision == expectedRevision) then false
        else
          row = Some(item)
          true

    def run(m: LoadManifest = manifest): SubmitOutcome =
      runWith(neptune, m)

    def runWith(client: NeptunedataClient, m: LoadManifest = manifest): SubmitOutcome =
      LoadCoordinator
        .forSparkExport(client, s3, uri, publicationHash, DynamoSubmissionLedger(DynamoStore(port)))
        .submit(m, graph, LoaderConfig("test-role", "us-east-2"))

    def extraCsv(): Unit =
      objects += s"$root/${csvDir}extra.csv" -> csv.vertices.toArray

    def mutate(key: String): Unit = objects += s"$root/$key" -> "other data".getBytes(UTF_8)

  test("a paginated verified file set reaches Neptune once using only its dedicated prefix") {
    val f = new Fixture
    assertEquals(f.run(), SubmitOutcome.Submitted)
    assertEquals(f.run(), SubmitOutcome.AlreadySubmitted)
    assert(f.lists >= 4)
    assertEquals(f.startRequests.map(_.source()), Vector(s"$uri/$csvDir"))
  }

  test("an added CSV refuses both the claim and the Neptune load") {
    val f = new Fixture
    f.extraCsv()
    intercept[IllegalArgumentException](f.run())
    assertEquals(f.claims, 0)
    assertEquals(f.startRequests.size, 0)
  }

  test("missing or changed CSV and typed support refuse the load") {
    val f = new Fixture
    f.objects -= s"$root/$vertices"
    intercept[IllegalArgumentException](f.run())
    assertEquals(f.claims, 0)
    for key <- Vector(vertices, typedPart) do
      val changed = new Fixture
      changed.mutate(key)
      intercept[IllegalArgumentException](changed.run())
      assertEquals(changed.startRequests.size, 0)
  }

  test("a repeated page token and a broad source stop before claim") {
    val f = new Fixture
    intercept[IllegalArgumentException](f.run(f.manifest.copy(artifactUri = s"$uri/replay/")))
    assertEquals(f.lists, 0)
    f.repeatToken = true
    intercept[IllegalArgumentException](f.run())
    assertEquals(f.claims, 0)
    assertEquals(f.startRequests.size, 0)
  }

  test("mutation between claim and submit refuses Neptune and remains refused on replay") {
    val f = new Fixture
    f.betweenClaimAndStart = () => f.extraCsv()
    intercept[IllegalArgumentException](f.run())
    intercept[IllegalArgumentException](f.run())
    assertEquals(f.claims, 1)
    assertEquals(f.startRequests.size, 0)
  }

  test("an unchanged export can be resubmitted after a transient final inventory failure") {
    val f = new Fixture
    f.betweenClaimAndStart = () => f.failNextList = true
    intercept[IOException](f.run())
    assertEquals(f.startRequests.size, 0)
    assertEquals(f.run(), SubmitOutcome.Submitted)
    assertEquals(f.run(), SubmitOutcome.AlreadySubmitted)
    assertEquals(f.startRequests.size, 1)
  }

  test("a retry-enabled SDK sender is refused before acquiring the durable claim") {
    val f = new Fixture
    val transport = new LostLoaderReply
    val client = transport.client(2)
    try
      val result = scala.util.Try(f.runWith(client))
      assertEquals(transport.accepted, 0)
      assertEquals(f.claims, 0)
      assert(result.failed.toOption.exists(_.isInstanceOf[IllegalArgumentException]))
    finally client.close()
  }

  test("lost Neptune response with the one-attempt client is permanently uncertain") {
    val f = new Fixture
    val transport = new LostLoaderReply
    val client = transport.client(1)
    try
      assertEquals(f.runWith(client), SubmitOutcome.Unknown)
      assertEquals(f.runWith(client), SubmitOutcome.Unknown)
      assertEquals(transport.accepted, 1)
    finally client.close()
  }
