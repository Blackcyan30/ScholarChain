package scholarchain.contracts

import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.time.Duration
import java.util.{HexFormat, UUID}

import scala.jdk.CollectionConverters.*
import scala.util.Using
import scala.util.control.NonFatal

import scholarchain.contracts.AwsStorageIntegrationGuards.{cleanupVectorAndSource, phase15Profile}
import scholarchain.contracts.ContractSupport.decoded
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*
import scholarchain.storage.dynamodb.*
import scholarchain.storage.embeddings.S3BoundedTextReader
import scholarchain.storage.neptune.*
import scholarchain.storage.s3.*
import scholarchain.storage.vectors.*

import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.retries.StandardRetryStrategy
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.{AttributeValue, DeleteItemRequest}
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.{
  CancelLoaderJobRequest,
  ExecuteOpenCypherQueryRequest,
  GetLoaderJobStatusRequest
}
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.{DeleteObjectRequest, HeadObjectRequest}
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.s3vectors.model.{DeleteVectorsRequest, GetVectorsRequest}

/** Phase 15 only. Registering a skipped test must not construct an SDK client or resolve
  * credentials.
  */
class AwsStorageIntegrationSuite extends munit.FunSuite {
  private val region = Region.US_EAST_2
  private val maxFileBytes = 8192
  private val normalPolls = 8
  private val cancelPolls = 4
  private val profile = phase15Profile(
    sys.props.get("scholarchain.aws.it.live"),
    sys.env.get("SCHOLARCHAIN_AWS_IT_PROFILE")
  )

  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(3, "minutes")

  test("Phase 15 wire fixtures are available in the dedicated test configuration") {
    decoded[WorkRecord]("WorkRecord")
    decoded[GraphNode]("GraphNode")
    decoded[GraphEdge]("GraphEdge")
  }

  private final case class FixtureConfig(
      s3Bucket: String,
      vectorBucket: String,
      dynamoTables: Map[Table, String],
      neptuneEndpoint: URI,
      loaderRole: String
  )

  private def config(namedProfile: String): FixtureConfig = {
    def field(suffix: String, pattern: String): String = {
      val name = s"SCHOLARCHAIN_AWS_IT_$suffix"
      val value = sys.env.getOrElse(name, "")
      require(value.matches(pattern), s"Missing or invalid $name")
      value
    }

    require(namedProfile.matches("[A-Za-z0-9_.-]{1,64}"), "Invalid integration profile name")
    field("DISPOSABLE", "phase15")
    val bucketPattern = "scholarchain-it-[a-z0-9](?:[a-z0-9-]{0,46}[a-z0-9])?"
    val s3Bucket = field("S3_BUCKET", bucketPattern)
    val vectorBucket = field("VECTOR_BUCKET", bucketPattern)
    val dynamoPrefix = field("DYNAMO_PREFIX", "scholarchain-it-[a-z0-9-]{1,40}-")
    val host = field(
      "NEPTUNE_HOST",
      "scholarchain-it-[a-z0-9-]{1,40}\\.cluster-[a-z0-9]+\\.us-east-2\\.neptune\\.amazonaws\\.com"
    )
    val role =
      field("NEPTUNE_LOADER_ROLE", "arn:aws:iam::[0-9]{12}:role/[A-Za-z0-9_+=,.@/-]{1,128}")
    FixtureConfig(
      s3Bucket,
      vectorBucket,
      Table.values.map(table => table -> s"$dynamoPrefix$table").toMap,
      URI.create(s"https://$host:8182"),
      role
    )
  }

  private def live(name: String)(
      body: (FixtureConfig, ProfileCredentialsProvider, String) => Unit
  ): Unit = profile match {
    case None               => test(name.ignore) {}
    case Some(namedProfile) =>
      test(name) {
        val settings = config(namedProfile)
        val token = UUID.randomUUID().toString
        println(s"Phase 15 storage fixture token: $token")
        Using.resource(ProfileCredentialsProvider.create(namedProfile)) { credentials =>
          body(settings, credentials, token)
        }
      }
  }

  private def overrideConfig: ClientOverrideConfiguration =
    ClientOverrideConfiguration
      .builder()
      .apiCallTimeout(Duration.ofSeconds(5))
      .apiCallAttemptTimeout(Duration.ofSeconds(4))
      .retryStrategy(StandardRetryStrategy.builder().maxAttempts(1).build())
      .build()

  private def s3(credentials: ProfileCredentialsProvider): S3Client =
    S3Client
      .builder()
      .region(region)
      .credentialsProvider(credentials)
      .overrideConfiguration(overrideConfig)
      .build()

  private def dynamo(credentials: ProfileCredentialsProvider): DynamoDbClient =
    DynamoDbClient
      .builder()
      .region(region)
      .credentialsProvider(credentials)
      .overrideConfiguration(overrideConfig)
      .build()

  private def vectors(credentials: ProfileCredentialsProvider): S3VectorsClient =
    S3VectorsClient
      .builder()
      .region(region)
      .credentialsProvider(credentials)
      .overrideConfiguration(overrideConfig)
      .build()

  private def neptune(
      settings: FixtureConfig,
      credentials: ProfileCredentialsProvider
  ): NeptunedataClient =
    NeptunedataClient
      .builder()
      .region(region)
      .credentialsProvider(credentials)
      .endpointOverride(settings.neptuneEndpoint)
      .overrideConfiguration(overrideConfig)
      .build()

  private def withCleanup(body: => Unit)(steps: (() => Unit)*): Unit = {
    var failure = Option.empty[Throwable]
    try body
    catch {
      case error: InterruptedException => failure = Some(error)
      case NonFatal(error)             => failure = Some(error)
    }
    steps.foreach { clean =>
      try clean()
      catch {
        case NonFatal(error) =>
          failure match {
            case Some(initial) => if (initial ne error) initial.addSuppressed(error)
            case None          => failure = Some(error)
          }
      }
    }
    failure.foreach(throw _)
  }

  private def runId(token: String): String =
    "run:" + IdHash.digest("scholarchain/aws-it/v1", Seq(token))

  private def hash(bytes: Vector[Byte]): String =
    "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toArray))

  private def stored(bytes: Vector[Byte], sources: Vector[String]): StoredObject = {
    require(bytes.nonEmpty && bytes.size <= maxFileBytes, "Fixture object exceeds its byte cap")
    StoredObject(bytes, hash(bytes), sources)
  }

  private def readOwned(client: S3Client, path: ObjectPath): Option[StoredObject] =
    S3BoundedTextReader(client).get(path.bucket, path.key, maxFileBytes)

  private def deleteOwnedS3(client: S3Client, path: ObjectPath, expected: StoredObject): Unit =
    readOwned(client, path).foreach { actual =>
      assertEquals(actual, expected, "Refusing to delete a non-fixture S3 object")
      val head =
        client.headObject(HeadObjectRequest.builder().bucket(path.bucket).key(path.key).build())
      assertEquals(head.contentLength().longValue(), expected.bytes.size.toLong)
      val delete = DeleteObjectRequest.builder().bucket(path.bucket).key(path.key)
      Option(head.versionId()).filter(_.nonEmpty) match {
        case Some(version) => delete.versionId(version)
        case None          =>
          val etag = Option(head.eTag()).filter(_.nonEmpty).getOrElse(fail("Missing S3 ETag"))
          delete.ifMatch(etag)
      }
      client.deleteObject(delete.build())
      ()
    }

  private def deleteOwnedDynamo(
      client: DynamoDbClient,
      table: String,
      pk: String,
      sk: String,
      marker: String
  ): Unit = {
    def string(value: String): AttributeValue = AttributeValue.builder().s(value).build()
    client.deleteItem(
      DeleteItemRequest
        .builder()
        .tableName(table)
        .key(Map("pk" -> string(pk), "sk" -> string(sk)).asJava)
        .conditionExpression("attribute_not_exists(pk) OR begins_with(#payload, :marker)")
        .expressionAttributeNames(Map("#payload" -> "payload").asJava)
        .expressionAttributeValues(Map(":marker" -> string(marker)).asJava)
        .build()
    )
    ()
  }

  live("Phase 15: ordinary S3 adapter writes, verifies, and removes one object") {
    (settings, credentials, token) =>
      Using.resource(s3(credentials)) { client =>
        val path = ObjectPath(settings.s3Bucket, Zone.Reports, runId(token), "it-v1", "fixture.txt")
        val contents =
          stored(s"ScholarChain fixture $token".getBytes(UTF_8).toVector, Vector(s"it:$token"))
        withCleanup {
          val adapter = S3ObjectStore(client)
          assert(adapter.putIfAbsent(path.bucket, path.key, contents))
          assertEquals(readOwned(client, path), Some(contents))
        }(() => deleteOwnedS3(client, path, contents))
      }
  }

  live("Phase 15: DynamoDB adapter conditionally writes, replays and removes one row") {
    (settings, credentials, token) =>
      Using.resource(dynamo(credentials)) { client =>
        val pk = StableIds.queryId(token)
        val sk = "storage-it"
        val marker = s"$token:"
        val key = TableKey.querySession(pk, sk)
        val row = StoredItem(key, s"${marker}created", 1, None)
        withCleanup {
          val port = new AwsDynamoPort(client, settings.dynamoTables)
          val store = DynamoStore(port)
          assertEquals(store.create(row), WriteResult.Written)
          assertEquals(store.create(row), WriteResult.Replayed)
          val next = row.copy(payload = s"${marker}updated", revision = 2)
          assertEquals(store.replace(next, 1), WriteResult.Written)
          assertEquals(port.get(key), Some(next))
        }(() =>
          deleteOwnedDynamo(client, settings.dynamoTables(Table.QuerySession), pk, sk, marker)
        )
      }
  }

  live("Phase 15: S3 Vectors adapter publishes one vector and its S3 provenance") {
    (settings, credentials, token) =>
      Using.Manager { use =>
        val objects = use(s3(credentials))
        val client = use(vectors(credentials))
        val path = ObjectPath(settings.s3Bucket, Zone.Reports, runId(token), "it-v1", "vector.txt")
        val text = s"ScholarChain vector fixture $token"
        val contents = stored(text.getBytes(UTF_8).toVector, Vector(s"it:$token"))
        val fixture = decoded[WorkRecord]("WorkRecord")
        val model = "fixture-model@v1#2"
        val documentType = DocumentType.PaperAbstract
        val documentId =
          SemanticDocument.stableId(fixture.workId, token, documentType, None, contents.hash)
        val uri = s"s3://${path.bucket}/${path.key}"
        val document = SemanticDocument(
          documentId,
          documentType,
          fixture.workId,
          token,
          None,
          2019,
          2019,
          contents.hash,
          uri,
          contents.sourceReferences,
          fixture.provenance.copy(runId = runId(token))
        )
        val input = VectorInput(document, model, Vector(1.0f, 0.0f), Map.empty)
        val index = VectorIndex.Paper
        val read = GetVectorsRequest
          .builder()
          .vectorBucketName(settings.vectorBucket)
          .indexName(index.name)
          .keys(input.key)
          .returnMetadata(true)
          .returnData(true)
          .build()
        val policy = VectorPolicy(1, 1024, 2, 1, 1, 4096, Set.empty)
        var mayHaveWritten = false
        var writeConfirmed = false
        def owned(metadata: software.amazon.awssdk.core.document.Document): Unit = {
          val fields = metadata.asMap()
          assertEquals(fields.get("textS3Uri").asString(), uri)
          assertEquals(fields.get("textHash").asString(), contents.hash)
          assertEquals(fields.get("runId").asString(), runId(token))
        }
        withCleanup {
          assert(S3ObjectStore(objects).putIfAbsent(path.bucket, path.key, contents))
          assert(client.getVectors(read).vectors().isEmpty, "Fixture vector key is already in use")
          val store = VectorStore(AwsVectorPort(client), settings.vectorBucket, policy)
          mayHaveWritten = true
          val result = store.write(index, Vector(input))
          writeConfirmed = result.written.contains(input.key)
          assertEquals(result.written, Vector(input.key))
          assertEquals(result.rejected.size + result.unknown.size, 0)
          val hits = client.getVectors(read).vectors().asScala.toVector
          assertEquals(hits.map(_.key()), Vector(input.key))
          assertEquals(
            hits.head.data().float32().asScala.map(_.floatValue()).toVector,
            input.values
          )
          owned(hits.head.metadata())
        }(() =>
          cleanupVectorAndSource(s"${settings.vectorBucket}/${index.name}/${input.key}", uri) {
            if (mayHaveWritten) {
              val hits = client.getVectors(read).vectors().asScala.toVector
              assert(hits.size <= 1)
              assert(hits.nonEmpty || writeConfirmed, "An ambiguous vector write is unresolved")
              hits.foreach { hit =>
                assertEquals(hit.key(), input.key)
                owned(hit.metadata())
                client.deleteVectors(
                  DeleteVectorsRequest
                    .builder()
                    .vectorBucketName(settings.vectorBucket)
                    .indexName(index.name)
                    .keys(input.key)
                    .build()
                )
              }
            }
          }(deleteOwnedS3(objects, path, contents))
        )
      }.get
  }

  private val terminal = Set(
    "LOAD_COMPLETED",
    "LOAD_CANCELLED_BY_USER",
    "LOAD_CANCELLED_DUE_TO_ERRORS",
    "LOAD_UNEXPECTED_ERROR",
    "LOAD_FAILED",
    "LOAD_COMMITTED_W_WRITE_CONFLICTS"
  )

  private def poll(
      client: NeptunedataClient,
      loadId: String,
      limit: Int
  ): Option[String] =
    Iterator
      .range(0, limit)
      .map { index =>
        if (index > 0) Thread.sleep(1000)
        val request = GetLoaderJobStatusRequest
          .builder()
          .loadId(loadId)
          .details(false)
          .errors(false)
          .build()
        val status = client
          .getLoaderJobStatus(request)
          .payload()
          .asMap()
          .get("overallStatus")
          .asMap()
          .get("status")
          .asString()
        status
      }
      .find(terminal.contains)

  private def graphQuery(
      client: NeptunedataClient,
      query: String,
      ids: Map[String, String]
  ): software.amazon.awssdk.core.document.Document =
    client
      .executeOpenCypherQuery(
        ExecuteOpenCypherQueryRequest
          .builder()
          .openCypherQuery(query)
          .parameters(
            ujson.write(ujson.Obj.from(ids.map((name, value) => name -> ujson.Str(value))))
          )
          .build()
      )
      .results()

  live("Phase 15: Neptune adapter verifies, starts and cleans an owned CSV loader manifest") {
    (settings, credentials, token) =>
      Using.Manager { use =>
        val objects = use(s3(credentials))
        val rows = use(dynamo(credentials))
        val client = use(neptune(settings, credentials))
        val run = runId(token)
        val node = decoded[GraphNode]("GraphNode")
        val mention = StableIds.mentionId(SourceType.Dblp, s"conf/kdd/$token", 0)
        val anchor = StableIds.Anchor.mention(mention).fold(e => fail(e.toString), identity)
        val researcherId =
          StableIds.scholarChainResearcherId(anchor).fold(e => fail(e.toString), identity)
        val workId = StableIds.scholarChainWorkId(s"scholarchain fixture $token", Some(2019), None)
        val provenance = node.provenance.copy(runId = run)
        val researcher = node.copy(
          nodeId = researcherId,
          label = s"Fixture $token",
          properties = Map.empty,
          provenance = provenance
        )
        val work =
          GraphNode(workId, NodeClass.Work, s"Work $token", Map("year" -> "2019"), provenance)
        val authored = decoded[GraphEdge]("GraphEdge")
        val edgeId = StableIds.graphEdgeId(
          authored.edgeType,
          researcherId,
          workId,
          provenance.policyVersion.get,
          provenance.sourceRecordIds
        )
        val edge = authored.copy(
          edgeId = edgeId,
          fromId = researcherId,
          toId = workId,
          provenance = provenance
        )
        val batch = GraphBatch(Vector(researcher, work), Vector(edge), Vector.empty, Vector.empty)
        val csv = NeptuneCsv.encode(batch)
        val vertices = ObjectPath(settings.s3Bucket, Zone.Graph, run, "it-v1", "vertices.csv")
        val edges = vertices.copy(name = "edges.csv")
        val refs = Vector(s"it:$token")
        val files = Vector(vertices -> stored(csv.vertices, refs), edges -> stored(csv.edges, refs))
        def bundleHash(blobs: Vector[Vector[Byte]]): String =
          hash(
            blobs.flatMap(bytes =>
              ByteBuffer.allocate(4).putInt(bytes.size).array().toVector ++ bytes
            )
          )
        val manifest = LoadManifest(
          run,
          "NEPTUNE",
          s"s3://${vertices.bucket}/${vertices.key.stripSuffix("vertices.csv")}",
          bundleHash(files.map(_._2.bytes)),
          3L,
          refs,
          provenance
        )
        val adapter = NeptuneAdapter(client)
        val port = new AwsDynamoPort(rows, settings.dynamoTables)
        val entry = "neptune-it"
        val marker = s"$token:"
        val claimRow = StoredItem(TableKey.runLedger(run, entry), s"${marker}claimed", 1, None)
        val ids = Map("researcher" -> researcherId, "work" -> workId, "edge" -> edgeId)
        var mayHaveStarted = false
        var loadId = Option.empty[String]
        var finished = Option.empty[String]
        val verifier = new ArtifactVerifier {
          def verify(candidate: LoadManifest): VerifiedArtifact = {
            assertEquals(candidate, manifest)
            val observed = files.map { (path, expected) =>
              val actual = readOwned(objects, path).getOrElse(fail("Fixture CSV is missing"))
              assertEquals(actual, expected)
              actual.bytes
            }
            VerifiedArtifact(candidate.artifactUri, bundleHash(observed), 3L, batch)
          }
        }
        val ledger = new SubmissionLedger {
          def claim(candidate: LoadManifest): Claim = {
            assertEquals(candidate, manifest)
            mayHaveStarted = port.putIfAbsent(claimRow)
            if (mayHaveStarted) Claim.Acquired else Claim.Conflict
          }

          def submitted(candidate: LoadManifest, response: Map[String, String]): Unit = {
            assertEquals(candidate, manifest)
            loadId = response.get("loadId")
            assert(
              port.putIfRevision(
                claimRow.copy(payload = s"${marker}${loadId.get}", revision = 2),
                1
              )
            )
          }

          def unknown(candidate: LoadManifest): Unit = {
            assertEquals(candidate, manifest)
            port.putIfRevision(claimRow.copy(payload = s"${marker}unknown", revision = 2), 1)
            ()
          }
        }

        def requireInactive(): Unit =
          if (mayHaveStarted && finished.isEmpty) {
            val known = loadId.getOrElse(fail(s"Unknown Neptune start; recover fixture $token"))
            // A load can become terminal just before cancellation. Poll even if cancel fails.
            var cancelError = Option.empty[Throwable]
            try client.cancelLoaderJob(CancelLoaderJobRequest.builder().loadId(known).build())
            catch { case NonFatal(error) => cancelError = Some(error) }
            finished = poll(client, known, cancelPolls)
            if (finished.isEmpty)
              throw new IllegalStateException(
                s"Neptune load $known is not terminal; fixture $token",
                cancelError.orNull
              )
          }

        def whenInactive(action: => Unit): Unit =
          if (!mayHaveStarted || finished.nonEmpty) action

        withCleanup {
          assert(adapter.query(ReadQueries.researcher(researcherId)).asList().isEmpty)
          assert(
            graphQuery(
              client,
              "MATCH (w:Work) WHERE id(w) = $work RETURN id(w) LIMIT 1",
              Map("work" -> workId)
            ).asList().isEmpty
          )
          files.foreach { (path, value) =>
            assert(S3ObjectStore(objects).putIfAbsent(path.bucket, path.key, value))
          }
          val coordinator = LoadCoordinator(adapter, verifier, ledger)
          assertEquals(
            coordinator.submit(manifest, batch, LoaderConfig(settings.loaderRole, region.id())),
            SubmitOutcome.Submitted
          )
          finished = poll(client, loadId.getOrElse(fail("No loader ID")), normalPolls)
          assertEquals(finished, Some("LOAD_COMPLETED"))
          val result = adapter.query(ReadQueries.researcher(researcherId)).asList().asScala.toVector
          assertEquals(
            result.map(_.asMap().get("r").asMap().get("~id").asString()),
            Vector(researcherId)
          )
          val relationship = graphQuery(
            client,
            "MATCH (r:Researcher)-[a:AUTHORED]->(w:Work) " +
              "WHERE id(r) = $researcher AND id(w) = $work AND id(a) = $edge " +
              "RETURN id(a) AS edgeId LIMIT 1",
            ids
          )
          assertEquals(
            relationship.asList().asScala.map(_.asMap().get("edgeId").asString()).toVector,
            Vector(edgeId)
          )
        }(
          () => requireInactive(),
          () =>
            if (finished.nonEmpty) {
              graphQuery(
                client,
                "MATCH (r:Researcher)-[a:AUTHORED]->(w:Work) " +
                  "WHERE id(r) = $researcher AND r.displayName = $researcherName " +
                  "AND id(w) = $work AND w.displayName = $workName AND id(a) = $edge DELETE a",
                ids ++ Map("researcherName" -> researcher.label, "workName" -> work.label)
              )
              ()
            },
          () =>
            if (finished.nonEmpty) {
              graphQuery(
                client,
                "MATCH (n) WHERE (id(n) = $researcher AND n.displayName = $researcherName) " +
                  "OR (id(n) = $work AND n.displayName = $workName) DELETE n",
                (ids - "edge") ++ Map(
                  "researcherName" -> researcher.label,
                  "workName" -> work.label
                )
              )
              ()
            },
          () => whenInactive(deleteOwnedS3(objects, vertices, files.head._2)),
          () => whenInactive(deleteOwnedS3(objects, edges, files.last._2)),
          () =>
            whenInactive(
              deleteOwnedDynamo(
                rows,
                settings.dynamoTables(Table.RunLedger),
                run,
                entry,
                marker
              )
            )
        )
      }.get
  }
}
