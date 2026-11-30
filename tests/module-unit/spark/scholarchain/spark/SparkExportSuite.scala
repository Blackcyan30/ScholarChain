package scholarchain.spark

import java.io.RandomAccessFile
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import java.util.zip.GZIPOutputStream
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*
import scala.util.Using

import munit.FunSuite
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{Path as HadoopPath}
import org.apache.hadoop.io.{NullWritable, Text}
import org.apache.parquet.hadoop.ParquetFileReader
import org.apache.parquet.hadoop.util.HadoopInputFile
import org.apache.parquet.schema.Type.Repetition.{OPTIONAL, REQUIRED}
import org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.{BINARY, INT32, INT64}
import org.apache.parquet.schema.GroupType
import org.apache.spark.{HashPartitioner, SparkException}
import org.apache.spark.sql.SparkSession

import scholarchain.core.ids.{IdHash, Normalization, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.Validator
import scholarchain.core.wire.{RecordCodec, Wire}

final class SparkExportSuite extends FunSuite:
  // The cold local Spark run checks rejection and a complete export in one case.
  override val munitTimeout: Duration = 90.seconds

  private var spark: SparkSession = scala.compiletime.uninitialized
  private var root: Path = scala.compiletime.uninitialized

  override def beforeAll(): Unit =
    root = Files.createTempDirectory("scholarchain-spark-test-")
    spark = SparkSession
      .builder()
      .master("local[2]")
      .appName("ScholarChain Spark export tests")
      .config("spark.ui.enabled", "false")
      .config("spark.driver.host", "127.0.0.1")
      .config("spark.sql.adaptive.enabled", "false")
      .getOrCreate()
    spark.sparkContext.setLogLevel("ERROR")

  override def afterAll(): Unit =
    try if spark != null then spark.stop()
    finally
      if root != null then
        val stream = Files.walk(root)
        try stream.iterator.asScala.toVector.reverse.foreach(Files.delete)
        finally stream.close()

  private val snapshot = "snapshot:dblp:spark-test"
  private val inputRun = "run:" + "a" * 32
  private val decisionRun = "run:" + "b" * 32
  private val source = SourceType.Dblp
  private val window = GraphWindow(2010, 2012)

  private def work(key: String, year: Int, names: String*): WorkRecord =
    val id = StableIds.workId(source, key).toOption.get
    val provenance = Provenance(source, Vector(key), Some(snapshot), inputRun, Some("test"), None)
    val authors = names.toVector.zipWithIndex.map { (name, index) =>
      AuthorMention(
        StableIds.mentionId(source, key, index),
        id,
        index,
        name,
        Normalization.name(name),
        None,
        None,
        None,
        Vector.empty,
        provenance
      )
    }
    WorkRecord(
      id,
      source,
      key,
      key,
      Normalization.title(key),
      Some(year),
      None,
      None,
      None,
      authors,
      None,
      provenance
    )

  private def researcher(mention: AuthorMention): String =
    StableIds.scholarChainResearcherId(mention.mentionId).toOption.get

  private def decision(sourceId: String, targetId: String, outcome: MatchOutcome): MatchDecision =
    MatchDecision(
      sourceId,
      targetId,
      Map.empty,
      Vector.empty,
      outcome,
      1.0,
      Vector("fixture"),
      None,
      Instant.EPOCH,
      Provenance(
        SourceType.ScholarChain,
        Vector(sourceId, targetId),
        None,
        decisionRun,
        Some("fixture-decisions-v1"),
        None
      )
    )

  private def write[T: RecordCodec](directory: Path, rows: Seq[T]): Unit =
    Files.createDirectories(directory)
    Files.writeString(
      directory.resolve("part-00000"),
      rows.map(Wire.write(_)).mkString("", "\n", "\n"),
      UTF_8
    )

  private def fixture(name: String, works: Vector[WorkRecord]): Path =
    val directory = Files.createDirectory(root.resolve(name))
    write(directory.resolve("works"), works)
    write(directory.resolve("mentions"), works.flatMap(_.authors))
    val snapshots = works.flatMap(_.provenance.snapshotId).distinct.sorted
    val inputRuns = works.map(_.provenance.runId).distinct.sorted
    val parameters = Map("policyVersion" -> "graph-export-v2")
    val digest = IdHash.textHash(name)
    val runId = StableIds.runId(
      "J09-graph-candidate-export",
      "test",
      1,
      digest,
      1,
      snapshots,
      inputRuns,
      parameters
    )
    val run = RunManifest(
      runId,
      "J09-graph-candidate-export",
      "test",
      1,
      digest,
      1,
      snapshots,
      inputRuns,
      parameters
    )
    Files.writeString(directory.resolve("_run-manifest.json"), Wire.write(run), UTF_8)
    Files.createFile(directory.resolve("_SUCCESS"))
    directory

  private def read[T: RecordCodec: Validator](line: String): T =
    Wire.readValidated[T](line).fold(error => fail(error.toString), identity)

  private def parts(directory: Path): Vector[Path] =
    val stream = Files.list(directory)
    try stream.iterator.asScala.filter(_.getFileName.toString.startsWith("part-")).toVector
    finally stream.close()

  private def sha(path: Path): String =
    "sha256:" + HexFormat
      .of()
      .formatHex(
        MessageDigest
          .getInstance("SHA-256")
          .digest(Files.readAllBytes(path))
      )

  private def decisions(file: Path, values: MatchDecision*): Path =
    Files.writeString(file, values.map(Wire.write(_)).mkString("", "\n", "\n"), UTF_8)

  private def cloudSpec(input: Path, selected: Vector[Path] = Vector.empty): SparkExportMain.Spec =
    def checksum(path: Path): String = sha(path).stripPrefix("sha256:")
    val inventory = root.resolve(s"${input.getFileName}-inventory.json")
    val rows = Using.resource(Files.walk(input)) { paths =>
      paths.iterator.asScala
        .filter(p => Files.isRegularFile(p))
        .map { file =>
          ujson.Obj("path" -> input.relativize(file).toString, "sha256" -> checksum(file))
        }
        .toVector
    }
    Files.writeString(
      inventory,
      ujson.write(
        ujson.Obj(
          "schemaVersion" -> 1,
          "j09" -> ujson.Arr.from(rows),
          "decisions" -> ujson.Arr.from(selected.map { file =>
            ujson.Obj("uri" -> file.toUri.toASCIIString, "sha256" -> checksum(file))
          })
        )
      ),
      UTF_8
    )
    SparkExportMain.Spec(
      input.toUri.toASCIIString,
      "hdfs:///cloud-staging",
      "fixture",
      window,
      2,
      "test",
      decisionPaths = selected.map(_.toUri.toASCIIString),
      publishRoot = Some("s3://fixture/pipeline-work/cloud-test/spark/"),
      j09ManifestSha256 = Some(checksum(input.resolve("_run-manifest.json"))),
      inputInventory = Some(inventory.toUri.toASCIIString),
      inputInventorySha256 = Some(checksum(inventory))
    )

  private def cloudRun(
      spec: SparkExportMain.Spec,
      staging: Path,
      published: Path
  ): SparkExportMain.Result = SparkExportMain.runCloud(
    spark,
    spec,
    new HadoopPath(staging.toUri),
    new HadoopPath(published.toUri)
  )

  private def runExport(
      directory: Path,
      output: Path,
      decisionFiles: Path*
  ): SparkExportMain.Result =
    SparkExportMain.run(
      spark,
      SparkExportMain.Spec(
        directory.toString,
        output.toString,
        "fixture",
        window,
        2,
        "test",
        decisionFiles.map(_.toString).toVector
      )
    )

  private def replay(result: SparkExportMain.Result, recordType: String): Vector[String] =
    val directory = Path.of(result.outputPath).resolve("replay/graph")
    parts(directory)
      .flatMap(p => Files.readAllLines(p, UTF_8).asScala)
      .filter(line => ujson.read(line)("recordType").str == recordType)

  test("accepted author components cannot merge a rejected pair through a shared ORCID") {
    val orcid = "0000-0002-1825-0097"
    val first = work("conf/test/AnchorA", 2010, "A")
    val middle = work("conf/test/AnchorB", 2010, "B")
    val third = work("conf/test/AnchorC", 2011, "C")
    val last = work("conf/test/AnchorD", 2011, "D")
    val a = first.authors.head.copy(orcid = Some(orcid))
    val b = middle.authors.head
    val c = third.authors.head.copy(orcid = Some(orcid))
    val d = last.authors.head
    val j09 = fixture(
      "rejected-shared-orcid",
      Vector(first.copy(authors = Vector(a)), middle, third.copy(authors = Vector(c)), last)
    )
    val selected = decisions(
      j09.resolve("selected.jsonl"),
      decision(a.mentionId, b.mentionId, MatchOutcome.Accepted),
      decision(c.mentionId, d.mentionId, MatchOutcome.Accepted),
      decision(b.mentionId, d.mentionId, MatchOutcome.Rejected)
    )
    val output = root.resolve("rejected-shared-orcid-output")
    val error = intercept[IllegalArgumentException](runExport(j09, output, selected))
    assert(error.getMessage.contains("conflicting or rejected pairs"))
    val files = Files.walk(output)
    try assert(!files.iterator.asScala.exists(_.getFileName.toString == "_SUCCESS"))
    finally files.close()

    val consistent = decisions(
      j09.resolve("consistent.jsonl"),
      decision(a.mentionId, b.mentionId, MatchOutcome.Accepted),
      decision(c.mentionId, d.mentionId, MatchOutcome.Accepted)
    )
    val result = runExport(j09, output, consistent)
    val authorship = replay(result, "GraphEdge")
      .map(read[GraphEdge])
      .filter(_.edgeType == EdgeClass.Authored)
    assertEquals(authorship.map(_.fromId).distinct, Vector(s"researcher:orcid:$orcid"))
    assertEquals(authorship.size, 4)
  }

  test("accepted researcher provenance binds each source mention and Phase 5 evidence") {
    val first = work("conf/test/ResearcherSourceA", 2010, "A")
    val last = work("conf/test/ResearcherSourceB", 2013, "A")
    val implied = work("conf/test/ResearcherImplied", 2013, "A")
    val a = first.authors.head.mentionId
    val b = last.authors.head.mentionId
    val c = implied.authors.head.mentionId
    val explicit = researcher(implied.authors.head)
    val candidate = "candidate:" + "c" * 32
    val otherRun = "run:" + "d" * 32
    val j09 = fixture("researcher-provenance", Vector(first, last, implied))
    val accepted = decision(a, b, MatchOutcome.Accepted)
    val other = decision(b, explicit, MatchOutcome.Accepted)
    val selected = decisions(
      j09.resolve("selected.jsonl"),
      accepted.copy(provenance =
        accepted.provenance.copy(sourceRecordIds = Vector(a, b, candidate))
      ),
      other.copy(provenance =
        other.provenance.copy(
          sourceType = SourceType.Dblp,
          sourceRecordIds = Vector(last.sourceRecordId, implied.sourceRecordId),
          snapshotId = Some(snapshot),
          runId = otherRun
        )
      )
    )
    val result = runExport(j09, root.resolve("researcher-provenance-output"), selected)
    val nodes = replay(result, "GraphNode").map(read[GraphNode])
    val researchers = nodes.filter(_.nodeClass == NodeClass.Researcher)
    assertEquals(researchers.size, 1)
    val node = researchers.head
    assertEquals(node.properties("identityStatus"), "ACCEPTED")
    assertEquals(node.provenance.runId, result.runManifest.runId)
    assertEquals(
      node.provenance.sourceRecordIds,
      Vector(a, b, c, explicit, candidate, decisionRun, otherRun).sorted
    )
    assert(!nodes.exists(_.nodeId == b))
    val inventory = ujson.read(result.runManifest.parameters("decisionArtifacts")).arr
    assertEquals(inventory.size, 1)
    assertEquals(inventory.head("sha256").str, sha(selected))
    val storedDecision = read[MatchDecision](Files.readAllLines(selected, UTF_8).asScala.last)
    assertEquals(
      storedDecision.provenance.sourceRecordIds,
      Vector(last.sourceRecordId, implied.sourceRecordId)
    )
  }

  test("Phase 5 mention pair decisions connect authors across publications") {
    val first = work("conf/test/AuthorFirst", 2010, "A", "B")
    val last = work("conf/test/AuthorLast", 2012, "A", "C")
    val unrelated = work("conf/test/Unrelated", 2012, "A")
    val j09 = fixture("phase5-mentions", Vector(first, last, unrelated))
    val accepted = decisions(
      j09.resolve("accepted.jsonl"),
      decision(first.authors.head.mentionId, last.authors.head.mentionId, MatchOutcome.Accepted)
    )
    val result = runExport(j09, root.resolve("phase5-mentions-output"), accepted)
    val ids = replay(result, "GraphEdge")
      .map(read[GraphEdge])
      .filter(e =>
        e.edgeType == EdgeClass.Authored &&
          e.properties
            .get("mentionId")
            .exists(id => Vector(first, last, unrelated).exists(_.authors.head.mentionId == id))
      )
      .map(edge => edge.toId -> edge.fromId)
      .toMap
    val representative = StableIds
      .scholarChainResearcherId(
        Vector(first.authors.head.mentionId, last.authors.head.mentionId).min
      )
      .toOption
      .get
    assertEquals(ids(first.workId), representative)
    assertEquals(ids(last.workId), representative)
    assertEquals(ids(unrelated.workId), researcher(unrelated.authors.head))
    assertNotEquals(ids(unrelated.workId), representative)
  }

  test("Phase 5 work decisions form one canonical component under either orientation") {
    val first = work("conf/test/WorkA", 2010, "A").copy(doi = Some("10.1145/fixture"))
    val second = work("conf/test/WorkB", 2010, "B").copy(doi = first.doi)
    val third = work("conf/test/WorkC", 2010, "C").copy(doi = first.doi)
    val j09 = fixture("phase5-works", Vector(first, second, third))
    val accepted = decisions(
      j09.resolve("accepted.jsonl"),
      decision(first.workId, second.workId, MatchOutcome.Accepted),
      decision(first.workId, third.workId, MatchOutcome.Accepted),
      decision(third.workId, second.workId, MatchOutcome.Accepted)
    )
    val result = runExport(j09, root.resolve("phase5-works-output"), accepted)
    assertEquals(
      replay(result, "WorkRecord").map(read[WorkRecord]).map(_.workId),
      Vector(first.workId)
    )
    val authors = replay(result, "GraphEdge")
      .map(read[GraphEdge])
      .filter(_.edgeType == EdgeClass.Authored)
    assertEquals(authors.map(_.toId).distinct, Vector(first.workId))
    assertEquals(
      authors.flatMap(_.provenance.sourceRecordIds).filter(StableIds.isWorkId).toSet,
      Set(first.workId, second.workId, third.workId)
    )
    val canonical = replay(result, "GraphNode")
      .map(read[GraphNode])
      .find(_.nodeId == first.workId)
      .get
    assertEquals(
      canonical.provenance.sourceRecordIds.toSet,
      Set(first.workId, second.workId, third.workId, decisionRun)
    )
  }

  test("same decision producer run publishes a new Spark run when its selection changes") {
    val first = work("conf/test/SelectionA", 2010, "A")
    val second = work("conf/test/SelectionB", 2012, "A")
    val unrelated = work("conf/test/SelectionC", 2012, "A")
    val j09 = fixture("phase5-decision-selection", Vector(first, second, unrelated))
    val selection = Files.createDirectory(j09.resolve("external"))
    val rejected = decisions(
      selection.resolve("rejected.jsonl"),
      decision(
        second.authors.head.mentionId,
        unrelated.authors.head.mentionId,
        MatchOutcome.Rejected
      )
    )
    val accepted = decisions(
      selection.resolve("accepted with spaces.jsonl"),
      decision(first.authors.head.mentionId, second.authors.head.mentionId, MatchOutcome.Accepted)
    )
    val output = root.resolve("phase5-decision-selection-output")
    val before = runExport(j09, output, rejected)
    val after = runExport(j09, output, selection)
    assertNotEquals(before.runManifest.runId, after.runManifest.runId)
    assertEquals(before.counters("collaboration-metrics"), 3L)
    assertEquals(after.counters("collaboration-metrics"), 2L)
    assertEquals(runExport(j09, output, accepted, rejected), after)
    val manifest = read[RunManifest](
      Files.readString(Path.of(after.outputPath).resolve("_run-manifest.json"), UTF_8)
    )
    val inventoryJson =
      manifest.parameters.getOrElse("decisionArtifacts", fail("no decision inventory"))
    val inventory = ujson.read(inventoryJson).arr.toVector
    val artifacts = inventory.map(value => Path.of(java.net.URI.create(value("uri").str)))
    assertEquals(artifacts, Vector(accepted, rejected))
    assertEquals(inventory.map(_("sha256").str), Vector(sha(accepted), sha(rejected)))
    assertEquals(manifest.parameters("decisionSelectionHash"), IdHash.textHash(inventoryJson))
    assertEquals(runExport(j09, output, artifacts*), after)
  }

  test("accepted work chains fail closed on contradictory authoritative DOI evidence") {
    val first = work("conf/test/ConflictingA", 2010, "A").copy(doi = Some("10.1145/fixture-a"))
    val middle = work("conf/test/ConflictingB", 2010, "B")
    val last = work("conf/test/ConflictingC", 2010, "C").copy(doi = Some("10.1145/fixture-c"))
    val j09 = fixture("phase5-contradictory-works", Vector(first, middle, last))
    val accepted = decisions(
      j09.resolve("accepted.jsonl"),
      decision(first.workId, middle.workId, MatchOutcome.Accepted),
      decision(middle.workId, last.workId, MatchOutcome.Accepted)
    )
    val output = root.resolve("phase5-conflict-output")
    val error = intercept[org.apache.spark.SparkException](runExport(j09, output, accepted))
    assert(error.getMessage.contains("contradictory authoritative identifiers"))
    val files = Files.walk(output)
    try assert(!files.iterator.asScala.exists(_.getFileName.toString == "_SUCCESS"))
    finally files.close()
  }

  test("accepted decisions collapse aliases and leave rejected mentions distinct") {
    val first = work("conf/test/A-Canonical", 2010, "A", "B", "A")
    val other = work("conf/test/Z-Alias", 2010, "A", "B", "C")
    val directory = fixture("alias-input", Vector(first, other))
    val decisionDir = root.resolve("decisions")
    val idA = researcher(first.authors(0))
    val idB = researcher(first.authors(1))
    write(
      decisionDir,
      Vector(
        decision(other.workId, first.workId, MatchOutcome.Accepted),
        decision(first.authors(2).mentionId, idA, MatchOutcome.Accepted),
        decision(other.authors(0).mentionId, idA, MatchOutcome.Accepted),
        decision(other.authors(1).mentionId, idB, MatchOutcome.Accepted),
        decision(other.authors(2).mentionId, idA, MatchOutcome.Rejected)
      )
    )
    val inputs =
      SparkInputs.read(spark.sparkContext, directory.toString, Vector(decisionDir.toString), 2)
    val graph = CanonicalGraph.build(inputs, window, inputRun, 2)
    assertEquals(graph.works.keys.collect().toSet, Set(first.workId))
    val authors = graph.authorship.values.collect().toVector
    assertEquals(authors.size, 3)
    assertEquals(authors.map(_.researcherId).toSet, Set(idA, idB, researcher(other.authors(2))))
    assert(authors.forall(_.workId == first.workId))
    assertEquals(authors.find(_.researcherId == idA).get.mentionId, first.authors(0).mentionId)
  }

  test("inclusive windows preserve distinct works, fractional pairs and solo publications") {
    val first = work("conf/test/First", 2010, "A", "B")
    val last = work("conf/test/Last", 2012, "A", "B", "C")
    val solo = work("conf/test/Solo", 2011, "A")
    val excluded = work("conf/test/After", 2013, "A", "B")
    val directory = fixture("weights-input", Vector(first, last, solo, excluded, last))
    val decisionDir = root.resolve("weight-decisions")
    val idA = researcher(first.authors(0))
    val idB = researcher(first.authors(1))
    val idC = researcher(last.authors(2))
    write(
      decisionDir,
      Vector(last, solo, excluded)
        .flatMap(_.authors)
        .filter(a => a.rawName == "A" || a.rawName == "B")
        .map(a =>
          decision(a.mentionId, if a.rawName == "A" then idA else idB, MatchOutcome.Accepted)
        )
    )
    val inputs =
      SparkInputs.read(spark.sparkContext, directory.toString, Vector(decisionDir.toString), 2)
    val graph = CanonicalGraph.build(inputs, window, inputRun, 2)
    val result = TemporalGraph.compute(graph, window, inputRun, 2)
    val (a, b) = StableIds.canonicalPair(idA, idB)
    val pair = result.pairs.lookup((a, b)).head
    assertEquals(pair.edge.jointPublicationCount, 2L)
    assertEquals(pair.edge.representativeWorkIds.toSet, Set(first.workId, last.workId))
    assertEquals(pair.edge.firstCollaborationYear -> pair.edge.lastCollaborationYear, 2010 -> 2012)
    assertEquals(pair.influenceWeight, BigDecimal("1.5"))
    assertEquals(result.pairs.count(), 3L)
    val metrics = result.metrics.lookup(idA).head
    assertEquals(metrics.publicationCount, 3L)
    assertEquals(metrics.distinctCoauthorCount, 2L)
    assertEquals(metrics.totalCoauthorOccurrences, 3L)
    assertEquals(metrics.averageCoauthorsPerPaper, 1.0)
    assertEquals(metrics.maximumCoauthorsOnOnePaper, 2L)
    assertEquals(metrics.maximumTeamWorkIds, Vector(last.workId))
    assertEquals(metrics.weightedDegree, 3L)
    val hash = new HashPartitioner(2)
    val evidence = CommunityAnalysis.compute(result, window, inputRun, hash)
    try
      assertEquals(evidence.memberships.keys.collect().toSet, Set(idA, idB, idC))
      assertEquals(
        evidence.sizes.values.collect().map(_.memberCount).sorted.toVector,
        Vector(1L, 2L)
      )
      assertEquals(
        evidence
          .crossEdges(hash, window, inputRun)
          .values
          .collect()
          .map(_.coauthorEdgeIds.size)
          .toVector,
        Vector(2)
      )
    finally
      evidence.unpersist()
      result.unpersist()
      graph.unpersist()
  }

  test("export publishes load manifests, immutable text and physical v1 Parquet") {
    val w = work("conf/test/Pair", 2011, "A", "B")
    val input = fixture("export-input", Vector(w))
    val result = SparkExportMain.run(
      spark,
      SparkExportMain.Spec(
        input.toString,
        root.resolve("output").toString,
        "fixture",
        window,
        2,
        "test"
      )
    )
    val output = Path.of(result.outputPath)
    assert(Files.exists(output.resolve("_SUCCESS")))
    assertEquals(
      result.manifests.map(_.destination).toSet,
      Set("S3", "NEPTUNE", "DYNAMODB", "S3_VECTORS")
    )
    result.manifests.filter(_.destination != "NEPTUNE").foreach { manifest =>
      val artifact = output.resolve(manifest.artifactUri.stripPrefix(result.baseUri + "/"))
      assertEquals(sha(artifact), manifest.contentHash)
      assertEquals(manifest.runId, manifest.provenance.runId)
    }
    val documents = result.manifests.filter(_.destination == "S3_VECTORS").flatMap { manifest =>
      val artifact = output.resolve(manifest.artifactUri.stripPrefix(result.baseUri + "/"))
      val docs = Files.readAllLines(artifact, UTF_8).asScala.toVector.map(read[SemanticDocument])
      assertEquals(docs.size.toLong, manifest.recordCount)
      docs
    }
    assertEquals(
      documents.map(_.documentType).toSet,
      Set(
        DocumentType.ResearcherProfile,
        DocumentType.CommunitySummary,
        DocumentType.CollaborationPath
      )
    )
    documents.foreach { doc =>
      val path = output.resolve(doc.textS3Uri.stripPrefix(result.baseUri + "/"))
      assertEquals(sha(path), doc.textHash)
      assert(doc.sourcePointers.nonEmpty)
      assertEquals(doc.windowStartYear -> doc.windowEndYear, 2010 -> 2012)
    }
    def schema(table: String): GroupType =
      val path = new HadoopPath(parts(output.resolve("parquet").resolve(table)).head.toUri)
      val reader = ParquetFileReader.open(HadoopInputFile.fromPath(path, new Configuration()))
      try reader.getFooter.getFileMetaData.getSchema
      finally reader.close()
    val paths = schema("path-evidence")
    assertEquals(paths.getType("recordType").getRepetition, REQUIRED)
    assertEquals(paths.getType("recordType").asPrimitiveType().getPrimitiveTypeName, BINARY)
    assertEquals(paths.getType("schemaVersion").asPrimitiveType().getPrimitiveTypeName, INT32)
    assertEquals(paths.getType("researcherIds").getRepetition, REQUIRED)
    assertEquals(
      paths
        .getType("researcherIds")
        .asGroupType()
        .getType("list")
        .asGroupType()
        .getType("element")
        .getRepetition,
      REQUIRED
    )
    val sizes = schema("community-sizes")
    assertEquals(sizes.getType("memberCount").asPrimitiveType().getPrimitiveTypeName, INT64)
    val semantic = schema("semantic-documents")
    assertEquals(semantic.getType("ordinal").getRepetition, OPTIONAL)
    val provenance = semantic.getType("provenance").asGroupType()
    assertEquals(provenance.getRepetition, REQUIRED)
    assertEquals(provenance.getType("sourceRecordIds").getRepetition, REQUIRED)
    assertEquals(provenance.getType("snapshotId").getRepetition, OPTIONAL)
  }

  test("exported vertices carry graph membership without reusing the legacy export") {
    val upstreamRun = "run:" + "e" * 32
    val upstream = Provenance(
      SourceType.OpenAlex,
      Vector("W1000000001"),
      Some("snapshot:openalex:spark-test"),
      upstreamRun,
      Some("openalex-parse-v1"),
      None
    )
    val sourceId = upstream.sourceRecordIds.head
    val topicId = "topic:openalex:T10001"
    val institutionId = "institution:openalex:I1000000001"
    val workId = StableIds.workId(SourceType.OpenAlex, sourceId).toOption.get
    val base = work("conf/test/Enriched", 2011, "A")
    val mention = base.authors.head.copy(
      mentionId = StableIds.mentionId(SourceType.OpenAlex, sourceId, 0),
      workId = workId,
      institutionIds = Vector(institutionId),
      provenance = upstream
    )
    val enriched = base.copy(
      workId = workId,
      source = SourceType.OpenAlex,
      sourceRecordId = sourceId,
      venueId = Some("venue:openalex:S1000000001"),
      authors = Vector(mention),
      provenance = upstream
    )
    val topicLabel = "Storage, \"Distributed\""
    val topicSource = upstream.copy(sourceRecordIds = Vector("T10001"))
    val institutionSource = upstream.copy(sourceRecordIds = Vector("I1000000001"))
    val input = fixture("graph-membership", Vector(enriched))
    write(
      input.resolve("topics"),
      Vector(Topic(topicId, topicLabel, Normalization.label(topicLabel), None, topicSource))
    )
    write(
      input.resolve("institutions"),
      Vector(Institution(institutionId, "Example University", None, Some("US"), institutionSource))
    )
    write(
      input.resolve("metadata"),
      Vector(
        SourceWorkMetadata(
          workId,
          SourceType.OpenAlex,
          sourceId,
          Vector.empty,
          Vector(topicId),
          None,
          upstream
        )
      )
    )

    val outputRoot = root.resolve("graph-membership-output")
    val spec = SparkExportMain.Spec(
      input.toString,
      outputRoot.toString,
      "fixture",
      window,
      2,
      "p06-analytics-v1"
    )
    // Freeze the pre-membership manifest for this exact J09 input and resolved configuration.
    val legacyManifest = Using.resource(
      getClass.getResourceAsStream("/pre-graph-membership-run-manifest.json")
    )(file => read[RunManifest](String(file.readAllBytes(), UTF_8)))
    val inputManifest = read[RunManifest](Files.readString(input.resolve("_run-manifest.json")))
    assertEquals(legacyManifest.inputRunIds, Vector(inputManifest.runId))
    def earlierManifest(version: String): RunManifest =
      val parameters = legacyManifest.parameters.updated("exportFormatVersion", version)
      val digest = IdHash.textHash(
        ujson.write(ujson.Obj.from(parameters.toVector.sorted.map((k, v) => k -> ujson.Str(v))))
      )
      val runId = StableIds.runId(
        legacyManifest.jobName,
        legacyManifest.codeVersion,
        legacyManifest.configVersion,
        digest,
        legacyManifest.attempt,
        legacyManifest.inputSnapshotIds,
        legacyManifest.inputRunIds,
        parameters
      )
      legacyManifest.copy(runId = runId, configDigest = digest, parameters = parameters)
    val earlier = Vector("2", "3").map(earlierManifest)
    val legacyNodes = Vector(
      GraphNode(topicId, NodeClass.Topic, topicLabel, Map.empty, topicSource),
      GraphNode(
        institutionId,
        NodeClass.Institution,
        "Example University",
        Map.empty,
        institutionSource
      )
    )
    def seedEarlierExport(run: RunManifest, nodes: Vector[GraphNode]): Vector[Path] =
      val suffix = s"run_id=${run.runId.stripPrefix("run:")}/window=2010-2012"
      val base = s"s3://fixture/spark/$suffix"
      val output = outputRoot.resolve(suffix)
      val graph = output.resolve("replay/graph")
      write(graph, nodes)
      val graphPart = graph.resolve("part-00000")
      val load = LoadManifest(
        run.runId,
        "S3",
        s"$base/replay/graph/part-00000",
        sha(graphPart),
        2L,
        Vector(inputManifest.runId),
        SparkRecords.provenance(run.runId, inputManifest.runId)
      )
      Vector(
        graphPart,
        Files.writeString(output.resolve("_run-manifest.json"), Wire.write(run) + "\n"),
        Files.writeString(output.resolve("_load-manifests.ndjson"), Wire.write(load) + "\n"),
        Files.writeString(output.resolve("_counters.json"), "{\"nodes\":6}\n"),
        Files.createFile(output.resolve("_SUCCESS"))
      )
    val legacyFiles = seedEarlierExport(legacyManifest, legacyNodes) ++
      earlier.flatMap { manifest =>
        val nodes = legacyNodes.map(n => n.copy(properties = Map("graphRunId" -> manifest.runId)))
        seedEarlierExport(manifest, nodes)
      }
    val legacyHashes = legacyFiles.map(sha)

    val result = SparkExportMain.run(spark, spec)
    val exportRun = result.runManifest.runId
    assertNotEquals(exportRun, legacyManifest.runId)
    assert(earlier.forall(_.runId != exportRun))
    assertNotEquals(result.runManifest.configDigest, legacyManifest.configDigest)
    assertEquals(result.runManifest.parameters.get("exportFormatVersion"), Some("4"))
    assertEquals(result.runManifest.inputRunIds, legacyManifest.inputRunIds)
    assertEquals(result.runManifest.codeVersion, legacyManifest.codeVersion)
    assertNotEquals(exportRun, upstreamRun)
    val nodes = replay(result, "GraphNode").map(read[GraphNode]).map(n => n.nodeId -> n).toMap
    assertEquals(nodes.size, 6)
    assertEquals(nodes(topicId).provenance, topicSource)
    assertEquals(nodes(institutionId).provenance, institutionSource)
    assertEquals(nodes(workId).provenance.runId, exportRun)
    assertEquals(nodes(workId).properties.get("year"), Some("2011"))

    val output = Path.of(result.outputPath)
    val vertexFiles = Using.resource(Files.list(output.resolve("replay/neptune"))) { files =>
      files.iterator.asScala.filter(_.getFileName.toString.startsWith("vertices-")).toVector
    }
    val csv = spark.read
      .option("header", "true")
      .option("escape", "\"")
      .option("mode", "FAILFAST")
      .csv(vertexFiles.map(_.toString)*)
    val rows = csv.take(7).map(row => csv.columns.zip(row.toSeq).toMap).toVector
    assertEquals(rows.size, 6)
    assertEquals(rows.map(_("~id").toString).toSet, nodes.keySet)
    val membership = rows.map { row =>
      val node = nodes(row("~id").toString)
      assertEquals(row("displayName:String(single)"), node.label)
      assertEquals(row("runId:String(single)"), node.provenance.runId)
      assertEquals(
        ujson.read(row("sourceRecordIds:String(single)").toString).arr.toVector,
        node.provenance.sourceRecordIds.map(ujson.Str(_))
      )
      node.properties.get("graphRunId") -> row.get("graphRunId:String(single)").map(_.toString)
    }
    assertEquals(membership.distinct, Vector(Some(exportRun) -> Some(exportRun)))
    val vertexHashes = vertexFiles.map(sha)
    assertEquals(SparkExportMain.run(spark, spec), result)
    assertEquals(vertexFiles.map(sha), vertexHashes)
    assertEquals(legacyFiles.map(sha), legacyHashes)
  }

  test("cloud publication exposes verified files under the workflow prefix") {
    val w = work("conf/test/PublishedPair", 2011, "A", "B")
    val input = fixture("cloud-input", Vector(w))
    val workPart = input.resolve("works/part-00000")
    Using.resource(
      new GZIPOutputStream(Files.newOutputStream(workPart.resolveSibling("part-00000.gz")))
    ) { out =>
      Files.copy(workPart, out)
    }
    Files.delete(workPart)
    val link = decision(w.authors.head.mentionId, researcher(w.authors.head), MatchOutcome.Accepted)
    val accepted = decisions(root.resolve("cloud-accepted.jsonl"), link)
    val staging = root.resolve("cloud-staging")
    val published = root.resolve("cloud-published")
    val prefix = "s3://fixture/pipeline-work/cloud-test/spark"
    val spec = cloudSpec(input, Vector(accepted))
    def runExport() = cloudRun(spec, staging, published)
    val result = runExport()
    val runPart = s"run_id=${result.runManifest.runId.stripPrefix("run:")}"
    val output = published.resolve(runPart).resolve("window=2010-2012")
    assertEquals(result.baseUri, s"$prefix/$runPart/window=2010-2012")
    assertEquals(result.runManifest.parameters.get("exportFormatVersion"), Some("4"))
    assert(Files.isRegularFile(output.resolve("_SUCCESS")))
    val publicationIndex = output.resolve("_publication-index.ndjson")
    val publicationHash = sha(publicationIndex)
    val metricsPrefix = s"${result.baseUri}/replay/runtime-metrics/part-"
    val metricShards = result.manifests.filter(_.artifactUri.startsWith(metricsPrefix))
    assert(metricShards.nonEmpty, "missing runtime metric shards")
    assertEquals(
      Files.readString(output.resolve("_SUCCESS"), UTF_8),
      s"$publicationHash\n"
    )
    val index = Files
      .readAllLines(publicationIndex, UTF_8)
      .asScala
      .map(ujson.read(_))
      .map { row =>
        row("path").str -> s"sha256:${row("sha256").str}"
      }
      .toMap
    val manifestsPath = output.resolve("_load-manifests.ndjson")
    assertEquals(index("_load-manifests.ndjson"), sha(manifestsPath))
    val publishedManifests = Files
      .readAllLines(manifestsPath, UTF_8)
      .asScala
      .map(read[LoadManifest])
      .toVector
    assertEquals(publishedManifests.filter(_.artifactUri.startsWith(metricsPrefix)), metricShards)
    val metrics = metricShards.flatMap { manifest =>
      val path = manifest.artifactUri.stripPrefix(result.baseUri + "/")
      val shard = output.resolve(path)
      assertEquals(manifest.destination, "S3")
      assertEquals(manifest.runId, result.runManifest.runId)
      assertEquals(manifest.contentHash, sha(shard))
      assertEquals(index(path), manifest.contentHash)
      val rows = Files.readAllLines(shard, UTF_8).asScala.map(read[ResearcherMetrics]).toVector
      assertEquals(rows.size.toLong, manifest.recordCount)
      rows
    }
    assertEquals(metrics.map(_.researcherId).sorted, w.authors.map(researcher).sorted)
    assertEquals(result.counters("runtime-metrics"), metrics.size.toLong)
    assertEquals(result.counters("runtime-metrics"), result.counters("researcher-metrics"))
    metrics.foreach { row =>
      assertEquals(row.publicationCount, 1L)
      assertEquals(row.distinctCoauthorCount, 1L)
      assertEquals(row.maximumTeamWorkIds, Vector(w.workId))
      assertEquals((row.windowStartYear, row.windowEndYear), (2010, 2012))
      assertEquals(row.provenance.runId, result.runManifest.runId)
      assertEquals(row.provenance.policyVersion, Some("researcher-graph-analytics-v1"))
    }
    val selected = ujson.read(result.runManifest.parameters("decisionArtifacts")).arr.head
    assertEquals(selected("uri").str, accepted.toUri.toASCIIString)
    assertEquals(selected("sha256").str, sha(accepted))
    assert(result.runManifest.inputRunIds.contains(decisionRun))
    assertEquals(result.runManifest.parameters("sparkVersion"), spark.version)
    Vector("scalaVersion", "javaVersion", "hadoopVersion").foreach { name =>
      assert(result.runManifest.parameters(name).nonEmpty)
    }
    result.manifests.filter(_.destination != "NEPTUNE").foreach { manifest =>
      assert(manifest.artifactUri.startsWith(result.baseUri + "/"))
      val artifact = output.resolve(manifest.artifactUri.stripPrefix(result.baseUri + "/"))
      assertEquals(sha(artifact), manifest.contentHash)
    }
    assertEquals(runExport(), result)
    assertEquals(sha(publicationIndex), publicationHash)
    Files.delete(output.resolve(metricShards.head.artifactUri.stripPrefix(result.baseUri + "/")))
    intercept[IllegalArgumentException](runExport())
    Files.delete(output.resolve("_SUCCESS"))
    val error = intercept[IllegalArgumentException](runExport())
    assert(error.getMessage.contains("incomplete cloud export"))
    assert(!Files.exists(output.resolve("_SUCCESS")))
  }

  test("native publication preserves every maximum-team work in a real researcher profile") {
    val orcids = Vector("0000-0002-1825-0097", "0000-0002-1694-233X")
    val works = Vector.tabulate(36) { i =>
      val row = work(f"conf/sigmod/Researcher65$i%02d", 2011, "A", "B")
      row.copy(authors = row.authors.zip(orcids).map((a, id) => a.copy(orcid = Some(id))))
    }
    val input = fixture("cloud-profile-input", works)
    val links = works.tail.flatMap(_.authors.zip(works.head.authors)).map { (mention, anchor) =>
      decision(mention.mentionId, anchor.mentionId, MatchOutcome.Accepted)
    }
    val selected = decisions(root.resolve("cloud-profile-links.ndjson"), links*)
    val result = runExport(input, root.resolve("cloud-profile-stage"), selected)
    val stage = Path.of(result.outputPath)
    val profiles = parts(stage.resolve("replay/vector-jobs"))
      .flatMap(file => Files.readAllLines(file, UTF_8).asScala.map(read[SemanticDocument]))
      .filter(_.documentType == DocumentType.ResearcherProfile)
    assertEquals(profiles.size, 2)
    val published = root.resolve("cloud-profile-published")
    val metadata = Set("_run-manifest.json", "_load-manifests.ndjson", "_counters.json")
    Using.resource(new CloudExportPublicationSuite.MetadataFileSystem) { local =>
      local.initialize(URI.create("file:///"), new Configuration())
      val target = new HadoopPath(published.toUri)
      CloudExportPublication.publish(
        local,
        new HadoopPath(stage.toUri),
        local,
        target,
        metadata,
        result.baseUri
      )
      profiles.foreach { profile =>
        val name = profile.textS3Uri.stripPrefix(result.baseUri + "/")
        val expectedWorks = works.map(_.workId).toSet
        assertEquals(profile.sourcePointers.filter(_.startsWith("work:")).toSet, expectedWorks)
        val companion = published.resolve(s"$name.sources.json")
        val json = ujson.read(Files.readString(companion, UTF_8))
        assertEquals(json.arr.map(_.str).toVector, profile.sourcePointers)
        assertEquals(
          local.attributes(new HadoopPath(target, name)),
          Map("sha256" -> profile.textHash, "sources-sha256" -> sha(companion))
        )
      }
      CloudExportPublication.verify(local, target, metadata, result.baseUri)
    }
  }

  test("one Spark partition exports more than 1024 embedding jobs as bounded shards") {
    val input = fixture(
      "vector-shard-limit",
      Vector.tabulate(513)(i => work(s"conf/test/Vector$i", 2011, s"Vector researcher $i"))
    )
    val published = root.resolve("vector-shard-published")
    val result = cloudRun(
      cloudSpec(input).copy(partitions = 1),
      root.resolve("vector-shard-stage"),
      published
    )
    val output = published
      .resolve(s"run_id=${result.runManifest.runId.stripPrefix("run:")}")
      .resolve("window=2010-2012")
    val index = Files
      .readAllLines(output.resolve("_publication-index.ndjson"), UTF_8)
      .asScala
      .map(ujson.read(_))
      .map(row => row("path").str -> s"sha256:${row("sha256").str}")
      .toMap
    val vectorShards = result.manifests.filter(_.destination == "S3_VECTORS")
    assert(
      vectorShards.forall(_.recordCount <= 1024),
      clues(vectorShards.map(_.recordCount))
    )
    assertEquals(vectorShards.map(_.recordCount).sorted, Vector(2L, 1024L))
    val documents = vectorShards.flatMap { manifest =>
      val path = manifest.artifactUri.stripPrefix(result.baseUri + "/")
      val file = output.resolve(path)
      assert(Files.size(file) <= 8L * 1024 * 1024)
      assertEquals(sha(file), manifest.contentHash)
      assertEquals(index(path), manifest.contentHash)
      val rows = Files.readAllLines(file, UTF_8).asScala.map(read[SemanticDocument]).toVector
      assertEquals(rows.size.toLong, manifest.recordCount)
      rows.map(_.documentId)
    }
    assertEquals(documents.size, 1026)
    assertEquals(documents.distinct.sorted, documents)
  }

  private def writeVectorRows(output: Path, lineBytes: Vector[Int]): Unit =
    spark.sparkContext
      .parallelize(lineBytes, 1)
      .map { size =>
        val start = "{\"payload\":\""
        val end = "\"}"
        val payloadBytes = size - start.length - end.length - 1
        val value = start + ("界" * (payloadBytes / 3)) + (" " * (payloadBytes % 3)) + end
        NullWritable.get() -> new Text(value)
      }
      .saveAsNewAPIHadoopFile(
        output.toString,
        classOf[NullWritable],
        classOf[Text],
        classOf[BoundedVectorShardOutputFormat]
      )

  test("vector shards count UTF-8 bytes and allow the exact inclusive limit") {
    val output = root.resolve("vector-shard-byte-limit")
    val half = 4 * 1024 * 1024
    writeVectorRows(output, Vector(half, half, half))
    assertEquals(parts(output).map(Files.size).sorted, Vector(half.toLong, 2L * half))
  }

  test("a single oversized UTF-8 vector row fails before publication") {
    val output = root.resolve("vector-shard-oversized-row")
    val error = intercept[SparkException] {
      writeVectorRows(output, Vector(8 * 1024 * 1024 + 1))
    }
    val causes = Iterator.iterate[Throwable](error)(_.getCause).takeWhile(_ != null)
    assert(causes.exists { cause =>
      Option(cause.getMessage).exists(_.contains("single vector job exceeds 8388608 UTF-8 bytes"))
    })
    assert(!Files.exists(output.resolve("_SUCCESS")))
  }

  test("cloud publication rejects a mismatched J09 manifest before writing output") {
    val input = fixture("cloud-pinned-input", Vector(work("conf/test/Pinned", 2011, "A")))
    val staging = root.resolve("cloud-pinned-staging")
    val published = root.resolve("cloud-pinned-output")
    val spec = cloudSpec(input).copy(j09ManifestSha256 = Some("0" * 64))
    val error = intercept[IllegalArgumentException] {
      cloudRun(spec, staging, published)
    }
    assert(error.getMessage.contains("J09 manifest SHA-256 mismatch"))
    assert(!Files.exists(published))
  }

  test("cloud publication rejects a changed J09 part under the same manifest") {
    val w = work("conf/test/ReplacedJ09", 2011, "A")
    val input = fixture("cloud-replaced-j09", Vector(w))
    val spec = cloudSpec(input)
    write(input.resolve("works"), Vector(w.copy(year = Some(2012))))
    val published = root.resolve("cloud-replaced-j09-output")
    val error = intercept[IllegalArgumentException] {
      cloudRun(spec, root.resolve("cloud-replaced-j09-stage"), published)
    }
    assert(error.getMessage.contains("works/part-00000"))
    assert(error.getMessage.contains("SHA-256 mismatch"))
    assert(!Files.exists(published))
  }

  test("cloud publication rejects changed decision bytes with the same provenance") {
    val w = work("conf/test/ReplacedDecision", 2011, "A")
    val input = fixture("cloud-replaced-decision", Vector(w))
    val link = decision(w.authors.head.mentionId, researcher(w.authors.head), MatchOutcome.Accepted)
    val accepted = decisions(root.resolve("cloud-replaced-accepted.jsonl"), link)
    val spec = cloudSpec(input, Vector(accepted))
    decisions(accepted, link.copy(confidence = 0.8))
    val published = root.resolve("cloud-replaced-decision-output")
    val error = intercept[IllegalArgumentException] {
      cloudRun(spec, root.resolve("cloud-replaced-decision-stage"), published)
    }
    assert(error.getMessage.contains(accepted.getFileName.toString))
    assert(error.getMessage.contains("SHA-256 mismatch"))
    assert(!Files.exists(published))
  }

  test("cloud publication fails on an unlisted consumed object") {
    val w = work("conf/test/Unlisted", 2011, "A")
    val input = fixture("cloud-unlisted", Vector(w))
    val spec = cloudSpec(input)
    Files.copy(input.resolve("works/part-00000"), input.resolve("works/part-00001"))
    val published = root.resolve("cloud-unlisted-output")
    val error = intercept[IllegalArgumentException] {
      cloudRun(spec, root.resolve("cloud-unlisted-stage"), published)
    }
    assert(error.getMessage.contains("unlisted J09 part"))
    assert(!Files.exists(published))
  }

  test("cloud publication rejects duplicate, traversal and oversized inventory selections") {
    val input = fixture("cloud-malformed", Vector(work("conf/test/Malformed", 2011, "A")))
    val spec = cloudSpec(input)
    val inventory = Path.of(URI.create(spec.inputInventory.get))
    val original = Files.readString(inventory)
    val published = root.resolve("cloud-malformed-output")
    val staging = root.resolve("cloud-malformed-stage")
    def reject(extraRows: Vector[ujson.Value], expected: String): Unit =
      val document = ujson.read(original)
      document("j09").arr ++= extraRows
      Files.writeString(inventory, ujson.write(document), UTF_8)
      val pinned = spec.copy(inputInventorySha256 = Some(sha(inventory).stripPrefix("sha256:")))
      val error = intercept[IllegalArgumentException](cloudRun(pinned, staging, published))
      assert(error.getMessage.contains(expected))
      assert(!Files.exists(published))

    reject(Vector(ujson.read(original)("j09").arr.head), "duplicate path")
    reject(
      Vector(ujson.Obj("path" -> "works/../outside", "sha256" -> ("0" * 64))),
      "invalid J09 part path"
    )
    reject(
      Vector.fill(8192)(ujson.Obj("path" -> "works/part-12345", "sha256" -> ("0" * 64))),
      "too many cloud input objects"
    )
  }

  test("cloud publication refuses an object count over the run's stated bound") {
    val input = fixture("cloud-bounded-objects", Vector(work("conf/test/Bounded", 2011, "A")))
    val spec = cloudSpec(input)
    val listed = ujson.read(Files.readString(Path.of(URI.create(spec.inputInventory.get))))
    val count = listed("j09").arr.size
    val published = root.resolve("cloud-bounded-objects-output")
    val error = intercept[IllegalArgumentException] {
      cloudRun(
        spec.copy(maxInputObjects = count - 1),
        root.resolve("cloud-bounded-objects-stage"),
        published
      )
    }
    assert(error.getMessage.contains("too many cloud input objects"))
    assert(!Files.exists(published))
  }

  test("the staging bounds are validated, defaulted and bound into the run manifest") {
    val input = fixture("cloud-bound-params", Vector(work("conf/test/BoundParams", 2011, "A")))
    val spec = cloudSpec(input)
    assertEquals(spec.maxInputBytes, 2L * 1024L * 1024L * 1024L)
    assertEquals(spec.maxInputObjects, 8192)
    Vector[() => Any](
      () => spec.copy(maxInputBytes = 0L),
      () => spec.copy(maxInputBytes = 2L * 1024L * 1024L * 1024L + 1L),
      () => spec.copy(maxInputObjects = 0),
      () => spec.copy(maxInputObjects = 8193)
    ).foreach { bad =>
      val error = intercept[IllegalArgumentException](bad())
      assert(error.getMessage.contains("cloud input"))
    }
    val bounded = spec.copy(maxInputBytes = 4L * 1024L * 1024L, maxInputObjects = 64)
    val result = cloudRun(
      bounded,
      root.resolve("cloud-bound-params-stage"),
      root.resolve("cloud-bound-params-output")
    )
    assertEquals(result.runManifest.parameters("maxInputBytes"), "4194304")
    assertEquals(result.runManifest.parameters("maxInputObjects"), "64")
  }

  private def cliArgs(extra: String*): Array[String] =
    (Vector(
      "--j09",
      "file:///j09",
      "--output-root",
      "hdfs:///cloud-staging",
      "--bucket",
      "fixture",
      "--start-year",
      "2000",
      "--end-year",
      "2010",
      "--partitions",
      "2",
      "--code-version",
      "t",
      "--publish-root",
      "s3://fixture/pipeline-work/cli-test/spark/",
      "--j09-manifest-sha256",
      "0" * 64,
      "--input-inventory",
      "s3://fixture/pipeline-work/cli-test/inventory.json",
      "--input-inventory-sha256",
      "1" * 64
    ) ++ extra).toArray

  test("the CLI parses the staging bounds and defaults them to the ceilings") {
    val (plain, _) = SparkExportMain.parse(cliArgs())
    assertEquals(plain.maxInputBytes, 2L * 1024L * 1024L * 1024L)
    assertEquals(plain.maxInputObjects, 8192)
    val (bounded, _) =
      SparkExportMain.parse(cliArgs("--max-input-bytes", "4194304", "--max-input-objects", "64"))
    assertEquals(bounded.maxInputBytes, 4194304L)
    assertEquals(bounded.maxInputObjects, 64)
  }

  test("a malformed or out-of-range staging bound is a clear usage error") {
    Vector(
      Seq("--max-input-bytes", "2GiB") -> "--max-input-bytes must be a whole number of bytes",
      Seq("--max-input-bytes", "") -> "--max-input-bytes must be a whole number of bytes",
      Seq("--max-input-bytes", "1.5") -> "--max-input-bytes must be a whole number of bytes",
      Seq("--max-input-objects", "many") -> "--max-input-objects must be a whole number",
      Seq("--max-input-objects", "99999999999") -> "--max-input-objects must be a whole number",
      Seq("--max-input-bytes", "0") -> "cloud input byte bound must be",
      Seq("--max-input-bytes", "2147483649") -> "cloud input byte bound must be",
      Seq("--max-input-objects", "0") -> "cloud input object bound must be",
      Seq("--max-input-objects", "8193") -> "cloud input object bound must be"
    ).foreach { (extra, expected) =>
      val error = intercept[IllegalArgumentException](SparkExportMain.parse(cliArgs(extra*)))
      assert(error.getMessage.contains(expected), s"$extra: ${error.getMessage}")
      assert(!error.isInstanceOf[NumberFormatException], s"$extra")
    }
  }

  test("local runs reject the staging bounds, which apply to cloud publication only") {
    val local = Array(
      "--j09",
      "file:///j09",
      "--output-root",
      "file:///out",
      "--bucket",
      "fixture",
      "--start-year",
      "2000",
      "--end-year",
      "2010",
      "--partitions",
      "2",
      "--code-version",
      "t"
    )
    SparkExportMain.parse(local)
    Vector(
      Seq("--max-input-bytes", "4194304"),
      Seq("--max-input-objects", "64"),
      Seq("--max-input-bytes", "2147483648")
    ).foreach { extra =>
      val error = intercept[IllegalArgumentException](SparkExportMain.parse(local ++ extra))
      assert(error.getMessage.contains("apply only to cloud publication"), error.getMessage)
    }
    val input = fixture("local-bounds", Vector(work("conf/test/LocalBounds", 2011, "A")))
    val spec = SparkExportMain.Spec(
      input.toUri.toASCIIString,
      root.resolve("local-bounds-out").toString,
      "fixture",
      window,
      2,
      "test"
    )
    val error = intercept[IllegalArgumentException](spec.copy(maxInputObjects = 64))
    assert(error.getMessage.contains("apply only to cloud publication"), error.getMessage)
  }

  test("cloud publication rejects a source file that grows beyond the stated byte bound") {
    val input = fixture("cloud-oversized", Vector(work("conf/test/Oversized", 2011, "A")))
    val spec = cloudSpec(input).copy(maxInputBytes = 1024L * 1024L)
    Using.resource(new RandomAccessFile(input.resolve("works/part-00000").toFile, "rw")) {
      _.setLength(1024L * 1024L + 1L)
    }
    val published = root.resolve("cloud-oversized-output")
    val error = intercept[IllegalArgumentException] {
      cloudRun(spec, root.resolve("cloud-oversized-stage"), published)
    }
    assert(error.getMessage.contains("cloud input exceeds byte limit"))
    assert(!Files.exists(published))
  }

  test("the export enriches collaboration metrics on a triangle with a tail and isolates") {
    val publications = Vector(
      work("conf/analytics/AB1", 2010, "A", "B"),
      work("conf/analytics/AB2", 2010, "A", "B"),
      work("conf/analytics/ABC1", 2012, "A", "B", "C"),
      work("conf/analytics/ABC2", 2012, "A", "B", "C"),
      work("conf/analytics/CD1", 2012, "C", "D"),
      work("conf/analytics/CD2", 2012, "C", "D"),
      work("conf/analytics/DE", 2012, "D", "E"),
      work("conf/analytics/FG", 2012, "F", "G"),
      work("conf/analytics/H1", 2010, "H"),
      work("conf/analytics/H2", 2012, "H"),
      work("conf/analytics/Excluded", 2013, "B", "H")
    )
    val mentions = publications.flatMap(_.authors).groupBy(_.rawName)
    val ids = mentions.map((name, rows) => name -> researcher(rows.head))
    val input = fixture("analytics-input", publications)
    val links = decisions(
      input.resolve("links.jsonl"),
      mentions.values.toVector.flatMap(rows =>
        rows.tail.map(row => decision(row.mentionId, ids(row.rawName), MatchOutcome.Accepted))
      )*
    )
    val spec = SparkExportMain.Spec(
      input.toString,
      root.resolve("analytics-output").toString,
      "fixture",
      window,
      2,
      "analytics-test",
      Vector(links.toString),
      pathPairs = Vector(ids("A") -> ids("E"), ids("E") -> ids("F"), ids("B") -> ids("A")),
      comparisonWindow = Some(GraphWindow(2010, 2010))
    )
    val result = SparkExportMain.run(spark, spec)
    val parquet = Path.of(result.outputPath).resolve("parquet")
    assert(Files.isDirectory(parquet.resolve("researcher-metrics")))
    val metrics = spark.read.parquet(parquet.resolve("researcher-metrics").toString)
    val rows = metrics.collect().map(row => row.getAs[String]("researcherId") -> row).toMap
    assertEquals(rows.keySet, ids.values.toSet)
    val a = rows(ids("A"))
    assertEquals(a.getAs[String]("recordType"), "ResearcherMetrics")
    assertEquals(a.getAs[Int]("schemaVersion"), 1)
    assertEquals(a.getAs[Long]("publicationCount"), 4L)
    assertEquals(a.getAs[Long]("distinctCoauthorCount"), 2L)
    assertEquals(a.getAs[Long]("totalCoauthorOccurrences"), 6L)
    assertEquals(a.getAs[Double]("weightedDegree"), 6.0)
    assertEquals(a.getAs[Double]("averageCoauthorsPerPaper"), 1.5)
    assertEquals(a.getAs[Long]("maximumCoauthorsOnOnePaper"), 2L)
    assertEquals(
      a.getAs[Seq[String]]("maximumTeamWorkIds").toVector,
      publications.slice(2, 4).map(_.workId).sorted
    )
    assertEquals(a.getAs[String]("componentId"), "ABCDE".map(c => ids(c.toString)).min)
    assertEquals(a.getAs[Long]("componentSize"), 5L)
    assertEquals(a.getAs[String]("communityId"), Vector(ids("A"), ids("B")).min)
    assertEquals(a.getAs[Double]("bridgeScore"), 1.0)
    assertEquals(a.getAs[Int]("coreness"), 2)
    assertEquals(a.getAs[Int]("windowStartYear") -> a.getAs[Int]("windowEndYear"), 2010 -> 2012)
    assertEquals(
      "BCDEFGH".map(c => rows(ids(c.toString)).getAs[Int]("coreness")).toVector,
      Vector(2, 2, 1, 1, 1, 1, 0)
    )
    assertEquals(rows(ids("F")).getAs[Long]("componentSize"), 2L)
    assertEquals(rows(ids("H")).getAs[Long]("componentSize"), 1L)
    assertEquals(rows(ids("H")).getAs[Long]("publicationCount"), 2L)
    assertEquals(result.counters("component-sizes"), 3L)
    assertEquals(result.counters("singleton-researchers"), 1L)
    assertEquals(result.counters("largest-component-size"), 5L)
    assertEquals(result.largestComponentFraction, 5.0 / 8.0)
    val bridges = spark.read
      .parquet(parquet.resolve("bridges").toString)
      .collect()
      .map(row => row.getAs[String]("researcherId") -> row)
      .toMap
    assertEquals(bridges(ids("C")).getAs[Long]("externalCommunityCount"), 1L)
    assertEquals(bridges(ids("C")).getAs[Long]("crossCommunityCoauthorCount"), 2L)
    assertEquals(bridges(ids("C")).getAs[Double]("fractionalCrossCommunityDegree"), 2.0)
    assertEquals(bridges(ids("D")).getAs[Double]("fractionalCrossCommunityDegree"), 1.0)
    assertEquals(bridges(ids("H")).getAs[Double]("fractionalCrossCommunityDegree"), 0.0)
    val queries = spark.read.parquet(parquet.resolve("path-queries").toString).collect().toVector
    assertEquals(
      queries.map(_.getAs[String]("status")).sorted,
      Vector("DISCONNECTED", "FOUND", "FOUND")
    )
    val queriesFound = queries.filter(_.getAs[String]("status") == "FOUND")
    assertEquals(queriesFound.map(_.getAs[Int]("hopCount")).sorted, Vector(1, 3))
    val longPath = queriesFound.find(_.getAs[Int]("hopCount") == 3).get
    val dynamo = parts(Path.of(result.outputPath).resolve("replay/dynamodb"))
      .flatMap(p => Files.readAllLines(p, UTF_8).asScala)
    val path = dynamo
      .filter(_.contains("\"recordType\":\"PathEvidence\""))
      .map(read[PathEvidence])
      .find(_.evidenceId == longPath.getAs[String]("evidenceId"))
      .get
    val expected = Vector("A", "C", "D", "E").map(ids)
    assertEquals(
      path.researcherIds,
      if expected.head < expected.last then expected else expected.reverse
    )
    val pairs = replay(result, "CoauthorEdge")
      .map(read[CoauthorEdge])
      .map(e => e.edgeId -> StableIds.canonicalPair(e.researcherA, e.researcherB))
      .toMap
    assertEquals(
      path.coauthorEdgeIds.map(pairs),
      path.researcherIds
        .zip(path.researcherIds.tail)
        .map((a, b) => StableIds.canonicalPair(a, b))
    )
    val sourcePath =
      Path.of(result.outputPath).resolve(path.sourceUri.stripPrefix(result.baseUri + "/"))
    val sourceEdges = Files.readAllLines(sourcePath, UTF_8).asScala.toVector.map(read[CoauthorEdge])
    assertEquals(sourceEdges.map(_.edgeId), path.coauthorEdgeIds)
    val comparison = spark.read
      .parquet(parquet.resolve("temporal-comparison").toString)
      .collect()
      .map(row => row.getAs[String]("researcherId") -> row)
      .toMap
    val change = comparison(ids("A"))
    assertEquals(change.getAs[Long]("distinctCoauthorChange"), -1L)
    assertEquals(change.getAs[Double]("averageCoauthorsChange"), -0.5)
    assertEquals(change.getAs[Long]("maximumCoauthorsChange"), -1L)
    assertEquals(change.getAs[Boolean]("componentChanged"), true)
    assertEquals(change.getAs[Long]("componentSizeChange"), -3L)
    assertEquals(change.getAs[Boolean]("communityChanged"), false)
    assertEquals(change.getAs[Double]("bridgeScoreChange"), -1.0)
    assertEquals(change.getAs[Long]("externalCommunityCountChange"), -1L)
    assertEquals(
      change.getAs[Int]("comparisonWindowStartYear") -> change.getAs[Int](
        "comparisonWindowEndYear"
      ),
      2010 -> 2010
    )
    assert(comparison(ids("C")).isNullAt(comparison(ids("C")).fieldIndex("comparison")))
    assert(comparison(ids("C")).isNullAt(comparison(ids("C")).fieldIndex("bridgeScoreChange")))
    val boundedSpec = spec.copy(
      outputRoot = root.resolve("bound-output").toString,
      pathPairs = Vector(ids("A") -> ids("E")),
      pathMaxHops = 2,
      comparisonWindow = None
    )
    val boundError = intercept[IllegalArgumentException](SparkExportMain.run(spark, boundedSpec))
    assert(boundError.getMessage.contains("path hop limit"))
    val topologySpec = boundedSpec.copy(pathPairs = Vector.empty)
    val componentError = intercept[IllegalArgumentException](
      SparkExportMain.run(spark, topologySpec.copy(componentMaxRounds = 1))
    )
    assert(componentError.getMessage.contains("connected components did not converge"))
    val coreError = intercept[IllegalArgumentException](
      SparkExportMain.run(spark, topologySpec.copy(coreMaxRounds = 1))
    )
    assert(coreError.getMessage.contains("k-core did not converge"))
    val incomplete = Files.walk(Path.of(boundedSpec.outputRoot))
    try assert(!incomplete.iterator.asScala.exists(_.getFileName.toString == "_SUCCESS"))
    finally incomplete.close()
  }

  test("a diamond chooses the lexicographically first shortest path within the visited cap") {
    def id(i: Int): String = f"researcher:sc1:$i%032x"
    val (a, b, c, d) = (id(1), id(2), id(3), id(4))
    val hash = new HashPartitioner(2)
    val context = spark.sparkContext
    def edge(left: String, right: String): String =
      StableIds.coauthorEdgeId(left, right, 2010, 2012, SparkRecords.Policy)
    val arcs = Vector(a -> c, c -> d, a -> b, b -> d).flatMap { (left, right) =>
      val id = edge(left, right)
      Vector(left -> CoauthorLink(right, id), right -> CoauthorLink(left, id))
    }
    val labels = context.parallelize(Vector(a, b, c, d).map(_ -> a), 2).partitionBy(hash)
    val graph = CoauthorTopology(
      context.parallelize(arcs, 2).partitionBy(hash),
      labels,
      context.emptyRDD[(String, CoauthorTopology.CoreState)],
      0,
      0
    )
    def search(cap: Long): SelectedPaths =
      SelectedPaths.compute(
        graph,
        Vector(a -> d),
        2,
        cap,
        window,
        inputRun,
        "s3://fixture/out",
        hash
      )
    val path = search(4).evidence.head
    assertEquals(path.researcherIds, Vector(a, b, d))
    assertEquals(path.coauthorEdgeIds, Vector(edge(a, b), edge(b, d)))
    assert(intercept[IllegalArgumentException](search(3)).getMessage.contains("path visited limit"))
  }

  /** Researchers, communities, paths, two topics and six abstracts in one J09 fixture. */
  private def vectorFixture(name: String): Path =
    val works = Vector(
      work("conf/test/Cap0", 2011, "A", "B"),
      work("conf/test/Cap1", 2011, "B", "C"),
      work("conf/test/Cap2", 2012, "C", "D", "E"),
      work("conf/test/Cap3", 2010, "F", "G"),
      work("conf/test/Cap4", 2011, "H"),
      work("conf/test/Cap5", 2012, "A", "D")
    )
    val input = fixture(name, works)
    val topics = Vector("T10001" -> "Graph mining", "T10002" -> "Storage systems")
    write(
      input.resolve("topics"),
      topics.map { (key, label) =>
        val p = works.head.provenance.copy(sourceRecordIds = Vector(key))
        Topic(s"topic:openalex:$key", label, Normalization.label(label), None, p)
      }
    )
    write(
      input.resolve("metadata"),
      works.zipWithIndex.map { (w, i) =>
        SourceWorkMetadata(
          w.workId,
          w.source,
          w.sourceRecordId,
          Vector.empty,
          Vector(s"topic:openalex:${topics(i / 3)._1}"),
          Some(s"Abstract number $i about collaboration."),
          w.provenance
        )
      }
    )
    input

  private def vectorSpec(input: Path, output: String, partitions: Int): SparkExportMain.Spec =
    SparkExportMain.Spec(
      input.toString,
      root.resolve(output).toString,
      "fixture",
      window,
      partitions,
      "test"
    )

  /** One digest over every byte-stable exported file and the non-Parquet load manifests. Spark SQL
    * names each Parquet part with a fresh UUID, so Parquet never repeats bytes.
    */
  private def stableDigest(output: Path): String =
    val files = Using.resource(Files.walk(output)) { paths =>
      paths.iterator.asScala.filter(p => Files.isRegularFile(p)).toVector
    }
    val stable = files
      .map(output.relativize(_).toString)
      .filterNot(p => p.startsWith("parquet/") || p == "_load-manifests.ndjson")
      .filterNot(_.split('/').last.startsWith("."))
      .sorted
      .map(p => s"$p ${sha(output.resolve(p))}")
    val manifests = Files
      .readAllLines(output.resolve("_load-manifests.ndjson"), UTF_8)
      .asScala
      .toVector
      .filterNot(_.contains("/parquet/"))
    IdHash.textHash((stable ++ manifests).mkString("", "\n", "\n"))

  test("an export without a vector cap keeps the exact pre-cap bytes") {
    val input = vectorFixture("vector-uncapped-golden")
    val result = SparkExportMain.run(spark, vectorSpec(input, "vector-uncapped-golden-out", 2))
    // Captured from the export at 849783f, before the vector cap existed.
    assertEquals(
      stableDigest(Path.of(result.outputPath)),
      "sha256:b1fb9349e64be564b41cb4159730cbd2d1633603f8e4d37335387647ddc191e5"
    )
    assert(!result.runManifest.parameters.keySet.exists(_.toLowerCase.contains("vector")))
    assert(!result.counters.keySet.exists(_.startsWith("vector-")))
    val vectorLines = result.manifests.filter(_.destination == "S3_VECTORS").map(_.recordCount)
    assertEquals(vectorLines.sum, result.counters("semantic-documents"))
    assertEquals(result.counters("semantic-documents"), 33L)
  }

  /** Text hashes in vector selection order: round by type position, then type priority. */
  private def priorityOrder(documents: Seq[(DocumentType, String, String)]): Vector[String] =
    documents.toVector
      .groupBy(_._1)
      .toVector
      .flatMap { (kind, rows) =>
        rows.sortBy(row => (row._2, row._3)).zipWithIndex.map { (row, position) =>
          (position, VectorSelection.Priority.indexOf(kind), row._2)
        }
      }
      .sorted
      .map(_._3)

  private def selectionKey(document: SemanticDocument): (DocumentType, String, String) =
    (document.documentType, document.textHash, document.documentId)

  test("the vector selection keeps the exact type-priority prefix at every cut") {
    def hex(i: Int): String = f"$i%032x"
    val text = Vector(
      Vector.tabulate(5)(i => DocumentType.ResearcherProfile -> s"researcher:sc1:${hex(i)}"),
      Vector.tabulate(4)(i => DocumentType.CollaborationPath -> s"evidence:${hex(100 + i)}"),
      Vector.tabulate(3)(i => DocumentType.CommunitySummary -> s"researcher:sc1:${hex(200 + i)}"),
      Vector.tabulate(2)(i => DocumentType.TopicInstitutionSummary -> s"topic:openalex:T1000$i"),
      Vector.tabulate(4)(i =>
        DocumentType.PaperAbstract -> StableIds.workId(source, s"conf/test/S$i").toOption.get
      )
    ).flatten.zipWithIndex.map { case ((kind, entity), i) =>
      InitialEvidence
        .semantic(
          kind,
          entity,
          s"Fixture $i.",
          Vector(entity),
          window,
          inputRun,
          "s3://fixture/out"
        )
    }
    // Shuffle the input so its order cannot leak into the selection.
    val rows = scala.util.Random(7).shuffle(text)
    val input = rows.map(_.document)
    val expected = priorityOrder(input.map(selectionKey))
    assertEquals(expected.size, 18)
    for
      partitions <- Vector(1, 2, 5)
      cap <- Vector(1, 4, 5, 6, 9, 13, 17, 18, 19)
    do
      val rdd = spark.sparkContext.parallelize(rows, partitions)
      val selection = VectorSelection.select(rdd, cap, partitions)
      val keptRows = selection.documents.collect().toVector
      // A document keeps its own text: the selection moves whole rows only.
      assertEquals(keptRows.toSet.subsetOf(rows.toSet), true)
      val kept = keptRows.map(_.document)
      val clue = s"partitions=$partitions cap=$cap"
      assertEquals(priorityOrder(kept.map(selectionKey)), expected.take(cap))
      assertEquals(kept.toSet, input.filter(d => expected.take(cap).contains(d.textHash)).toSet)
      assertEquals(selection.total, 18L, clue)
      assertEquals(selection.kept, cap.min(18).toLong, clue)
      assertEquals(
        selection.keptByType,
        VectorSelection.Priority.map(kind => kept.count(_.documentType == kind).toLong),
        clue
      )
      assertEquals(selection.totalByType, Vector(5L, 4L, 3L, 2L, 4L), clue)
      assertEquals(selection.keptByType, VectorSelection.shares(selection.totalByType, cap), clue)
    val error = intercept[IllegalArgumentException] {
      VectorSelection.select(spark.sparkContext.parallelize(rows, 1), 0, 1)
    }
    assert(error.getMessage.contains("vector document cap must be at least 1"))
  }

  test("the vector shares deal whole rounds across types, priority types first") {
    val totals = Vector(10L, 1L, 5L, 0L, 2L)
    assertEquals(VectorSelection.shares(totals, 1L), Vector(1L, 0L, 0L, 0L, 0L))
    assertEquals(VectorSelection.shares(totals, 4L), Vector(1L, 1L, 1L, 0L, 1L))
    assertEquals(VectorSelection.shares(totals, 5L), Vector(2L, 1L, 1L, 0L, 1L))
    assertEquals(VectorSelection.shares(totals, 8L), Vector(3L, 1L, 2L, 0L, 2L))
    assertEquals(VectorSelection.shares(totals, 9L), Vector(3L, 1L, 3L, 0L, 2L))
    assertEquals(VectorSelection.shares(totals, 18L), totals)
    assertEquals(VectorSelection.shares(totals, 100L), totals)
    // An illustrative large mix: the small topic type stays whole and the cap is exact.
    val integrated = Vector(150000L, 90000L, 70000L, 300L, 4000L)
    val kept = VectorSelection.shares(integrated, 11000L)
    assertEquals(kept.sum, 11000L)
    assertEquals(kept, Vector(2675L, 2675L, 2675L, 300L, 2675L))
  }

  /** The exported S3_VECTORS documents of a local export, each from one whole NDJSON line. */
  private def vectorDocuments(result: SparkExportMain.Result): Vector[SemanticDocument] =
    val output = Path.of(result.outputPath)
    result.manifests.filter(_.destination == "S3_VECTORS").flatMap { manifest =>
      val file = output.resolve(manifest.artifactUri.stripPrefix(result.baseUri + "/"))
      val bytes = Files.readString(file, UTF_8)
      assert(bytes.endsWith("\n"), file.toString)
      val rows = bytes.split("\n", -1).toVector.init.map(read[SemanticDocument])
      assertEquals(rows.size.toLong, manifest.recordCount)
      rows
    }

  /** Names under texts/ of a local export, without checksum or lineage companions. */
  private def textNames(output: Path): Set[String] =
    Using.resource(Files.list(output.resolve("texts"))) { files =>
      files.iterator.asScala
        .map(_.getFileName.toString)
        .filter(name => name.endsWith(".txt") && !name.startsWith("."))
        .map(name => s"texts/$name")
        .toSet
    }

  test("a vector cap exports whole lines and the same documents at any partition count") {
    val input = vectorFixture("vector-capped")
    val uncapped = vectorDocuments(
      SparkExportMain.run(spark, vectorSpec(input, "vector-capped-reference", 2))
    )
    assertEquals(uncapped.size, 33)
    def capped(partitions: Int): (SparkExportMain.Result, Vector[String]) =
      val spec = vectorSpec(input, s"vector-capped-$partitions", partitions)
        .copy(maxVectorDocuments = Some(15))
      val result = SparkExportMain.run(spark, spec)
      val output = Path.of(result.outputPath)
      val documents = vectorDocuments(result)
      documents.foreach { doc =>
        assertEquals(
          sha(output.resolve(doc.textS3Uri.stripPrefix(result.baseUri + "/"))),
          doc.textHash
        )
      }
      // texts/ holds exactly the kept documents' texts, so no URI dangles and none is extra.
      assertEquals(
        textNames(output),
        documents.map(_.textS3Uri.stripPrefix(result.baseUri + "/")).toSet
      )
      val catalog = spark.read
        .parquet(output.resolve("parquet/semantic-documents").toString)
        .collect()
        .toVector
        .map { row =>
          (
            WireEnum.fromWire(DocumentType.values, row.getAs[String]("documentType")).get,
            row.getAs[String]("textHash"),
            row.getAs[String]("documentId")
          )
        }
      // The Parquet catalog holds the kept documents only; the counters keep the total.
      assertEquals(catalog.toSet, documents.map(selectionKey).toSet)
      assertEquals(
        priorityOrder(documents.map(selectionKey)),
        priorityOrder(uncapped.map(selectionKey)).take(15)
      )
      // Path document IDs embed the run, so runs compare by run-independent text hash.
      (result, documents.map(_.textHash).sorted)

    val (one, oneIds) = capped(1)
    val (three, threeIds) = capped(3)
    assertEquals(oneIds.size, 15)
    assertEquals(threeIds, oneIds)
    for result <- Vector(one, three) do
      val parameters = result.runManifest.parameters
      assertEquals(parameters("maxVectorDocuments"), "15")
      assertEquals(parameters("vectorSelectionPolicy"), VectorSelection.Policy)
      assertEquals(
        parameters("vectorSelectionPriority"),
        "RESEARCHER_PROFILE,COLLABORATION_PATH,COMMUNITY_SUMMARY,TOPIC_INSTITUTION_SUMMARY," +
          "PAPER_ABSTRACT"
      )
      assertEquals(result.counters("vector-documents-total"), 33L)
      assertEquals(result.counters("vector-documents-kept"), 15L)
      // 12 profiles, 6 paths, 7 communities, 2 topics, 6 abstracts: three full rounds
      // and the fourth round's first document.
      assertEquals(result.counters("vector-documents-kept-researcher-profile"), 4L)
      assertEquals(result.counters("vector-documents-kept-collaboration-path"), 3L)
      assertEquals(result.counters("vector-documents-kept-community-summary"), 3L)
      assertEquals(result.counters("vector-documents-kept-topic-institution-summary"), 2L)
      assertEquals(result.counters("vector-documents-kept-paper-abstract"), 3L)
      assertEquals(result.counters("semantic-documents"), 15L)
      val written = ujson.read(Files.readString(Path.of(result.outputPath, "_counters.json")))
      assertEquals(written("vector-documents-kept").num, 15.0)
  }

  // Native S3 publication requires one staged text per vector line, so this needs the Spark
  // export itself, which runs only in this suite's session.
  test("native publication accepts a capped export and verifies its text inventory") {
    val input = vectorFixture("vector-native-capped")
    val spec = vectorSpec(input, "vector-native-capped-stage", 2)
      .copy(maxVectorDocuments = Some(15))
    val result = SparkExportMain.run(spark, spec)
    val stage = Path.of(result.outputPath)
    val kept = vectorDocuments(result)
    assertEquals(kept.size, 15)
    assertEquals(result.counters("vector-documents-total"), 33L)
    val published = root.resolve("vector-native-capped-published")
    val metadata = Set("_run-manifest.json", "_load-manifests.ndjson", "_counters.json")
    Using.resource(new CloudExportPublicationSuite.MetadataFileSystem) { local =>
      local.initialize(URI.create("file:///"), new Configuration())
      val target = new HadoopPath(published.toUri)
      CloudExportPublication.publish(
        local,
        new HadoopPath(stage.toUri),
        local,
        target,
        metadata,
        result.baseUri
      )
      CloudExportPublication.verify(local, target, metadata, result.baseUri)
      kept.foreach { doc =>
        val name = doc.textS3Uri.stripPrefix(result.baseUri + "/")
        assertEquals(local.attributes(new HadoopPath(target, name))("sha256"), doc.textHash)
      }
    }
    assertEquals(
      textNames(published),
      kept.map(_.textS3Uri.stripPrefix(result.baseUri + "/")).toSet
    )
  }

  test("the CLI reads the optional vector cap and rejects a malformed one") {
    assertEquals(SparkExportMain.parse(cliArgs())._1.maxVectorDocuments, None)
    assertEquals(
      SparkExportMain.parse(cliArgs("--max-vector-documents", "11000"))._1.maxVectorDocuments,
      Some(11000)
    )
    Vector(
      Seq("--max-vector-documents", "11k") -> "--max-vector-documents must be a whole number",
      Seq("--max-vector-documents", "99999999999") -> "--max-vector-documents must be a whole",
      Seq("--max-vector-documents", "0") -> "vector document cap must be at least 1",
      Seq("--max-vector-documents", "-5") -> "vector document cap must be at least 1"
    ).foreach { (extra, expected) =>
      val error = intercept[IllegalArgumentException](SparkExportMain.parse(cliArgs(extra*)))
      assert(error.getMessage.contains(expected), s"$extra: ${error.getMessage}")
    }
  }
