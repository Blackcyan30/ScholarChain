package scholarchain.storage.neptune

import java.io.{ByteArrayInputStream, IOException}
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

import munit.FunSuite
import scholarchain.core.model.{GraphEdge, GraphNode, LoadManifest, NodeClass, Provenance}
import scholarchain.core.wire.{StrictJson, Wire}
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
  // The integrated-shape case builds, publishes and verifies about 257,000 typed rows.
  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(120, "s")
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
  private val edge = Wire
    .readValidated[GraphEdge](
      Files.readString(Path.of("tests/contracts/resources/wire/GraphEdge.v1.json"))
    )
    .toOption
    .get
  private val graphWithEdge = graph.copy(
    nodes = graph.nodes :+ GraphNode(
      edge.toId,
      NodeClass.Work,
      "Example, \"quoted\"\nTitle",
      Map("graphRunId" -> node.provenance.runId),
      edge.provenance
    ),
    edges = Vector(edge)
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

  private final class LoaderTransport(loseFirstStartReply: Boolean = true) extends SdkHttpClient:
    var accepted = 0
    var statusReads = 0
    var lastStart: ujson.Value = ujson.Obj()
    var statusReply = loaderStatus()
    var failNextStatus = false
    var duringStatus: () => Unit = () => ()

    override def close(): Unit = ()
    override def prepareRequest(request: HttpExecuteRequest): ExecutableHttpRequest =
      new ExecutableHttpRequest:
        override def abort(): Unit = ()
        override def call(): HttpExecuteResponse =
          val json = request.httpRequest().encodedPath() match
            case "/loader" =>
              accepted += 1
              val body = request.contentStreamProvider().get().newStream()
              try lastStart = ujson.read(new String(body.readAllBytes(), UTF_8))
              finally body.close()
              if loseFirstStartReply && accepted == 1 then
                throw IOException("accepted load, response lost")
              """{"status":"200 OK","payload":{"loadId":"test-load"}}"""
            case "/loader/test-load" =>
              statusReads += 1
              duringStatus()
              if failNextStatus then
                failNextStatus = false
                throw IOException("loader status temporarily unavailable")
              ujson.write(statusReply)
            case unexpected => fail(s"unexpected Neptune request path $unexpected")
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

  private def loaderStatus(status: String = "LOAD_COMPLETED", source: String = s"$uri/$csvDir") =
    ujson.Obj(
      "status" -> "200 OK",
      "payload" -> ujson.Obj(
        "overallStatus" -> ujson.Obj(
          "fullUri" -> source,
          "status" -> status,
          "totalRecords" -> 4,
          "totalDuplicates" -> 0,
          "parsingErrors" -> 0,
          "datatypeMismatchErrors" -> 0,
          "insertErrors" -> 0
        )
      )
    )

  private def encodedFiles(batch: GraphBatch): Vector[(String, Array[Byte])] =
    val csv = NeptuneCsv.encode(batch)
    Vector(vertices -> csv.vertices.toArray, edges -> csv.edges.toArray)

  private def changeFile(
      path: String
  )(change: String => String)(batch: GraphBatch): Vector[(String, Array[Byte])] =
    encodedFiles(batch).map { (key, bytes) =>
      if key == path then key -> change(new String(bytes, UTF_8)).getBytes(UTF_8)
      else key -> bytes
    }

  private def sparkFields(p: Provenance): Vector[(String, String)] = Vector(
    "policyVersion" -> p.policyVersion.getOrElse(""),
    "promptVersion" -> p.promptVersion.getOrElse(""),
    "runId" -> p.runId,
    "snapshotId" -> p.snapshotId.getOrElse(""),
    "sourceRecordIds" -> StrictJson.write(p.sourceRecordIds),
    "sourceType" -> p.sourceType.wire
  )

  private def csvText(fields: Vector[(String, String)]): String =
    val header = fields.map(_._1).mkString(",")
    val row = fields.map((_, value) => "\"" + value.replace("\"", "\"\"") + "\"").mkString(",")
    s"$header\n$row\n"

  private def sparkVertexFiles(batch: GraphBatch): Vector[(String, Array[Byte])] =
    val selected = batch.nodes.head
    val ids = Vector(
      "~id" -> selected.nodeId,
      "~label" -> selected.nodeClass.wire,
      "displayName:String(single)" -> selected.label
    )
    val fields = sparkFields(selected.provenance) ++
      Vector(
        "identityStatus" -> "",
        "year" -> "",
        "graphRunId" -> selected.properties("graphRunId")
      )
    val text = csvText(ids ++ fields.map((key, value) => s"$key:String(single)" -> value))
    changeFile(vertices)(_ => text)(batch)

  private def sparkEdgeFiles(batch: GraphBatch): Vector[(String, Array[Byte])] =
    val selected = batch.edges.head
    val ids = Vector(
      "~id" -> selected.edgeId,
      "~from" -> selected.fromId,
      "~to" -> selected.toId,
      "~label" -> selected.edgeType.wire
    )
    val fields = sparkFields(selected.provenance).map((key, value) => s"$key:String" -> value) ++
      Vector(
        "coauthorEdgeId:String" -> "",
        "firstCollaborationYear:Int" -> "",
        "influenceWeight:String" -> "",
        "jointPublicationCount:Long" -> "",
        "lastCollaborationYear:Int" -> "",
        "matchConfidence:String" -> "",
        "mentionId:String" -> "",
        "position:String" -> selected.properties("position"),
        "windowEndYear:Int" -> "",
        "windowStartYear:Int" -> ""
      )
    changeFile(edges)(_ => csvText(ids ++ fields))(batch)

  private final class Fixture(
      batch: GraphBatch = graph,
      csvFiles: GraphBatch => Vector[(String, Array[Byte])] = encodedFiles,
      typedParts: Int = 1,
      extraDeclaredRows: Long = 0L
  ):
    private val csvPayload = csvFiles(batch)
    private val indexedCsv = ndjson(csvPayload.map { (key, bytes) =>
      ujson.write(ujson.Obj("artifactUri" -> s"$uri/$key", "contentHash" -> hash(bytes)))
    }*)
    // Encoded part by part, so an integrated-shape fixture holds no second copy of its rows.
    private val typedPayloads =
      val rows =
        batch.nodes.iterator.map(Wire.write(_)) ++ batch.edges.iterator.map(Wire.write(_)) ++
          batch.coauthors.iterator.map(Wire.write(_)) ++ batch.works.iterator.map(Wire.write(_))
      val partSize = math.max(1L, (typedRows(batch) + typedParts - 1) / typedParts).toInt
      rows
        .grouped(partSize)
        .zipWithIndex
        .map { (part, i) =>
          f"replay/graph/part-$i%05d" -> ndjson(part*)
        }
        .toVector
    val manifest = LoadManifest(
      node.provenance.runId,
      "NEPTUNE",
      s"$uri/$csvDir",
      hash(indexedCsv),
      batch.nodes.size.toLong + batch.edges.size,
      Vector(s"$uri/$csvIndex"),
      node.provenance
    )
    private val parts = typedPayloads.map { (key, bytes) =>
      manifest.copy(
        destination = "S3",
        artifactUri = s"$uri/$key",
        contentHash = hash(bytes),
        recordCount = bytes.count(_ == '\n').toLong + extraDeclaredRows / typedPayloads.size +
          (if key.endsWith("00000") then extraDeclaredRows % typedPayloads.size else 0L),
        sourcePointers = Vector(node.provenance.runId)
      )
    }
    private val published = csvPayload ++ Vector(csvIndex -> indexedCsv) ++ typedPayloads ++
      Vector(
        "_load-manifests.ndjson" -> ndjson((parts :+ manifest).map(Wire.write(_))*)
      )
    private val index = ndjson(published.map { (key, bytes) =>
      ujson.write(ujson.Obj("path" -> key, "sha256" -> hash(bytes).stripPrefix("sha256:")))
    }*)
    val publicationHash = hash(index)
    val approval = SparkNeptuneLoadApproval(
      manifest.runId,
      uri,
      publicationHash,
      hash(published.toMap.apply("_load-manifests.ndjson"))
    )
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
    var typedReads = 0
    var reportedLength = Map.empty[String, Long]
    private def etag(bytes: Array[Byte]): String = "\"" + hash(bytes) + "\""

    def s3Client: S3Client = s3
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
        if r.key().startsWith(s"$root/replay/graph/") then typedReads += 1
        val response = GetObjectResponse
          .builder()
          .contentLength(reportedLength.getOrElse(r.key(), bytes.length.toLong))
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
        .submit(m, batch, LoaderConfig("test-role", "us-east-2"))

    def advance(
        client: NeptunedataClient,
        pins: SparkNeptuneLoadApproval = approval
    ): SparkNeptuneLoadResult =
      SparkNeptuneLoad(client, s3, DynamoStore(port), LoaderConfig("test-role", "us-east-2"))
        .advance(pins)

    def extraCsv(): Unit =
      objects += s"$root/${csvDir}extra.csv" -> objects(s"$root/$vertices")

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
    val transport = new LoaderTransport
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
    val transport = new LoaderTransport
    val client = transport.client(1)
    try
      assertEquals(f.runWith(client), SubmitOutcome.Unknown)
      assertEquals(f.runWith(client), SubmitOutcome.Unknown)
      assertEquals(transport.accepted, 1)
    finally client.close()
  }

  test("the pinned facade starts once and polls only the durable load ID after a new invocation") {
    import SparkNeptuneLoadResult.*
    val f = new Fixture
    val transport = new LoaderTransport(loseFirstStartReply = false)
    val client = transport.client(1)
    try
      transport.statusReply = loaderStatus("LOAD_IN_PROGRESS")
      assertEquals(f.advance(client), Pending("test-load", "LOAD_IN_PROGRESS"))
      assertEquals(transport.lastStart("source").str, s"$uri/$csvDir")
      assertEquals(transport.lastStart("mode").str, "NEW")
      assertEquals(transport.lastStart("region").str, "us-east-2")
      transport.failNextStatus = true
      assert(scala.util.Try(f.advance(client)).isFailure)
      transport.statusReply = loaderStatus()
      val expected =
        Verified("test-load", s"$uri/$csvDir", 1L, NeptuneLoadCounters(4L, 0L, 0L, 0L, 0L))
      assertEquals(f.advance(client), expected)
      assertEquals(transport.accepted, 1)
      assertEquals(transport.statusReads, 3)
    finally client.close()
  }

  test("the facade refuses substituted publication pins, typed bytes and additional CSVs") {
    val transport = new LoaderTransport
    val client = transport.client(1)
    try
      val f = new Fixture
      val otherHash = hash("another publication".getBytes(UTF_8))
      val changedIndex = f.approval.copy(publicationIndexHash = otherHash)
      val changedManifests = f.approval.copy(loadManifestsHash = otherHash)
      val otherRun = "run:" + "0" * 32
      intercept[IllegalArgumentException](f.advance(client, changedIndex))
      intercept[IllegalArgumentException](f.advance(client, changedManifests))
      intercept[IllegalArgumentException](f.advance(client, f.approval.copy(runId = otherRun)))
      val typed = new Fixture
      typed.mutate(typedPart)
      intercept[IllegalArgumentException](typed.advance(client))
      f.extraCsv()
      intercept[IllegalArgumentException](f.advance(client))
      assertEquals(f.claims + typed.claims, 0)
      assertEquals(transport.accepted, 0)
      assertEquals(transport.statusReads, 0)
    finally client.close()
  }

  test("the facade holds ambiguous POST outcomes without a second submit or status call") {
    import SparkNeptuneLoadResult.*
    val f = new Fixture
    val transport = new LoaderTransport
    val client = transport.client(1)
    try
      assertEquals(f.advance(client), Held(SubmitOutcome.Unknown))
      assertEquals(f.advance(client), Held(SubmitOutcome.Unknown))
      assertEquals(transport.accepted, 1)
      assertEquals(transport.statusReads, 0)
    finally client.close()
  }

  test("a sealed CSV for a different researcher refuses the facade before submission") {
    val f = new Fixture(
      csvFiles =
        changeFile(vertices)(_.replace(node.nodeId, "researcher:orcid:0000-0001-5109-3700"))
    )
    val transport = new LoaderTransport(loseFirstStartReply = false)
    val client = transport.client(1)
    try
      intercept[IllegalArgumentException](f.advance(client))
      assertEquals(f.claims, 0)
      assertEquals(transport.accepted, 0)
    finally client.close()
  }

  test("sealed CSV edge endpoints, labels, properties and provenance agree with typed records") {
    val transport = new LoaderTransport(loseFirstStartReply = false)
    val client = transport.client(1)
    try
      val mismatches = Vector(
        edge.toId -> edge.fromId,
        "AUTHORED" -> "RESOLVES_TO",
        "\"0\"" -> "\"999\"",
        "graph-v1" -> "unknown-policy"
      )
      for (expected, changed) <- mismatches do
        val f = new Fixture(graphWithEdge, changeFile(edges)(_.replace(expected, changed)))
        val failure = intercept[IllegalArgumentException](f.advance(client))
        assert(failure.getMessage.contains("Neptune CSV row differs from its typed graph row"))
        assertEquals(f.claims, 0)
      assertEquals(transport.accepted, 0)
    finally client.close()
  }

  test("a fixed Spark CSV refuses an omitted populated vertex property before claiming") {
    val f = new Fixture(csvFiles = sparkVertexFiles)
    val transport = new LoaderTransport(loseFirstStartReply = false)
    val client = transport.client(1)
    try
      intercept[IllegalArgumentException](f.advance(client))
      assertEquals(f.claims, 0)
      assertEquals(transport.accepted, 0)
    finally client.close()
  }

  test("a fixed Spark CSV refuses an omitted populated edge property before claiming") {
    val changed = edge.copy(properties = edge.properties.updated("unpublished", "populated"))
    val f = new Fixture(graphWithEdge.copy(edges = Vector(changed)), sparkEdgeFiles)
    val transport = new LoaderTransport(loseFirstStartReply = false)
    val client = transport.client(1)
    try
      intercept[IllegalArgumentException](f.advance(client))
      assertEquals(f.claims, 0)
      assertEquals(transport.accepted, 0)
    finally client.close()
  }

  test("fixed Spark CSV headers can carry all populated vertex and edge properties") {
    val own = graph.nodes.head
    val completeVertex = graph.copy(nodes = Vector(own.copy(properties = own.properties - "orcid")))
    assertEquals(new Fixture(completeVertex, sparkVertexFiles).run(), SubmitOutcome.Submitted)
    assertEquals(new Fixture(graphWithEdge, sparkEdgeFiles).run(), SubmitOutcome.Submitted)
  }

  test("verification accepts reordered shards and quoted multiline values and refuses repeats") {
    def shardFiles(replaceLast: Boolean)(batch: GraphBatch): Vector[(String, Array[Byte])] =
      val original = encodedFiles(batch).toMap
      val text = new String(original(vertices), UTF_8)
      val headerEnd = text.indexOf('\n') + 1
      val second = text.indexOf(s"\n\"${edge.toId}\"") + 1
      assert(second > headerEnd)
      val header = text.take(headerEnd)
      val firstRow = text.substring(headerEnd, second)
      val lastRow = if replaceLast then firstRow else text.substring(second)
      Vector(
        vertices -> (header + lastRow).getBytes(UTF_8),
        s"${csvDir}vertices-part-00001.csv" -> (header + firstRow).getBytes(UTF_8),
        edges -> original(edges)
      )

    val accepted = new Fixture(graphWithEdge, shardFiles(false))
    assertEquals(accepted.run(), SubmitOutcome.Submitted)
    val doubled = new Fixture(graphWithEdge, shardFiles(true))
    val failure = intercept[IllegalArgumentException](doubled.run())
    assert(failure.getMessage.contains("Neptune CSV identifier is unknown or repeated"))
    assertEquals(doubled.claims, 0)
    assertEquals(doubled.startRequests.size, 0)
  }

  test("terminal readback refuses failure, errors, missing rows and a different source") {
    import SparkNeptuneLoadResult.*
    val f = new Fixture
    val transport = new LoaderTransport(loseFirstStartReply = false)
    val client = transport.client(1)
    try
      transport.statusReply = loaderStatus("LOAD_FAILED")
      assertEquals(f.advance(client), Rejected("test-load", "LOAD_FAILED", None))
      transport.statusReply = loaderStatus()
      transport.statusReply("payload")("overallStatus")("parsingErrors") = ujson.Num(1)
      assertEquals(
        f.advance(client),
        Rejected("test-load", "LOAD_COMPLETED", Some(NeptuneLoadCounters(4L, 0L, 1L, 0L, 0L)))
      )
      transport.statusReply = loaderStatus()
      transport.statusReply("payload")("overallStatus")("totalRecords") = ujson.Num(0)
      assertEquals(
        f.advance(client),
        Rejected("test-load", "LOAD_COMPLETED", Some(NeptuneLoadCounters(0L, 0L, 0L, 0L, 0L)))
      )
      transport.statusReply = loaderStatus(source = s"$uri/replay/")
      intercept[IllegalArgumentException](f.advance(client))
      assertEquals(transport.accepted, 1)
    finally client.close()
  }

  test("an extra CSV appearing during the load invalidates terminal readback") {
    val f = new Fixture
    val transport = new LoaderTransport(loseFirstStartReply = false)
    val client = transport.client(1)
    try
      transport.duringStatus = () => f.extraCsv()
      intercept[IllegalArgumentException](f.advance(client))
      intercept[IllegalArgumentException](f.advance(client))
      assertEquals(transport.accepted, 1)
      assertEquals(transport.statusReads, 1)
    finally client.close()
  }

  test("a Phase 15 integrated-shape export just above 100,000 vertices is verified and loaded") {
    val works = IntegratedGraphShape.works(fromVertices = 100000L)
    val batch = IntegratedGraphShape.batch(works, node.provenance.runId)
    assert(batch.nodes.size > 100000)
    assertEquals(batch.edges.size.toLong, works * IntegratedGraphShape.EdgesPerWork)
    val f = new Fixture(batch, typedParts = 16)
    val transport = new LoaderTransport(loseFirstStartReply = false)
    transport.statusReply("payload")("overallStatus")("totalRecords") = batch.nodes.size * 12
    val client = transport.client(1)
    try
      f.advance(client) match
        case SparkNeptuneLoadResult.Verified(_, source, rows, _) =>
          assertEquals(source, s"$uri/$csvDir")
          assertEquals(rows, batch.nodes.size.toLong + batch.edges.size)
        case other => fail(s"expected a verified load, got $other")
      assertEquals(transport.accepted, 1)
    finally client.close()
  }

  private def typedRows(batch: GraphBatch): Long =
    (batch.nodes.size + batch.edges.size + batch.coauthors.size + batch.works.size).toLong

  private def verifier(f: Fixture, heapBytes: Long = 8L << 30) =
    new S3NeptuneArtifactVerifier(f.s3Client, uri, f.publicationHash, heapBytes)

  private def verifyApproved(f: Fixture, heapBytes: Long = 8L << 30) =
    verifier(f, heapBytes).verifyApproved(f.manifest.runId, f.approval.loadManifestsHash)

  test("typed graph bounds derive from the signed integrated manifest work bound") {
    val signed = ujson.read(Files.readString(Path.of("experiments/phase15-course/integrated.json")))
    val maximumWorks = signed("dataset_requirements")("maximum_dblp_works").num.toLong
    assertEquals(S3NeptuneArtifactVerifier.MaxDblpWorks, maximumWorks)
    assertEquals(S3NeptuneArtifactVerifier.MaxTypedRows, 3264000L)
    // The integrated shape at the signed work bound fits with the stated margin.
    val shapeRows = maximumWorks * IntegratedGraphShape.TypedRowsPerWork
    assert(shapeRows * 165 / 100 <= S3NeptuneArtifactVerifier.MaxTypedRows, shapeRows)
    assert(S3NeptuneArtifactVerifier.MaxReadBytes <= Int.MaxValue.toLong * 4)
    assert(S3NeptuneArtifactVerifier.MaxObjectBytes < Int.MaxValue.toLong)
  }

  test("declared typed rows above the bound are refused before any typed part is read") {
    // One part above the bound, then three parts each within it whose sum is above it.
    for parts <- Vector(1, 3) do
      val over = new Fixture(
        graphWithEdge,
        typedParts = parts,
        extraDeclaredRows = S3NeptuneArtifactVerifier.MaxTypedRows - typedRows(graphWithEdge) + 1L
      )
      val failure = intercept[IllegalArgumentException](verifyApproved(over))
      assert(failure.getMessage.contains("outside the bounded export"), failure.getMessage)
      assertEquals(over.typedReads, 0)
      assertEquals(over.claims, 0)
  }

  test("declared typed rows at the bound pass the bound and are refused by an undersized heap") {
    val atBound = S3NeptuneArtifactVerifier.MaxTypedRows
    val f = new Fixture(graphWithEdge, extraDeclaredRows = atBound - typedRows(graphWithEdge))
    val needed = S3NeptuneArtifactVerifier.HeapBaselineBytes +
      atBound * S3NeptuneArtifactVerifier.HeapBytesPerTypedRow
    val small = intercept[IllegalArgumentException](verifyApproved(f, heapBytes = needed - 1L))
    assert(small.getMessage.contains("MiB of heap"), small.getMessage)
    assertEquals(f.typedReads, 0)
    // With enough heap the bound admits it; the part then holds fewer rows than it declares.
    val large = intercept[IllegalArgumentException](verifyApproved(f, heapBytes = needed))
    assert(large.getMessage.contains("record count mismatch"), large.getMessage)
    assertEquals(f.typedReads, 1)
  }

  test("the production verifier refuses a typed graph larger than this JVM heap") {
    val rows = (Runtime.getRuntime.maxMemory / S3NeptuneArtifactVerifier.HeapBytesPerTypedRow) + 1L
    assume(rows <= S3NeptuneArtifactVerifier.MaxTypedRows, "this JVM heap exceeds the row bound")
    val f = new Fixture(graphWithEdge, extraDeclaredRows = rows)
    val failure = intercept[IllegalArgumentException](f.run())
    assert(failure.getMessage.contains("MiB of heap"), failure.getMessage)
    assertEquals(f.typedReads, 0)
    assertEquals(f.claims, 0)
  }

  test("a sample-sized export verifies at exactly its heap requirement and not one byte below") {
    val f = new Fixture(graphWithEdge)
    val needed = S3NeptuneArtifactVerifier.HeapBaselineBytes +
      typedRows(graphWithEdge) * S3NeptuneArtifactVerifier.HeapBytesPerTypedRow
    intercept[IllegalArgumentException](verifyApproved(f, heapBytes = needed - 1L))
    assertEquals(verifyApproved(f, heapBytes = needed)._2.recordCount, f.manifest.recordCount)
    intercept[IllegalArgumentException](verifier(f, heapBytes = 0L))
  }

  test("the publication index accepts exactly the row cap and refuses one more") {
    def rows(n: Int) =
      (1 to n).iterator.map(i => f"replay/graph/part-$i%08d" -> s"sha256:${"a" * 64}")
    assertEquals(S3NeptuneArtifactVerifier.MaxIndexRows, 400000)
    assertEquals(
      S3NeptuneArtifactVerifier.uniqueDigests(rows(S3NeptuneArtifactVerifier.MaxIndexRows)).size,
      S3NeptuneArtifactVerifier.MaxIndexRows
    )
    intercept[IllegalArgumentException](
      S3NeptuneArtifactVerifier.uniqueDigests(rows(S3NeptuneArtifactVerifier.MaxIndexRows + 1))
    )
  }

  test("a metadata read of exactly the byte cap passes the size bound, one above fails it") {
    assertEquals(S3NeptuneArtifactVerifier.MaxMetadataBytes, 64L * 1024 * 1024)
    val at = new Fixture(graphWithEdge)
    at.reportedLength =
      Map(s"$root/_load-manifests.ndjson" -> S3NeptuneArtifactVerifier.MaxMetadataBytes)
    val atError = intercept[IllegalArgumentException](verifyApproved(at))
    assert(!atError.getMessage.contains("exceeds the approved read"), atError.getMessage)
    val above = new Fixture(graphWithEdge)
    above.reportedLength =
      Map(s"$root/_load-manifests.ndjson" -> (S3NeptuneArtifactVerifier.MaxMetadataBytes + 1L))
    val aboveError = intercept[IllegalArgumentException](verifyApproved(above))
    assert(aboveError.getMessage.contains("exceeds the approved read"), aboveError.getMessage)
  }

  test("object reads above the per-object bounds are refused before their bytes are consumed") {
    val typed = new Fixture(graphWithEdge)
    typed.reportedLength = Map(
      s"$root/$typedPart" -> (S3NeptuneArtifactVerifier.MaxObjectBytes + 1L)
    )
    val part = intercept[IllegalArgumentException](verifyApproved(typed))
    assert(part.getMessage.contains("exceeds the approved read"), part.getMessage)
    val metadata = new Fixture(graphWithEdge)
    metadata.reportedLength = Map(
      s"$root/_load-manifests.ndjson" -> (S3NeptuneArtifactVerifier.MaxMetadataBytes + 1L)
    )
    val index = intercept[IllegalArgumentException](verifyApproved(metadata))
    assert(index.getMessage.contains("exceeds the approved read"), index.getMessage)
    assertEquals(metadata.typedReads, 0)
  }
