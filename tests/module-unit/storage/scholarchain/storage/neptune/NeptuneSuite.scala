package scholarchain.storage.neptune

import munit.FunSuite
import java.nio.file.{Files, Paths}
import scholarchain.core.ids.StableIds
import scholarchain.core.model.{
  CoauthorEdge,
  EdgeClass,
  GraphEdge,
  GraphNode,
  LoadManifest,
  NodeClass,
  WorkRecord
}
import scholarchain.core.wire.Wire

class NeptuneSuite extends FunSuite:
  test("Gremlin CSV matches the hand-checked UTF-8 vertex and edge sample") {
    val node = Wire
      .readValidated[GraphNode](
        Files.readString(Paths.get("tests/contracts/resources/wire/GraphNode.v1.json"))
      )
      .toOption
      .get
    val edge = Wire
      .readValidated[GraphEdge](
        Files.readString(Paths.get("tests/contracts/resources/wire/GraphEdge.v1.json"))
      )
      .toOption
      .get
    val work = GraphNode(edge.toId, NodeClass.Work, "Paper, \"One\"", Map.empty, node.provenance)
    val batch = GraphBatch(Vector(work, node), Vector(edge), Vector.empty, Vector.empty)
    val result = NeptuneCsv.encode(batch)
    val root = Paths.get("tests/module-unit/storage/resources/neptune")
    assertEquals(result.vertices, Files.readAllBytes(root.resolve("vertices.csv")).toVector)
    assertEquals(result.edges, Files.readAllBytes(root.resolve("edges.csv")).toVector)
    assertEquals(NeptuneCsv.encode(batch.copy(nodes = batch.nodes.reverse)), result)
    intercept[IllegalArgumentException] {
      NeptuneCsv.encode(
        batch.copy(nodes = Vector(node.copy(properties = Map("bad,key" -> "x")), work))
      )
    }
  }

  test("read-only queries use a fixed template and parameters") {
    val query = ReadQueries.researcher("researcher:sc1:12345678901234567890123456789012")
    assert(query.statement.contains("$id"))
    assert(!query.statement.contains(query.parameters("id")))
    assertEquals(query.parameters("id"), "researcher:sc1:12345678901234567890123456789012")
  }

  test("load rejects substituted artifact and suppresses submitted replay") {
    val fixture =
      Files.readString(Paths.get("tests/module-unit/core/resources/export-v1/LoadManifest.v1.json"))
    val manifest = Wire.readValidated[LoadManifest](fixture).toOption.get.copy(recordCount = 0)
    val graph = GraphBatch(Vector.empty, Vector.empty, Vector.empty, Vector.empty)
    var calls = 0
    val client = java.lang.reflect.Proxy
      .newProxyInstance(
        getClass.getClassLoader,
        Array(classOf[software.amazon.awssdk.services.neptunedata.NeptunedataClient]),
        (_, _, _) => { calls += 1; null }
      )
      .asInstanceOf[software.amazon.awssdk.services.neptunedata.NeptunedataClient]
    val ledger = new SubmissionLedger:
      def claim(m: LoadManifest): Claim = Claim.Submitted
      def submitted(m: LoadManifest, response: Map[String, String]): Unit = ()
      def unknown(m: LoadManifest): Unit = ()
    val good = VerifiedArtifact(manifest.artifactUri, manifest.contentHash, 0, graph)
    var result = good
    val verifier = new ArtifactVerifier:
      def verify(m: LoadManifest): VerifiedArtifact = result
    val coordinator = LoadCoordinator(NeptuneAdapter(client), verifier, ledger)
    val config = LoaderConfig("role", "region")
    result = good.copy(contentHash = "sha256:" + "0" * 64)
    intercept[IllegalArgumentException](coordinator.submit(manifest, graph, config))
    result = good.copy(recordCount = 1)
    intercept[IllegalArgumentException](coordinator.submit(manifest, graph, config))
    result = good
    assertEquals(coordinator.submit(manifest, graph, config), SubmitOutcome.AlreadySubmitted)
    assertEquals(calls, 0)
  }

  test("a verifier without prefix evidence cannot submit the Spark CSV source") {
    val fixture =
      Files.readString(Paths.get("tests/module-unit/core/resources/export-v1/LoadManifest.v1.json"))
    val root = "s3://example/graph/test-run"
    val manifest = Wire
      .readValidated[LoadManifest](fixture)
      .toOption
      .get
      .copy(
        artifactUri = s"$root/replay/neptune/",
        recordCount = 0,
        sourcePointers = Vector(s"$root/replay/neptune-files.ndjson")
      )
    val graph = GraphBatch(Vector.empty, Vector.empty, Vector.empty, Vector.empty)
    val verifier = new ArtifactVerifier:
      def verify(m: LoadManifest): VerifiedArtifact =
        VerifiedArtifact(m.artifactUri, m.contentHash, m.recordCount, graph)
    val prefixObjects = Vector("edges-part-00000.csv", "vertices-part-00000.csv", "extra.csv")
    var loaded = Vector.empty[String]
    import software.amazon.awssdk.services.neptunedata.NeptunedataClient
    import software.amazon.awssdk.services.neptunedata.model.{
      StartLoaderJobRequest,
      StartLoaderJobResponse
    }
    val client = new NeptunedataClient:
      override def serviceName(): String = "fake"
      override def close(): Unit = ()
      override def startLoaderJob(request: StartLoaderJobRequest): StartLoaderJobResponse =
        assertEquals(request.source(), manifest.artifactUri)
        loaded = prefixObjects
        StartLoaderJobResponse.builder().payload(java.util.Map.of("loadId", "test")).build()
    val ledger = new SubmissionLedger:
      def claim(m: LoadManifest): Claim = Claim.Acquired
      def submitted(m: LoadManifest, response: Map[String, String]): Unit = ()
      def unknown(m: LoadManifest): Unit = ()
    val coordinator = LoadCoordinator(NeptuneAdapter(client), verifier, ledger)
    val refused =
      scala.util.Try(coordinator.submit(manifest, graph, LoaderConfig("role", "region")))
    assertEquals(loaded, Vector.empty[String])
    assert(refused.failed.toOption.exists(_.isInstanceOf[IllegalArgumentException]))
  }

  test("empty loader job identifier records unknown and never submitted") {
    val fixture =
      Files.readString(Paths.get("tests/module-unit/core/resources/export-v1/LoadManifest.v1.json"))
    val manifest = Wire.readValidated[LoadManifest](fixture).toOption.get.copy(recordCount = 0)
    val graph = GraphBatch(Vector.empty, Vector.empty, Vector.empty, Vector.empty)
    val response =
      software.amazon.awssdk.services.neptunedata.model.StartLoaderJobResponse.builder().build()
    val client = java.lang.reflect.Proxy
      .newProxyInstance(
        getClass.getClassLoader,
        Array(classOf[software.amazon.awssdk.services.neptunedata.NeptunedataClient]),
        (_, _, _) => response
      )
      .asInstanceOf[software.amazon.awssdk.services.neptunedata.NeptunedataClient]
    var state = Claim.Acquired
    val ledger = new SubmissionLedger:
      def claim(m: LoadManifest): Claim = state
      def submitted(m: LoadManifest, response: Map[String, String]): Unit = state = Claim.Submitted
      def unknown(m: LoadManifest): Unit = state = Claim.Unknown
    val verifier = new ArtifactVerifier:
      def verify(m: LoadManifest): VerifiedArtifact =
        VerifiedArtifact(m.artifactUri, m.contentHash, 0, graph)
    val coordinator = LoadCoordinator(NeptuneAdapter(client), verifier, ledger)
    assertEquals(
      coordinator.submit(manifest, graph, LoaderConfig("role", "region")),
      SubmitOutcome.Unknown
    )
    assertEquals(state, Claim.Unknown)
    assertEquals(
      coordinator.submit(manifest, graph, LoaderConfig("role", "region")),
      SubmitOutcome.Unknown
    )
  }
  test("unsupported bulk relationships are rejected") {
    intercept[IllegalArgumentException](BulkRelationship("edge", "a", "WRONG", "b", Map.empty))
  }

  test("coauthor export requires matching endpoints, window and supporting work") {
    val fixture = Files.readString(Paths.get("tests/contracts/resources/wire/CoauthorEdge.v1.json"))
    val support = Wire.readValidated[CoauthorEdge](fixture).toOption.get
    val a = GraphNode(support.researcherA, NodeClass.Researcher, "A", Map.empty, support.provenance)
    val b = GraphNode(support.researcherB, NodeClass.Researcher, "B", Map.empty, support.provenance)
    val workJson = Files.readString(Paths.get("tests/contracts/resources/wire/WorkRecord.v1.json"))
    val work = Wire.readValidated[WorkRecord](workJson).toOption.get
    val workNode = GraphNode(work.workId, NodeClass.Work, "Work", Map.empty, work.provenance)
    def authored(researcher: String): GraphEdge =
      val edgeId = StableIds.graphEdgeId(
        EdgeClass.Authored,
        researcher,
        work.workId,
        support.provenance.policyVersion.get,
        support.provenance.sourceRecordIds
      )
      GraphEdge(edgeId, researcher, EdgeClass.Authored, work.workId, Map.empty, support.provenance)
    val id = StableIds.graphEdgeId(
      EdgeClass.CoauthoredWith,
      a.nodeId,
      b.nodeId,
      support.provenance.policyVersion.get,
      support.provenance.sourceRecordIds
    )
    val properties = Map(
      "coauthorEdgeId" -> support.edgeId,
      "jointPublicationCount" -> support.jointPublicationCount.toString,
      "firstCollaborationYear" -> support.firstCollaborationYear.toString,
      "lastCollaborationYear" -> support.lastCollaborationYear.toString,
      "windowStartYear" -> support.windowStartYear.toString,
      "windowEndYear" -> support.windowEndYear.toString
    )
    val edge =
      GraphEdge(id, a.nodeId, EdgeClass.CoauthoredWith, b.nodeId, properties, support.provenance)
    val nodes = Vector(a, b, workNode)
    val edges = Vector(edge, authored(a.nodeId), authored(b.nodeId))
    val validBatch = GraphBatch(nodes, edges, Vector(support), Vector(work))
    val edgeCsv = new String(
      NeptuneCsv.encode(validBatch).edges.toArray,
      java.nio.charset.StandardCharsets.UTF_8
    )
    assert(edgeCsv.linesIterator.next().contains("jointPublicationCount:Long"))
    assert(edgeCsv.linesIterator.next().contains("firstCollaborationYear:Int"))
    assert(edgeCsv.contains(support.edgeId))
    val alternateProvenance = support.provenance.copy(
      sourceRecordIds = support.provenance.sourceRecordIds :+ "conf/kdd/Other19"
    )
    val alternateId = StableIds.graphEdgeId(
      EdgeClass.CoauthoredWith,
      a.nodeId,
      b.nodeId,
      alternateProvenance.policyVersion.get,
      alternateProvenance.sourceRecordIds
    )
    val duplicate = edge.copy(edgeId = alternateId, provenance = alternateProvenance)
    assertNotEquals(duplicate.edgeId, edge.edgeId)
    intercept[IllegalArgumentException](
      GraphBatch(nodes, edges :+ duplicate, Vector(support), Vector(work))
    )
    val wider = support.copy(firstCollaborationYear = 2018, lastCollaborationYear = 2020)
    val widerProps = properties
      .updated("firstCollaborationYear", "2018")
      .updated("lastCollaborationYear", "2020")
    val widerEdges = edges.updated(0, edge.copy(properties = widerProps))
    intercept[IllegalArgumentException](GraphBatch(nodes, widerEdges, Vector(wider), Vector(work)))
    val subset = wider.copy(jointPublicationCount = 2)
    val subsetEdges = widerEdges.updated(
      0,
      edge.copy(properties = widerProps.updated("jointPublicationCount", "2"))
    )
    intercept[IllegalArgumentException](
      GraphBatch(nodes, subsetEdges, Vector(subset), Vector(work))
    )
    val feasible = subset.copy(jointPublicationCount = 3)
    val feasibleEdges = widerEdges.updated(
      0,
      edge.copy(properties = widerProps.updated("jointPublicationCount", "3"))
    )
    GraphBatch(nodes, feasibleEdges, Vector(feasible), Vector(work))
    val boundary = subset.copy(firstCollaborationYear = 2019)
    val boundaryEdges = subsetEdges.updated(
      0,
      edge.copy(properties =
        widerProps
          .updated("jointPublicationCount", "2")
          .updated("firstCollaborationYear", "2019")
      )
    )
    GraphBatch(nodes, boundaryEdges, Vector(boundary), Vector(work))
    intercept[IllegalArgumentException](
      GraphBatch(nodes, edges, Vector(support), Vector(work.copy(year = Some(2000))))
    )
    intercept[IllegalArgumentException](
      GraphBatch(nodes, edges, Vector(support), Vector(work.copy(year = None)))
    )
    intercept[IllegalArgumentException](GraphBatch(nodes, edges, Vector.empty, Vector(work)))
    intercept[IllegalArgumentException](GraphBatch(Vector(a), edges, Vector(support), Vector(work)))
    intercept[IllegalArgumentException](
      GraphBatch(nodes, Vector(edge), Vector(support), Vector(work))
    )
    intercept[IllegalArgumentException](GraphBatch(nodes, edges, Vector(support), Vector.empty))
    intercept[IllegalArgumentException](
      GraphBatch(
        nodes,
        edges.updated(0, edge.copy(properties = properties.updated("windowEndYear", "2020"))),
        Vector(support),
        Vector(work)
      )
    )
  }
