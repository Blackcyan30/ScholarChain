package scholarchain.storage.vectors

import munit.FunSuite
import scholarchain.core.model.SemanticDocument
import scholarchain.core.wire.Wire
import scala.jdk.CollectionConverters.*
import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.s3vectors.model.{
  QueryOutputVector,
  QueryVectorsRequest,
  QueryVectorsResponse,
  NotFoundException,
  PutVectorsRequest,
  PutVectorsResponse
}

class VectorStoreSuite extends FunSuite:
  private val json = java.nio.file.Files.readString(
    java.nio.file.Path.of(
      "tests/module-unit/core/resources/export-v1/SemanticDocument.v1.json"
    )
  )
  private val document = Wire.readValidated[SemanticDocument](json).toOption.get
  private val policy =
    VectorPolicy(2, 2048, 2, 3, 10, 4096, Set("topicId", "source", "windowStartYear"))
  private val input =
    VectorInput(document, "model-v1", Vector(0.1f, 0.2f), Map("topicId" -> "topic:openalex:T10001"))

  private class MemoryPort extends VectorPort:
    var calls = Vector.empty[Vector[StoredVector]]
    var failures = 0
    var filters = Map.empty[String, ujson.Value]
    def createBucket(name: String): Unit = ()
    def createIndex(bucket: String, index: VectorIndex, dimension: Int, distance: String): Unit = ()
    def put(bucket: String, index: VectorIndex, vectors: Vector[StoredVector]): Unit =
      calls :+= vectors
      if failures > 0 then
        failures -= 1
        throw TransientVectorFailure("temporary")
    def query(
        bucket: String,
        index: VectorIndex,
        vector: Vector[Float],
        topK: Int,
        suppliedFilters: Map[String, ujson.Value]
    ): VectorQueryResult =
      filters = suppliedFilters
      VectorQueryResult(Vector.empty, Vector.empty)

  test("index mapping and content keys preserve text and model identity") {
    assertEquals(VectorIndex.values.length, 5)
    val first = VectorKey.derive("document", "sha256:" + "a" * 64, "model-a", "s3://x/a")
    assertEquals(first, VectorKey.derive("document", "sha256:" + "a" * 64, "model-a", "s3://x/a"))
    assertNotEquals(
      first,
      VectorKey.derive("document", "sha256:" + "b" * 64, "model-a", "s3://x/a")
    )
    assertNotEquals(
      first,
      VectorKey.derive("document", "sha256:" + "a" * 64, "model-b", "s3://x/a")
    )
  }

  test("current keys bind the time window and legacy keys stay readable") {
    val port = MemoryPort()
    val store = VectorStore(port, "vectors", policy)
    val later = input.copy(document = document.copy(windowStartYear = document.windowStartYear + 1))
    assertNotEquals(input.key, later.key)
    assertEquals(store.write(VectorIndex.Researcher, Vector(input, later)).written.size, 2)
    val stored = port.calls.flatten.find(_.key == input.key).get
    val legacy = stored.metadata.removed("vectorSchemaVersion").removed("sourcePointersHash")
    val legacyKey = VectorKey.derive(
      document.documentId,
      document.textHash,
      input.modelVersion,
      document.textS3Uri
    )
    VectorMetadata.validateContent(VectorIndex.Researcher, legacyKey, legacy)
    val windowKey = VectorKey.deriveCurrent(
      document.documentId,
      document.textHash,
      input.modelVersion,
      document.textS3Uri,
      document.windowStartYear,
      document.windowEndYear
    )
    VectorMetadata.validateContent(VectorIndex.Researcher, windowKey, stored.metadata)
    assertNotEquals(windowKey, stored.key)
    intercept[IllegalArgumentException] {
      VectorMetadata.validateContent(
        VectorIndex.Researcher,
        stored.key,
        stored.metadata.updated("runId", ujson.Str("run:" + "0" * 32))
      )
    }
    intercept[IllegalArgumentException] {
      VectorMetadata.validateContent(
        VectorIndex.Researcher,
        legacyKey,
        legacy.updated("sourcePointersHash", ujson.Str("invalid"))
      )
    }
    assertEquals(stored.metadata("researcherId"), ujson.Str(document.entityId))
    assertEquals(stored.metadata("vectorSchemaVersion"), ujson.Str("2"))
  }

  test("later checked I/O failure preserves earlier acknowledged batches") {
    var putCount = 0
    val port = new MemoryPort:
      override def put(bucket: String, index: VectorIndex, values: Vector[StoredVector]): Unit =
        putCount += 1
        if putCount == 2 then throw new java.io.IOException("network")
    val store = VectorStore(port, "vectors", policy.copy(batchSize = 1))
    val result =
      store.write(VectorIndex.Researcher, Vector(input, input.copy(modelVersion = "model-v2")))
    assertEquals(result.written.size, 1)
    assertEquals(result.unknown.size, 1)
    assertEquals(result.attempts.values.toVector, Vector(1, 1))
  }

  test("SDK not-found response is a definite rejection with the attempted count") {
    val client = new S3VectorsClient:
      override def serviceName(): String = "test"
      override def close(): Unit = ()
      override def putVectors(request: PutVectorsRequest): PutVectorsResponse =
        throw NotFoundException.builder().message("index missing").build()
    val store = VectorStore(AwsVectorPort(client), "vectors", policy)
    val result = store.write(VectorIndex.Researcher, Vector(input))
    assertEquals(result.rejected.map(_.key), Vector(Some(input.key)))
    assertEquals(result.rejected.head.attempts, 1)
    assertEquals(result.unknown.size, 0)
  }

  test("schema and model filters are explicitly configurable") {
    val port = MemoryPort()
    val store = VectorStore(
      port,
      "vectors",
      policy.copy(filterFields = Set("embeddingModel", "vectorSchemaVersion"))
    )
    store.query(
      VectorIndex.Researcher,
      Vector(0.1f, 0.2f),
      1,
      Map("embeddingModel" -> ujson.Str("model-v1"), "vectorSchemaVersion" -> ujson.Str("2"))
    )
    assertEquals(port.filters("vectorSchemaVersion"), ujson.Str("2"))
  }

  test("a run filter accepts only a configured stable run and rejects cross-run hits") {
    var result = VectorQueryResult(Vector.empty, Vector.empty)
    val port = new MemoryPort:
      override def query(
          bucket: String,
          index: VectorIndex,
          vector: Vector[Float],
          topK: Int,
          suppliedFilters: Map[String, ujson.Value]
      ): VectorQueryResult =
        filters = suppliedFilters
        result
    val store = VectorStore(port, "vectors", policy.copy(filterFields = Set("runId", "other")))
    val requestedRun = ujson.Str(document.provenance.runId)
    val otherRun = ujson.Str("run:" + "0" * 32)
    val vector = Vector(0.1f, 0.2f)
    assertEquals(
      store.write(VectorIndex.Researcher, Vector(input.copy(attributes = Map.empty))).written.size,
      1
    )
    val stored = port.calls.flatten.head
    val matching = VectorMatch(stored.key, Some(0.1f), stored.metadata)
    val outside = VectorMatch(stored.key, Some(0.2f), stored.metadata.updated("runId", otherRun))
    result = VectorQueryResult(Vector(matching, outside), Vector.empty)
    val observed = store.query(VectorIndex.Researcher, vector, 2, Map("runId" -> requestedRun))
    assertEquals(port.filters, Map("runId" -> requestedRun))
    assertEquals(observed.matches, Vector(matching))
    assertEquals(observed.rejected.size, 1)
    intercept[IllegalArgumentException] {
      store.query(VectorIndex.Researcher, vector, 2, Map("runId" -> ujson.Str("invalid")))
    }
    intercept[IllegalArgumentException] {
      store.query(VectorIndex.Researcher, vector, 2, Map("other" -> requestedRun))
    }
    intercept[IllegalArgumentException] {
      VectorStore(port, "vectors", policy)
        .query(VectorIndex.Researcher, vector, 2, Map("runId" -> requestedRun))
    }
  }

  test("keys reject malformed document IDs and bind the text pointer") {
    intercept[IllegalArgumentException] {
      VectorKey.derive("bad\ud800", document.textHash, "model-a", document.textS3Uri)
    }
    assertNotEquals(
      input.key,
      VectorKey.derive(document.documentId, document.textHash, "model-v1", "s3://other/path")
    )
  }

  test("unknown transient outcomes are distinct from rejected writes") {
    val port = MemoryPort()
    port.failures = 3
    val result = VectorStore(port, "vectors", policy).write(VectorIndex.Researcher, Vector(input))
    assertEquals(result.unknown.head.attempts, 3)
    assertEquals(result.rejected.size, 0)
  }

  test("policy rejects invalid configuration") {
    intercept[IllegalArgumentException] {
      VectorPolicy(0, 100, 10, 3, 10, 1000, Set("researcherId"))
    }
  }

  test("write retries transient errors and returns compact source metadata") {
    val port = MemoryPort()
    port.failures = 2
    val store = VectorStore(port, "vectors", policy)
    val result = store.write(VectorIndex.Researcher, Vector(input, input))
    assertEquals(result.written, Vector(input.key))
    assertEquals(port.calls.size, 3)
    assertEquals(port.calls.last.head.metadata("textS3Uri").str, document.textS3Uri)
    assertEquals(port.calls.last.head.metadata("embeddingModel").str, "model-v1")
    assert(!port.calls.last.head.metadata.contains("text"))
  }

  test("conflicting duplicates and malformed documents are rejected") {
    val port = MemoryPort()
    val store = VectorStore(port, "vectors", policy)
    val conflict = input.copy(values = Vector(0.4f, 0.5f))
    val invalid = input.copy(document = document.copy(textS3Uri = ""))
    val result = store.write(VectorIndex.Researcher, Vector(input, conflict, invalid))
    assertEquals(result.written, Vector.empty)
    assertEquals(result.rejected.size, 2)
    assert(port.calls.isEmpty)
  }

  test("attempt exhaustion is recorded per key") {
    val port = MemoryPort()
    port.failures = 5
    val result = VectorStore(port, "vectors", policy).write(VectorIndex.Researcher, Vector(input))
    assertEquals(result.unknown.head.attempts, 3)
    assertEquals(port.calls.size, 3)
  }

  test("query validates dimensions and configured filter capabilities") {
    val port = MemoryPort()
    val store = VectorStore(port, "vectors", policy)
    store.query(
      VectorIndex.Researcher,
      Vector(0.1f, 0.2f),
      3,
      Map("topicId" -> ujson.Str("topic:openalex:T10001"))
    )
    assertEquals(port.filters, Map("topicId" -> ujson.Str("topic:openalex:T10001")))
    intercept[IllegalArgumentException] {
      store.query(VectorIndex.Researcher, Vector(0.1f), 3, Map.empty)
    }
    intercept[IllegalArgumentException] {
      store.query(VectorIndex.Researcher, Vector(0.1f, 0.2f), 3, Map("unknown" -> ujson.Str("x")))
    }
    intercept[IllegalArgumentException] {
      store.query(VectorIndex.Researcher, Vector(0.1f, 0.2f), Int.MaxValue, Map.empty)
    }
    store.query(
      VectorIndex.Researcher,
      Vector(0.1f, 0.2f),
      3,
      Map("windowStartYear" -> ujson.Num(2015))
    )
    assertEquals(port.filters("windowStartYear").num, 2015.0)
    intercept[IllegalArgumentException] {
      store.query(
        VectorIndex.Researcher,
        Vector(0.1f, 0.2f),
        3,
        Map("topicId" -> ujson.Str(document.entityId))
      )
    }
    intercept[IllegalArgumentException] {
      store.query(
        VectorIndex.Researcher,
        Vector(0.1f, 0.2f),
        3,
        Map("windowStartYear" -> ujson.Num(1.5))
      )
    }
  }

  test("batches split by byte limit rather than rejecting valid items") {
    val firstPort = MemoryPort()
    VectorStore(firstPort, "vectors", policy).write(VectorIndex.Researcher, Vector(input))
    val v = firstPort.calls.head.head
    val one = ujson.Obj(
      "key" -> ujson.Str(v.key),
      "data" -> ujson.Arr.from(v.values.map(x => ujson.Num(x.toDouble))),
      "metadata" -> ujson.Obj.from(v.metadata)
    )
    val bytes = ujson.write(one).getBytes(java.nio.charset.StandardCharsets.UTF_8).length + 2
    val port = MemoryPort()
    val store = VectorStore(port, "vectors", policy.copy(maxRequestBytes = bytes))
    val result =
      store.write(VectorIndex.Researcher, Vector(input, input.copy(modelVersion = "model-v2")))
    assertEquals(result.written.size, 2)
    assertEquals(result.rejected.size, 0)
    assertEquals(port.calls.map(_.size), Vector(1, 1))
  }

  test("untrusted arbitrary metadata and oversized request are rejected") {
    val port = MemoryPort()
    val arbitrary = input.copy(attributes = Map("text" -> "long body"))
    val store = VectorStore(port, "vectors", policy.copy(filterFields = Set("text")))
    assertEquals(store.write(VectorIndex.Researcher, Vector(arbitrary)).rejected.size, 1)
    val tiny = VectorStore(port, "vectors", policy.copy(maxRequestBytes = 1))
    assertEquals(tiny.write(VectorIndex.Researcher, Vector(input)).rejected.size, 1)
    assert(port.calls.isEmpty)
  }

  test("write rejects invalid policy or prompt hash fields") {
    val port = MemoryPort()
    val invalidPolicy = input.copy(document =
      document.copy(provenance = document.provenance.copy(policyVersion = Some("policy\u001fbad")))
    )
    val invalidPrompt = input.copy(document =
      document.copy(provenance = document.provenance.copy(promptVersion = Some("prompt\ud800")))
    )
    val result = VectorStore(port, "vectors", policy).write(
      VectorIndex.Researcher,
      Vector(invalidPolicy, invalidPrompt)
    )
    assertEquals(result.rejected.size, 2)
    assert(port.calls.isEmpty)
  }

  test("identity selectors agree with the semantic document on writes and reads") {
    val port = MemoryPort()
    val other = "researcher:sc1:" + "a" * 32
    val store = VectorStore(port, "vectors", policy.copy(filterFields = Set("researcherId")))
    val mismatch = input.copy(attributes = Map("researcherId" -> other))
    assertEquals(store.write(VectorIndex.Researcher, Vector(mismatch)).rejected.size, 1)
    val valid = input.copy(attributes = Map("researcherId" -> document.entityId))
    assertEquals(store.write(VectorIndex.Researcher, Vector(valid)).written.size, 1)
    val stored = port.calls.head.head
    val selectors = Vector(
      (VectorIndex.Researcher, document.entityId, "researcherId", other),
      (VectorIndex.Community, document.entityId, "communityId", other),
      (VectorIndex.Paper, "work:sc1:" + "b" * 32, "workId", "work:sc1:" + "c" * 32),
      (VectorIndex.TopicInstitution, "topic:openalex:T10001", "topicId", "topic:openalex:T10002"),
      (
        VectorIndex.TopicInstitution,
        "institution:sc1:" + "d" * 32,
        "institutionId",
        "institution:sc1:" + "e" * 32
      )
    )
    selectors.foreach { (index, entity, field, different) =>
      val metadata = stored.metadata.removed("researcherId").removed("topicId") ++ Map(
        "documentType" -> ujson.Str(index.documentType.wire),
        "entityId" -> ujson.Str(entity),
        field -> ujson.Str(different)
      )
      intercept[IllegalArgumentException] {
        VectorMetadata.validateContent(index, stored.key, metadata)
      }
      VectorMetadata.validateContent(index, stored.key, metadata.updated(field, ujson.Str(entity)))
    }
  }

  test("SDK query isolates malformed hits and retains numeric years") {
    val samplePort = MemoryPort()
    VectorStore(samplePort, "vectors", policy).write(VectorIndex.Researcher, Vector(input))
    val original = samplePort.calls.head.head.metadata
    def awsMeta(values: Map[String, ujson.Value]): Document =
      Document.fromMap(values.map { (k, v) =>
        k -> (v match
          case ujson.Str(s) => Document.fromString(s)
          case ujson.Num(n) => Document.fromNumber(n)
          case _            => throw IllegalArgumentException("bad fixture"))
      }.asJava)
    val bad = original.updated("textS3Uri", ujson.Num(4))
    val exactFraction = awsMeta(original)
      .asMap()
      .asScala
      .toMap
      .updated("windowStartYear", Document.fromNumber("2015.00000000000000000001"))
    val responses = Vector(
      null,
      QueryOutputVector.builder().key("missing").build(),
      QueryOutputVector.builder().key("bad").metadata(awsMeta(bad)).build(),
      QueryOutputVector.builder().key(input.key).metadata(awsMeta(original)).distance(0.1f).build(),
      QueryOutputVector
        .builder()
        .key(input.key)
        .metadata(awsMeta(original.updated("runId", ujson.Str("bad"))))
        .distance(0.1f)
        .build(),
      QueryOutputVector
        .builder()
        .key(input.key)
        .metadata(awsMeta(original))
        .distance(Float.NaN)
        .build(),
      QueryOutputVector
        .builder()
        .key(input.key)
        .metadata(Document.fromMap(exactFraction.asJava))
        .distance(0.1f)
        .build()
    )
    var queryRequest: QueryVectorsRequest = null
    val client = new S3VectorsClient:
      override def serviceName(): String = "test"
      override def close(): Unit = ()
      override def queryVectors(request: QueryVectorsRequest): QueryVectorsResponse =
        queryRequest = request
        QueryVectorsResponse.builder().vectors(responses.asJava).build()
    val result = AwsVectorPort(client).query(
      "bucket",
      VectorIndex.Researcher,
      Vector(0.1f, 0.2f),
      3,
      Map("windowStartYear" -> ujson.Num(2015))
    )
    assertEquals(result.rejected.size, 6)
    assertEquals(result.matches.size, 1)
    assertEquals(result.matches.head.metadata("windowStartYear").num, 2015.0)
    assert(queryRequest.filter().asMap().get("windowStartYear").isNumber)
  }
