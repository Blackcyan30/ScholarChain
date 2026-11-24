package scholarchain.contracts

import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.security.MessageDigest
import java.text.Normalizer
import java.util.HexFormat

import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.Using

import scholarchain.contracts.ContractSupport.Family
import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.storage.dynamodb.*
import scholarchain.storage.embeddings.*
import scholarchain.storage.neptune.GraphBatch
import scholarchain.storage.s3.*
import scholarchain.storage.vectors.*

/** Offline replay of a completed SparkExportMain run/window directory. */
object SparkFixtureReplay {
  def main(args: Array[String]): Unit = {
    require(args.length == 1, "usage: SparkFixtureReplay <Spark run/window output directory>")
    new Replay(Path.of(args(0)).toRealPath()).run()
  }

  private def equal[A](actual: A, expected: A, clue: => String): Unit =
    assert(actual == expected, s"$clue: expected $expected, got $actual")

  private def digest(bytes: Array[Byte]): String =
    "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

  private def parts(directory: Path): Vector[Path] =
    Using.resource(Files.list(directory)) { paths =>
      paths.iterator().asScala.filter(_.getFileName.toString.startsWith("part-")).toVector.sorted
    }

  private case class Row(location: String, text: String) {
    val json: ujson.Value = ujson.read(text)
    val label: String = json("recordType").str
    equal(json("schemaVersion"), ujson.Num(1), location)

    def read[A](family: Family[A]): A =
      family
        .readValidated(text)
        .fold(error => throw new AssertionError(s"$location: ${error.message}"), identity)
  }

  private def rows(file: Path): Vector[Row] =
    Files
      .readAllLines(file, UTF_8)
      .asScala
      .zipWithIndex
      .map { (line, index) =>
        Row(s"$file:${index + 1}", line)
      }
      .toVector

  private def records[A](input: Vector[Row], family: Family[A]): Vector[A] =
    input.filter(_.label == family.name).map(_.read(family))

  private class MemoryObjects extends ObjectStore with BoundedTextReader {
    private val entries = mutable.Map.empty[(String, String), StoredObject]

    def get(bucket: String, key: String): Option[StoredObject] = entries.get(bucket -> key)

    def get(bucket: String, key: String, maxBytes: Int): Option[StoredObject] =
      get(bucket, key).filter(_.bytes.size <= maxBytes)

    def putIfAbsent(bucket: String, key: String, value: StoredObject): Boolean = {
      val address = bucket -> key
      if (entries.contains(address)) false
      else {
        entries(address) = value
        true
      }
    }

    def seed(uri: String, bytes: Array[Byte], sources: Vector[String]): Unit = {
      val address = URI.create(uri)
      assert(
        putIfAbsent(
          address.getHost,
          address.getPath.stripPrefix("/"),
          StoredObject(
            bytes.toVector,
            digest(bytes),
            sources
          )
        ),
        s"duplicate object $uri"
      )
    }
  }

  private class MemoryDynamo extends DynamoPort {
    private val items = mutable.Map.empty[TableKey, StoredItem]

    def get(key: TableKey): Option[StoredItem] = items.get(key)

    def putIfAbsent(item: StoredItem): Boolean = {
      if (items.contains(item.key)) false
      else {
        items(item.key) = item
        true
      }
    }

    def putIfRevision(item: StoredItem, expected: Long): Boolean = {
      val matches = items.get(item.key).exists(_.revision == expected)
      if (matches) items(item.key) = item
      matches
    }
  }

  private class MemoryVectors extends VectorPort {
    val entries = mutable.Map.empty[String, (VectorIndex, StoredVector)]
    var submissions = 0

    def createBucket(name: String): Unit = throw new AssertionError(s"unexpected create $name")

    def createIndex(bucket: String, index: VectorIndex, dimension: Int, distance: String): Unit =
      throw new AssertionError(s"unexpected create $index in $bucket")

    def put(bucket: String, index: VectorIndex, vectors: Vector[StoredVector]): Unit = {
      equal(bucket, "phase-six-replay-vectors", "vector destination")
      submissions += 1
      vectors.foreach { vector =>
        assert(!entries.contains(vector.key), s"repeated vector submission ${vector.key}")
        entries(vector.key) = index -> vector
      }
    }

    def query(
        bucket: String,
        index: VectorIndex,
        vector: Vector[Float],
        topK: Int,
        filters: Map[String, ujson.Value]
    ): VectorQueryResult = throw new AssertionError("unexpected retrieval in loader replay")
  }

  private class Replay(root: Path) {
    private val runFile = root.resolve("_run-manifest.json")
    private val runManifest = {
      val entries = rows(runFile)
      equal(entries.size, 1, s"run manifest record count $runFile")
      entries.head.read(Family[RunManifest]("RunManifest"))
    }
    private val manifests = rows(root.resolve("_load-manifests.ndjson"))
      .map(_.read(Family[LoadManifest]("LoadManifest")))
    private val bucket = runManifest.parameters("bucket")
    private val windowStart = runManifest.parameters("windowStartYear").toInt
    private val windowEnd = runManifest.parameters("windowEndYear").toInt
    private val exportFormatVersion =
      runManifest.parameters.getOrElse("exportFormatVersion", "1").toInt
    private val vectorShardRows = 1024
    private val vectorShardBytes = (if (exportFormatVersion >= 4) 8 else 4) * 1024 * 1024
    private val base = s"s3://$bucket/spark/${root.getParent.getFileName}/${root.getFileName}/"
    private val objects = new MemoryObjects
    private val dynamo = new MemoryDynamo

    private def local(uri: String): Path = {
      assert(uri.startsWith(base), s"object outside Spark run: $uri")
      val path = root.resolve(uri.stripPrefix(base)).toRealPath()
      assert(path.startsWith(root), s"object resolves outside Spark run: $uri")
      path
    }

    private def provenance(record: Provenance, policyParameter: String): Unit = {
      equal(record.runId, runManifest.runId, "producing run")
      equal(record.policyVersion, Some(runManifest.parameters(policyParameter)), "producing policy")
      assert(record.sourceRecordIds.nonEmpty)
    }

    private def window(start: Int, end: Int): Unit =
      equal(start -> end, windowStart -> windowEnd, "inclusive export window")

    def run(): Unit = {
      equal(
        root.getParent.getFileName.toString,
        s"run_id=${runManifest.runId.stripPrefix("run:")}",
        "run directory"
      )
      equal(root.getFileName.toString, s"window=$windowStart-$windowEnd", "window directory")
      assert(runManifest.inputRunIds.nonEmpty && runManifest.inputSnapshotIds.nonEmpty)
      equal(manifests.map(_.artifactUri).distinct.size, manifests.size, "unique load manifest URIs")
      equal(
        manifests.map(_.destination).toSet,
        Set("S3", "NEPTUNE", "DYNAMODB", "S3_VECTORS"),
        "destination coverage"
      )
      manifests.foreach { manifest =>
        provenance(manifest.provenance, "graphPolicy")
        equal(manifest.runId, runManifest.runId, manifest.artifactUri)
        equal(
          manifest.provenance.sourceRecordIds.toSet,
          runManifest.inputRunIds.toSet,
          "manifest input lineage"
        )
        assert(
          runManifest.inputRunIds.forall(manifest.sourcePointers.contains),
          manifest.artifactUri
        )
        if (manifest.destination != "NEPTUNE") {
          val file = local(manifest.artifactUri)
          if (manifest.destination == "S3_VECTORS" && exportFormatVersion >= 4) {
            assert(Files.size(file) <= vectorShardBytes, s"oversized vector shard $file")
            assert(manifest.recordCount <= vectorShardRows, s"too many vector rows in $file")
          }
          equal(digest(Files.readAllBytes(file)), manifest.contentHash, manifest.artifactUri)
          if (!file.getFileName.toString.endsWith(".parquet"))
            equal(rows(file).size.toLong, manifest.recordCount, s"record count $file")
        }
      }

      val graphParts = parts(root.resolve("replay/graph"))
      val parquetParts = Using.resource(Files.walk(root.resolve("parquet"))) { files =>
        files
          .iterator()
          .asScala
          .filter { path =>
            // The load manifest Parquet mirror cannot describe its own final byte hash.
            path.getFileName.toString.endsWith(".parquet") &&
            path.getParent.getFileName.toString != "load-manifests"
          }
          .toSet
      }
      val metricsDirectory = root.resolve("replay/runtime-metrics")
      val metricParts =
        if (Files.exists(metricsDirectory)) parts(metricsDirectory) else Vector.empty
      assert(
        metricParts.nonEmpty == (exportFormatVersion >= 3),
        s"runtime metric shards do not match export format $exportFormatVersion"
      )
      val expectedS3 = graphParts.toSet ++ parquetParts ++ metricParts
      val actualS3 = paths("S3")
      assert(
        actualS3 == expectedS3,
        s"ordinary S3 artifact coverage: missing ${expectedS3 -- actualS3}, extra ${actualS3 -- expectedS3}"
      )
      val graphRows = graphParts.flatMap(rows)
      val nodes = records(graphRows, Family[GraphNode]("GraphNode"))
      val edges = records(graphRows, Family[GraphEdge]("GraphEdge"))
      val coauthors = records(graphRows, Family[CoauthorEdge]("CoauthorEdge"))
      val works = records(graphRows, Family[WorkRecord]("WorkRecord"))
      equal(
        graphRows.size,
        nodes.size + edges.size + coauthors.size + works.size,
        "graph record labels"
      )
      GraphBatch(nodes, edges, coauthors, works)
      nodes.foreach { node =>
        if (node.provenance.runId == runManifest.runId) provenance(node.provenance, "graphPolicy")
        else
          assert(
            node.provenance.snapshotId.exists(runManifest.inputSnapshotIds.contains),
            node.nodeId
          )
      }
      edges.foreach { edge =>
        provenance(edge.provenance, "graphPolicy")
        equal(
          edge.edgeId,
          StableIds.graphEdgeId(
            edge.edgeType,
            edge.fromId,
            edge.toId,
            runManifest.parameters("graphPolicy"),
            edge.provenance.sourceRecordIds
          ),
          "stable graph edge ID"
        )
      }
      val nodeIds = nodes.map(_.nodeId).toSet
      val authored =
        edges.filter(_.edgeType.wire == "AUTHORED").map(edge => edge.fromId -> edge.toId).toSet
      val teams = authored.toVector.groupMap(_._2)(_._1).view.mapValues(_.sorted).toMap
      if (metricParts.nonEmpty) verifyRuntimeMetrics(metricParts, nodes, authored, teams)
      val jointWorks = teams.toVector
        .flatMap { (work, team) =>
          team.combinations(2).map(pair => (pair(0) -> pair(1)) -> work)
        }
        .groupMap(_._1)(_._2)
        .view
        .mapValues(_.toSet)
        .toMap
      val coauthorPairs = coauthors.map(edge => edge.researcherA -> edge.researcherB)
      assert(coauthorPairs.nonEmpty, "the replay fixture needs coauthor support")
      equal(coauthorPairs.distinct.size, coauthors.size, "unique coauthor pairs")
      equal(coauthorPairs.toSet, jointWorks.keySet, "all pairs implied by authorship")
      val graphCoauthors = edges
        .filter(_.edgeType.wire == "COAUTHORED_WITH")
        .map(edge => edge.properties("coauthorEdgeId") -> edge)
        .toMap
      equal(graphCoauthors.keySet, coauthors.map(_.edgeId).toSet, "coauthor GraphEdge coverage")
      val worksById = works.map(work => work.workId -> work).toMap
      works.foreach { work =>
        assert(nodeIds(work.workId), work.workId)
        assert(
          work.provenance.snapshotId.exists(runManifest.inputSnapshotIds.contains),
          work.workId
        )
        assert(work.provenance.sourceRecordIds.contains(work.sourceRecordId), work.workId)
        assert(work.year.exists(year => year >= windowStart && year <= windowEnd), work.workId)
      }
      coauthors.foreach { edge =>
        provenance(edge.provenance, "graphPolicy")
        window(edge.windowStartYear, edge.windowEndYear)
        equal(
          edge.edgeId,
          StableIds.coauthorEdgeId(
            edge.researcherA,
            edge.researcherB,
            windowStart,
            windowEnd,
            runManifest.parameters("graphPolicy")
          ),
          "stable coauthor ID"
        )
        equal(
          edge.representativeWorkIds.toSet,
          jointWorks(edge.researcherA -> edge.researcherB),
          edge.edgeId
        )
        val influence = edge.representativeWorkIds.map { work =>
          (BigDecimal(1) / BigDecimal(teams(work).size - 1))
            .setScale(18, BigDecimal.RoundingMode.HALF_EVEN)
        }.sum
        equal(
          BigDecimal(graphCoauthors(edge.edgeId).properties("influenceWeight")),
          influence,
          edge.edgeId
        )
        equal(
          edge.representativeWorkIds.distinct.size.toLong,
          edge.jointPublicationCount,
          edge.edgeId
        )
        val years = edge.representativeWorkIds.map { work =>
          assert(
            authored(edge.researcherA -> work) && authored(edge.researcherB -> work),
            edge.edgeId
          )
          worksById(work).year.get
        }
        equal(
          years.min -> years.max,
          edge.firstCollaborationYear -> edge.lastCollaborationYear,
          edge.edgeId
        )
      }
      verifyNeptune(nodes.size + edges.size)
      val (communityIds, evidenceIds) = replayDynamo(nodes, coauthors)
      replayVectors(nodes, works, communityIds, evidenceIds)
      val runPath = ObjectPath(bucket, Zone.Reports, runManifest.runId, "v1", "spark-run.json")
      val writer = ImmutableObjects(objects)
      equal(
        writer.writeRunManifest(runPath, runManifest, runManifest.inputRunIds),
        WriteOutcome.Created,
        "S3 RunManifest"
      )
      equal(
        writer.writeRunManifest(runPath, runManifest, runManifest.inputRunIds),
        WriteOutcome.Unchanged,
        "S3 RunManifest replay"
      )
      manifests.filter(_.destination == "S3").zipWithIndex.foreach { (manifest, index) =>
        val path = runPath.copy(name = s"part-$index")
        val input =
          ObjectInput(Files.readAllBytes(local(manifest.artifactUri)), manifest.sourcePointers)
        equal(writer.write(path, input), WriteOutcome.Created, manifest.artifactUri)
        equal(writer.write(path, input), WriteOutcome.Unchanged, manifest.artifactUri)
        equal(
          objects.get(path.bucket, path.key).map(_.hash),
          Some(manifest.contentHash),
          manifest.artifactUri
        )
      }
      println(s"Verified ${manifests.size} load manifests for ${runManifest.runId}: $root")
      println(
        s"GraphBatch accepted ${nodes.size} nodes, ${edges.size} edges, ${coauthors.size} coauthor records and ${works.size} works"
      )
    }

    private def paths(destination: String): Set[Path] =
      manifests
        .filter(_.destination == destination)
        .map(manifest => local(manifest.artifactUri))
        .toSet

    private def verifyRuntimeMetrics(
        files: Vector[Path],
        nodes: Vector[GraphNode],
        authored: Set[(String, String)],
        teams: Map[String, Vector[String]]
    ): Unit = {
      val family = Family[ResearcherMetrics]("ResearcherMetrics")
      val metrics = files.flatMap(file => rows(file).map(_.read(family)))
      val ids = metrics.map(_.researcherId)
      val researchers = nodes.filter(_.nodeClass.wire == "Researcher").map(_.nodeId).toSet
      equal(ids.distinct.size, metrics.size, "unique runtime metrics")
      equal(ids.toSet, researchers, "runtime metric researcher coverage")
      equal(
        runManifest.parameters.get("researcherMetricsPolicy"),
        Some("researcher-graph-analytics-v1"),
        "runtime metric policy"
      )
      val parquetCount = manifests
        .filter(manifest =>
          manifest.destination == "S3" &&
            manifest.artifactUri.startsWith(base + "parquet/researcher-metrics/")
        )
        .map(_.recordCount)
        .sum
      equal(metrics.size.toLong, parquetCount, "runtime and Parquet metric row counts")
      val reportedCount = ujson.read(Files.readString(root.resolve("_counters.json"), UTF_8))
      equal(reportedCount("runtime-metrics"), ujson.Num(metrics.size), "runtime metric counter")

      val worksByResearcher = authored.toVector.groupMap(_._1)(_._2)
      metrics.foreach { metric =>
        provenance(metric.provenance, "researcherMetricsPolicy")
        window(metric.windowStartYear, metric.windowEndYear)
        val works = worksByResearcher.getOrElse(metric.researcherId, Vector.empty)
        val coauthorCounts = works.map(work => work -> (teams(work).size - 1))
        val max = coauthorCounts.map(_._2).maxOption.getOrElse(0)
        val coauthors = works.flatMap(teams).toSet - metric.researcherId
        equal(metric.publicationCount, works.size.toLong, s"works for ${metric.researcherId}")
        equal(
          metric.distinctCoauthorCount,
          coauthors.size.toLong,
          s"degree for ${metric.researcherId}"
        )
        equal(
          metric.maximumCoauthorsOnOnePaper,
          max.toLong,
          s"team size for ${metric.researcherId}"
        )
        equal(
          metric.maximumTeamWorkIds,
          coauthorCounts.collect { case (work, count) if count == max => work }.sorted,
          s"max-team work IDs for ${metric.researcherId}"
        )
      }
      println(s"Verified ${metrics.size} runtime metric records in ${files.size} shards")
    }

    private def verifyNeptune(expectedRows: Long): Unit = {
      val neptune = manifests.filter(_.destination == "NEPTUNE")
      equal(neptune.size, 1, "Neptune prefixes")
      val manifest = neptune.head
      equal(manifest.recordCount, expectedRows, "Neptune node and edge rows")
      val index = root.resolve("replay/neptune-files.ndjson")
      assert(manifest.sourcePointers.contains(base + "replay/neptune-files.ndjson"))
      equal(digest(Files.readAllBytes(index)), manifest.contentHash, "Neptune index byte hash")
      val entries = Files.readAllLines(index, UTF_8).asScala.map(line => ujson.read(line)).toVector
      val uris = entries.map(_("artifactUri").str)
      equal(uris, uris.distinct.sorted, "ordered and unique Neptune index")
      val csvFiles = Using.resource(Files.list(local(manifest.artifactUri))) { files =>
        files.iterator().asScala.filter(_.getFileName.toString.endsWith(".csv")).toSet
      }
      equal(uris.map(local).toSet, csvFiles, "Neptune CSV coverage")
      entries.foreach { entry =>
        val uri = entry("artifactUri").str
        equal(digest(Files.readAllBytes(local(uri))), entry("contentHash").str, uri)
      }
    }

    private def replayDynamo(
        nodes: Vector[GraphNode],
        coauthors: Vector[CoauthorEdge]
    ): (Set[String], Set[String]) = {
      val files = parts(root.resolve("replay/dynamodb"))
      equal(paths("DYNAMODB"), files.toSet, "DynamoDB shard coverage")
      val input = files.flatMap(rows)
      val membership = records(input, Family[CommunityMembership]("CommunityMembership"))
      val sizes = records(input, Family[CommunitySize]("CommunitySize"))
      val crossEdges = records(input, Family[CrossCommunityEdge]("CrossCommunityEdge"))
      val evidence = records(input, Family[PathEvidence]("PathEvidence"))
      equal(
        input.size,
        membership.size + sizes.size + crossEdges.size + evidence.size,
        "DynamoDB record labels"
      )
      val communities = membership.groupMap(_.communityId)(_.researcherId)
      val communityFor = membership.map(row => row.researcherId -> row.communityId).toMap
      val researchers = nodes.filter(_.nodeClass.wire == "Researcher").map(_.nodeId).toSet
      equal(communityFor.keySet, researchers, "community membership researcher coverage")
      equal(communityFor.size, membership.size, "unique memberships")
      equal(
        sizes.map(_.communityId).sorted,
        communities.keys.toVector.sorted,
        "community size coverage"
      )
      membership.foreach { row =>
        provenance(row.provenance, "communityPolicy")
        window(row.windowStartYear, row.windowEndYear)
      }
      sizes.foreach { row =>
        provenance(row.provenance, "communityPolicy")
        window(row.windowStartYear, row.windowEndYear)
        equal(communities(row.communityId).min, row.communityId, "community representative")
        equal(communities(row.communityId).size.toLong, row.memberCount, row.communityId)
      }
      val coauthorsById = coauthors.map(edge => edge.edgeId -> edge).toMap
      val crossExpected = coauthors
        .map(edge =>
          Vector(
            communityFor(edge.researcherA),
            communityFor(edge.researcherB)
          ).sorted -> edge.edgeId
        )
        .filter { (communities, _) => communities.distinct.size == 2 }
        .groupMap(_._1)(_._2)
        .view
        .mapValues(_.toSet)
        .toMap
      val crossActual = crossEdges
        .map(row => Vector(row.communityA, row.communityB) -> row.coauthorEdgeIds.toSet)
        .toMap
      equal(crossActual.size, crossEdges.size, "unique cross-community pairs")
      equal(crossActual, crossExpected, "cross-community coauthor support")
      crossEdges.foreach { row =>
        provenance(row.provenance, "communityPolicy")
        window(row.windowStartYear, row.windowEndYear)
      }
      evidence.foreach { row =>
        provenance(row.provenance, "pathPolicy")
        window(row.windowStartYear, row.windowEndYear)
        row.researcherIds.sliding(2).zip(row.coauthorEdgeIds).foreach { (hop, id) =>
          val support = coauthorsById(id)
          equal(hop.toSet, Set(support.researcherA, support.researcherB), row.evidenceId)
        }
        val source = rows(local(row.sourceUri)).map(_.read(Family[CoauthorEdge]("CoauthorEdge")))
        equal(source.map(_.edgeId), row.coauthorEdgeIds, s"path source ${row.sourceUri}")
        source.foreach(edge => equal(edge, coauthorsById(edge.edgeId), row.sourceUri))
      }
      val store = DynamoStore(dynamo)
      input.zipWithIndex.foreach { (row, index) =>
        val item = StoredItem(
          TableKey.runLedger(runManifest.runId, s"${row.label}-$index"),
          row.text,
          1,
          None
        )
        equal(store.create(item), WriteResult.Written, row.location)
        equal(store.create(item), WriteResult.Replayed, row.location)
        equal(dynamo.get(item.key), Some(item), row.location)
      }
      println(s"DynamoStore accepted and replayed ${input.size} rows in ${files.size} shards")
      communities.keySet -> evidence.map(_.evidenceId).toSet
    }

    private def replayVectors(
        nodes: Vector[GraphNode],
        works: Vector[WorkRecord],
        communities: Set[String],
        evidence: Set[String]
    ): Unit = {
      val files = parts(root.resolve("replay/vector-jobs"))
      equal(paths("S3_VECTORS"), files.toSet, "vector shard coverage")
      val nodeKinds = nodes.map(node => node.nodeId -> node.nodeClass.wire).toMap
      val workIds = works.map(_.workId).toSet
      val port = new MemoryVectors
      val calls = mutable.ArrayBuffer.empty[String]
      val embedder = new Embedder {
        val modelVersion = "spark-fixture@v1#2"
        def embed(normalizedText: String): Vector[Float] = {
          calls += normalizedText
          Vector(1.0f, 0.0f)
        }
      }
      val policy =
        VectorPolicy(16, 4096, 2, 1, 2, 65536, Set("embeddingModel", "vectorSchemaVersion"))
      val worker = EmbeddingBatch(
        objects,
        objects,
        DynamoStore(dynamo),
        VectorStore(port, "phase-six-replay-vectors", policy),
        embedder,
        Set(bucket),
        BatchLimits(vectorShardRows, 65536, 1)
      )
      val documents = manifests.filter(_.destination == "S3_VECTORS").flatMap { manifest =>
        val file = local(manifest.artifactUri)
        val exported = rows(file).map(_.read(Family[SemanticDocument]("SemanticDocument")))
        val texts = exported.map { document =>
          provenance(document.provenance, "semanticPolicy")
          window(document.windowStartYear, document.windowEndYear)
          equal(
            document.provenance.sourceRecordIds.toSet,
            document.sourcePointers.toSet,
            document.documentId
          )
          val entity = document.entityId
          val linked = document.documentType.wire match {
            case "RESEARCHER_PROFILE"        => nodeKinds.get(entity).contains("Researcher")
            case "COMMUNITY_SUMMARY"         => communities(entity)
            case "PAPER_ABSTRACT"            => workIds(entity)
            case "COLLABORATION_PATH"        => evidence(entity)
            case "TOPIC_INSTITUTION_SUMMARY" =>
              nodeKinds.get(entity).exists(Set("Topic", "Institution"))
            case other => throw new AssertionError(s"unexpected semantic document type $other")
          }
          assert(linked, s"missing semantic entity $entity for ${document.documentId}")
          val textFile = local(document.textS3Uri)
          val bytes = Files.readAllBytes(textFile)
          val value = Files.readString(textFile, UTF_8)
          assert(
            value.nonEmpty && Normalizer.isNormalized(value, Normalizer.Form.NFC),
            document.textS3Uri
          )
          equal(digest(bytes), document.textHash, document.textS3Uri)
          objects.seed(document.textS3Uri, bytes, document.sourcePointers)
          value
        }
        objects.seed(manifest.artifactUri, Files.readAllBytes(file), manifest.sourcePointers)
        val previousCalls = calls.size
        val published = worker.runLoadManifest(manifest, vectorShardBytes)
        val failures = published.filterNot(_.status == JobStatus.Published)
        assert(
          failures.isEmpty,
          s"${manifest.artifactUri}: ${failures.size} non-publications, first: ${failures.take(3)}"
        )
        equal(published.size, exported.size, "embedding publication count")
        equal(
          calls.drop(previousCalls).sorted.toVector,
          texts.sorted,
          "authoritative text supplied to embedder"
        )
        val submissions = port.submissions
        val replay = worker.runLoadManifest(manifest, vectorShardBytes)
        equal(
          replay.map(_.status),
          Vector.fill(exported.size)(JobStatus.Skipped),
          "idempotent vector replay"
        )
        equal(replay.map(_.key), published.map(_.key), "vector replay key identity")
        equal(port.submissions, submissions, "replay does not resubmit vectors")
        equal(calls.size, previousCalls + exported.size, "replay does not re-embed text")
        published.zip(exported).foreach { (result, document) =>
          val key = VectorKey.deriveForRun(
            document.documentId,
            document.textHash,
            embedder.modelVersion,
            document.textS3Uri,
            windowStart,
            windowEnd,
            document.provenance.runId
          )
          equal(result.key, Some(key), document.documentId)
          val (index, vector) = port.entries(key)
          val metadata = vector.metadata
          equal(index.documentType, document.documentType, "embedding index type")
          equal(metadata("runId").str, runManifest.runId, "vector run lineage")
          equal(metadata("textS3Uri").str, document.textS3Uri, "vector source text address")
          equal(
            metadata("sourcePointersHash").str,
            VectorProvenance.sourcePointersHash(document.sourcePointers),
            "vector source lineage"
          )
          equal(metadata("vectorSchemaVersion").str, "2", "vector metadata version")
        }
        exported
      }
      equal(documents.map(_.documentId).distinct.size, documents.size, "unique semantic documents")
      equal(port.entries.size, documents.size, "vector output count")
      println(
        s"EmbeddingBatch published and replay-skipped ${documents.size} documents in ${files.size} shards"
      )
    }
  }
}
