package scholarchain.contracts

import scala.collection.mutable.ArrayBuffer

import scholarchain.contracts.ContractSupport.decoded
import scholarchain.core.ids.IdHash
import scholarchain.core.model.*
import scholarchain.storage.vectors.*
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.s3vectors.model.{
  PutVectorsRequest,
  PutVectorsResponse,
  TooManyRequestsException
}

class VectorStorageContractSuite extends munit.FunSuite {
  private val work = decoded[WorkRecord]("WorkRecord")
  private val text = "Authoritative paper text belongs in ordinary S3. " * 100
  private val textHash = IdHash.textHash(text)
  private val documentId =
    SemanticDocument.stableId(work.workId, "dblp-v1", DocumentType.PaperAbstract, None, textHash)
  private val document = SemanticDocument(
    documentId,
    DocumentType.PaperAbstract,
    work.workId,
    "dblp-v1",
    None,
    2019,
    2019,
    textHash,
    "s3://test-storage-bucket/semantic/paper.json",
    Vector("s3://test-storage-bucket/curated/paper.json"),
    work.provenance
  )
  private val model = "test-model-v1"
  private val input = VectorInput(document, model, Vector(0.1f, 0.2f), Map.empty)
  private val policy = VectorPolicy(2, 1024, 2, 2, 3, 4096, Set("workId"))
  private val index = VectorIndex.Paper

  private class FakeVectors extends VectorPort {
    val submissions: ArrayBuffer[Vector[StoredVector]] = ArrayBuffer.empty
    var failAfterSubmit = false

    override def createBucket(name: String): Unit = fail("test does not provision a bucket")

    override def createIndex(
        bucket: String,
        index: VectorIndex,
        dimension: Int,
        distance: String
    ): Unit = fail("test does not provision an index")

    override def put(bucket: String, index: VectorIndex, vectors: Vector[StoredVector]): Unit = {
      submissions += vectors
      if (failAfterSubmit) throw new IllegalStateException("acknowledgment lost")
    }

    override def query(
        bucket: String,
        index: VectorIndex,
        vector: Vector[Float],
        topK: Int,
        filters: Map[String, ujson.Value]
    ): VectorQueryResult = fail("write tests do not query")
  }

  test("S3 Vectors collapses identical keys and stores only compact provenance and text pointers") {
    val port = new FakeVectors
    val result = VectorStore(port, "test-vector-bucket", policy).write(index, Vector(input, input))

    assertEquals(result.written.toVector, Vector(input.key))
    assert(result.rejected.isEmpty)
    assert(result.unknown.isEmpty)
    assertEquals(port.submissions.map(_.map(_.key)).toVector, Vector(Vector(input.key)))
    val metadata = port.submissions.head.head.metadata
    assertEquals(metadata("textS3Uri"), ujson.Str(document.textS3Uri))
    assertEquals(metadata("textHash"), ujson.Str(document.textHash))
    assertEquals(metadata("documentId"), ujson.Str(document.documentId))
    assertEquals(metadata("runId"), ujson.Str(document.provenance.runId))
    assertEquals(metadata("windowStartYear"), ujson.Num(2019))
    assert(!ujson.write(ujson.Obj.from(metadata)).contains(text.take(80)))
  }

  test("S3 Vectors rejects conflicting duplicate keys and malformed metadata before submission") {
    val port = new FakeVectors
    val store = VectorStore(port, "test-vector-bucket", policy)
    val conflictingDuplicate = input.copy(values = Vector(0.2f, 0.1f))
    assertEquals(conflictingDuplicate.key, input.key)
    val collision = store.write(index, Vector(input, conflictingDuplicate))
    assert(collision.written.isEmpty)
    assert(collision.rejected.exists(_.key.contains(input.key)))
    assert(collision.unknown.isEmpty)

    val malformed = Vector(
      input.copy(attributes = Map("text" -> text)),
      input.copy(document = document.copy(textS3Uri = "")),
      input.copy(modelVersion = " "),
      input.copy(values = Vector(Float.NaN, 0.2f))
    )
    malformed.foreach { bad =>
      val result = store.write(index, Vector(bad))
      assert(result.written.isEmpty)
      assertEquals(result.rejected.size, 1)
      assert(result.unknown.isEmpty)
    }
    assert(port.submissions.isEmpty)
  }

  test("S3 Vectors reports a lost acknowledgment as unknown, preserving the attempted key") {
    val port = new FakeVectors
    port.failAfterSubmit = true
    val result = VectorStore(port, "test-vector-bucket", policy).write(index, Vector(input))
    assert(result.written.isEmpty)
    assert(result.rejected.isEmpty)
    assertEquals(result.unknown.map(_.key).toVector, Vector(Some(input.key)))
    assertEquals(result.unknown.head.attempts, port.submissions.size)
    assertEquals(port.submissions.map(_.map(_.key)).toVector, Vector(Vector(input.key)))
  }

  test("SDK throttling retries the same vector and preserves uncertainty after exhaustion") {
    for (throttledCalls <- Vector(1, policy.maxAttempts)) {
      val submissions = ArrayBuffer.empty[PutVectorsRequest]
      val sdk = new S3VectorsClient {
        override def serviceName(): String = "s3vectors"
        override def close(): Unit = ()

        override def putVectors(request: PutVectorsRequest): PutVectorsResponse = {
          submissions += request
          if (submissions.size <= throttledCalls)
            throw TooManyRequestsException
              .builder()
              .statusCode(429)
              .message("fixture throttle")
              .build()
          PutVectorsResponse.builder().build()
        }
      }
      val result = VectorStore(AwsVectorPort(sdk), "test-vector-bucket", policy)
        .write(index, Vector(input))
      assertEquals(submissions.size, 2)
      assertEquals(submissions.toVector.distinct.size, 1)
      assertEquals(submissions.head.vectors().get(0).key(), input.key)
      assertEquals(result.attempts, Map(input.key -> 2))
      assertEquals(result.rejected, Vector.empty)
      if (throttledCalls < policy.maxAttempts) {
        assertEquals(result.written, Vector(input.key))
        assertEquals(result.unknown, Vector.empty)
      } else {
        assertEquals(result.written, Vector.empty)
        assertEquals(
          result.unknown.map(item => item.key -> item.attempts),
          Vector(Some(input.key) -> 2)
        )
      }
    }
  }
}
