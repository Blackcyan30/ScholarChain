package scholarchain.spark

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import scala.jdk.CollectionConverters.*

import munit.FunSuite
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{Path as HadoopPath}
import org.apache.parquet.hadoop.ParquetFileReader
import org.apache.parquet.hadoop.util.HadoopInputFile
import org.apache.parquet.schema.Type.Repetition.{OPTIONAL, REQUIRED}
import org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.{BINARY, INT32, INT64}
import org.apache.parquet.schema.GroupType
import org.apache.spark.sql.SparkSession

import scholarchain.core.ids.{IdHash, Normalization, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.Validator
import scholarchain.core.wire.{RecordCodec, Wire}

final class SparkExportSuite extends FunSuite:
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
    val parameters = Map("policyVersion" -> "graph-export-v2")
    val digest = IdHash.textHash(name)
    val runId = StableIds.runId(
      "J09-graph-candidate-export",
      "test",
      1,
      digest,
      1,
      Vector(snapshot),
      Vector(inputRun),
      parameters
    )
    val run = RunManifest(
      runId,
      "J09-graph-candidate-export",
      "test",
      1,
      digest,
      1,
      Vector(snapshot),
      Vector(inputRun),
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
      other.copy(provenance = other.provenance.copy(runId = otherRun))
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
    val evidence =
      InitialEvidence.compute(graph, result, window, inputRun, "s3://fixture/output", 2)
    assertEquals(evidence.memberships.collect().map(_.researcherId).toSet, Set(idA, idB, idC))
    assertEquals(evidence.sizes.collect().map(_.memberCount).sorted.toVector, Vector(1L, 2L))
    assertEquals(
      evidence.crossEdges.values.collect().map(_.coauthorEdgeIds.size).toVector,
      Vector(2)
    )
    assert(
      evidence.paths
        .collect()
        .forall(p =>
          p.researcherIds.size == 2 && p.coauthorEdgeIds.size == 1 &&
            p.windowStartYear == 2010 && p.windowEndYear == 2012
        )
    )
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
