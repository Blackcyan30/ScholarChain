package scholarchain.contracts

import scholarchain.contracts.ContractSupport.decoded
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*
import scholarchain.storage.neptune.*

import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.{
  StartLoaderJobRequest,
  StartLoaderJobResponse
}

class GraphStorageContractSuite extends munit.FunSuite {
  private val coauthor = decoded[CoauthorEdge]("CoauthorEdge")
  private val work = decoded[WorkRecord]("WorkRecord")
  private val researcher = decoded[GraphNode]("GraphNode")
  private val authored = decoded[GraphEdge]("GraphEdge")
  private val coauthoredType = EdgeClass.values.find(_.wire == "COAUTHORED_WITH").get
  private val coauthored = GraphEdge(
    StableIds.graphEdgeId(
      coauthoredType,
      coauthor.researcherA,
      coauthor.researcherB,
      coauthor.provenance.policyVersion.get,
      coauthor.provenance.sourceRecordIds
    ),
    coauthor.researcherA,
    coauthoredType,
    coauthor.researcherB,
    Map(
      "coauthorEdgeId" -> coauthor.edgeId,
      "jointPublicationCount" -> coauthor.jointPublicationCount.toString,
      "firstCollaborationYear" -> coauthor.firstCollaborationYear.toString,
      "lastCollaborationYear" -> coauthor.lastCollaborationYear.toString,
      "windowStartYear" -> coauthor.windowStartYear.toString,
      "windowEndYear" -> coauthor.windowEndYear.toString
    ),
    coauthor.provenance
  )
  private val second = authored.copy(
    edgeId = StableIds.graphEdgeId(
      authored.edgeType,
      coauthor.researcherB,
      work.workId,
      authored.provenance.policyVersion.get,
      authored.provenance.sourceRecordIds
    ),
    fromId = coauthor.researcherB,
    properties = Map("position" -> "1")
  )
  private val nodes = Vector(
    researcher,
    researcher.copy(nodeId = coauthor.researcherB, label = "José Müller", properties = Map.empty),
    GraphNode(work.workId, NodeClass.Work, work.title, Map.empty, work.provenance)
  )
  private val evidence = Vector(coauthored, authored, second)

  test("Neptune accepts a stable coauthor edge with both endpoints and a shared supporting work") {
    GraphBatch(nodes, evidence, Vector(coauthor), Vector(work))
    assertEquals(authored.toId, work.workId)
  }

  test("Neptune rejects dangling endpoints and missing researcher-to-work evidence") {
    intercept[IllegalArgumentException] {
      GraphBatch(
        nodes.filterNot(_.nodeId == coauthor.researcherB),
        evidence,
        Vector(coauthor),
        Vector(work)
      )
    }
    intercept[IllegalArgumentException] {
      GraphBatch(nodes, Vector(coauthored, authored), Vector(coauthor), Vector(work))
    }
    intercept[IllegalArgumentException] {
      GraphBatch(nodes, evidence, Vector(coauthor), Vector.empty)
    }
  }

  test("Neptune rejects evidence years outside the collaboration interval and missing work years") {
    Vector(Some(2018), None).foreach { year =>
      intercept[IllegalArgumentException] {
        GraphBatch(nodes, evidence, Vector(coauthor), Vector(work.copy(year = year)))
      }
    }
  }

  test("P07-B5 immutable Neptune CSV verification and durable submission replay".ignore) {
    fail("requires CSV conformance, a production artifact verifier and a durable submission ledger")
  }
}

class GraphArtifactContractSuite extends munit.FunSuite {
  test("Neptune compares the verified artifact with the intended load before claiming it") {
    val node = decoded[GraphNode]("GraphNode")
    val expected = GraphBatch(Vector(node), Vector.empty, Vector.empty, Vector.empty)
    val other = GraphBatch(
      Vector(node.copy(label = "Other graph")),
      Vector.empty,
      Vector.empty,
      Vector.empty
    )
    val manifest = LoadManifest(
      node.provenance.runId,
      "NEPTUNE",
      "s3://test-storage-bucket/graph/checked-fixture.csv",
      IdHash.textHash("checked fixture"),
      1,
      Vector("s3://test-storage-bucket/curated/source.json"),
      node.provenance
    )
    val client = new NeptunedataClient {
      override def serviceName(): String = "neptunedata"
      override def close(): Unit = ()
      override def startLoaderJob(request: StartLoaderJobRequest): StartLoaderJobResponse =
        fail("must verify the artifact before sending a Neptune request")
    }
    val ledger = new SubmissionLedger {
      override def claim(manifest: LoadManifest): Nothing =
        fail("must verify the artifact before claiming the load")

      override def submitted(manifest: LoadManifest, response: Map[String, String]): Unit =
        fail("artifact verification must precede submission")

      override def unknown(manifest: LoadManifest): Unit =
        fail("artifact verification must precede submission")
    }
    val expectedArtifact =
      VerifiedArtifact(manifest.artifactUri, manifest.contentHash, manifest.recordCount, expected)
    val mismatches = Vector(
      expectedArtifact.copy(uri = "s3://test-storage-bucket/graph/other.csv"),
      expectedArtifact.copy(contentHash = IdHash.textHash("other bytes")),
      expectedArtifact.copy(recordCount = 2),
      expectedArtifact.copy(graph = other)
    )
    mismatches.foreach { artifact =>
      var verified = false
      val verifier = new ArtifactVerifier {
        override def verify(input: LoadManifest): VerifiedArtifact = {
          assertEquals(input, manifest)
          verified = true
          artifact
        }
      }
      val coordinator = LoadCoordinator(NeptuneAdapter(client), verifier, ledger)
      val config = LoaderConfig("arn:aws:iam::123456789012:role/TestLoader", "us-east-2")
      intercept[IllegalArgumentException] {
        coordinator.submit(manifest, expected, config)
      }
      assert(verified)
    }
  }
}
