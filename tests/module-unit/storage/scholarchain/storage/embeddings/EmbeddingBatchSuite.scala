package scholarchain.storage.embeddings

import munit.FunSuite
import scholarchain.core.ids.IdHash
import scholarchain.core.model.{LoadManifest, SemanticDocument}
import scholarchain.core.wire.Wire
import scholarchain.storage.dynamodb.*
import scholarchain.storage.s3.*
import scholarchain.storage.vectors.*

class EmbeddingBatchSuite extends FunSuite:
  private val modelVersion = "model@v1#2"
  test("P08-B3 real-service reconciliation of an unknown vector write".ignore) {
    fail("requires the authorized real-service reconciliation implementation")
  }
  private val fixture = Wire
    .readValidated[SemanticDocument](
      java.nio.file.Files.readString(
        java.nio.file.Path.of("tests/module-unit/core/resources/export-v1/SemanticDocument.v1.json")
      )
    )
    .toOption
    .get
  private val hash = IdHash.textHash("abc")
  private val document = fixture.copy(
    textHash = hash,
    documentId = SemanticDocument.stableId(
      fixture.entityId,
      fixture.sourceVersion,
      fixture.documentType,
      fixture.ordinal,
      hash
    )
  )

  private class MemoryObjects extends ObjectStore with BoundedTextReader:
    var rows = Map.empty[(String, String), StoredObject]
    def get(bucket: String, key: String): Option[StoredObject] = rows.get(bucket -> key)
    def get(bucket: String, key: String, maxBytes: Int): Option[StoredObject] =
      val result = get(bucket, key)
      require(result.forall(_.bytes.size <= maxBytes), "object too large")
      result
    def putIfAbsent(bucket: String, key: String, value: StoredObject): Boolean =
      if rows.contains(bucket -> key) then false
      else
        rows += (bucket -> key) -> value
        true

  private class MemoryDynamo extends DynamoPort:
    var rows = Map.empty[TableKey, StoredItem]
    var failFinish = false
    var replayFinish = false
    def get(key: TableKey): Option[StoredItem] = synchronized(rows.get(key))
    def putIfAbsent(item: StoredItem): Boolean = synchronized {
      if rows.contains(item.key) then false
      else
        rows += item.key -> item
        true
    }
    def putIfRevision(item: StoredItem, expected: Long): Boolean = synchronized {
      if failFinish && item.key.sort == "embedding-work-v1" then
        failFinish = false
        throw IllegalStateException("interrupted finishing work")
      if replayFinish && item.key.sort == "embedding-work-v1" then
        replayFinish = false
        rows += item.key -> item
        false
      else if rows.get(item.key).exists(_.revision == expected) then
        rows += item.key -> item
        true
      else false
    }

  private class MemoryVectors extends VectorPort:
    var calls = 0
    var submitted = Vector.empty[Vector[StoredVector]]
    var uncertain = false
    var missingIndex = false
    var commitThenReject = false
    def createBucket(name: String): Unit = ()
    def createIndex(bucket: String, index: VectorIndex, dimension: Int, distance: String): Unit = ()
    def put(bucket: String, index: VectorIndex, values: Vector[StoredVector]): Unit =
      calls += 1
      submitted :+= values
      if commitThenReject && calls == 1 then throw TransientVectorFailure("response lost")
      if commitThenReject then throw RejectedVectorWrite("index missing")
      if missingIndex then throw RejectedVectorWrite("index missing")
      if uncertain then throw TransientVectorFailure("timeout")
    def query(
        bucket: String,
        index: VectorIndex,
        vector: Vector[Float],
        topK: Int,
        filters: Map[String, ujson.Value]
    ): VectorQueryResult =
      VectorQueryResult(Vector.empty, Vector.empty)

  private class FakeEmbedder extends Embedder:
    var calls = 0
    var fail = false
    var failureMessage = "model failed"
    var version: String = EmbeddingBatchSuite.this.modelVersion
    var outputs = Vector.empty[Vector[Float]]
    def modelVersion: String = version
    def embed(text: String): Vector[Float] =
      calls += 1
      if fail then throw IllegalStateException(failureMessage)
      if outputs.isEmpty then Vector(1.0f, 0.0f) else outputs(calls - 1)

  private def setup(
      failFinish: Boolean = false,
      replayFinish: Boolean = false,
      filters: Set[String] = Set.empty,
      vectorAttempts: Int = 1
  ) =
    val objects = new MemoryObjects
    val bytes = "abc".getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
    objects.rows += ("example" -> "profiles/1") ->
      StoredObject(bytes, StoredObject.contentHash(bytes), document.sourcePointers)
    val dynamo = new MemoryDynamo
    dynamo.failFinish = failFinish
    dynamo.replayFinish = replayFinish
    val ledger = new DynamoStore(dynamo)
    val port = new MemoryVectors
    val model = new FakeEmbedder
    val vectors =
      new VectorStore(port, "vectors", VectorPolicy(2, 4096, 2, vectorAttempts, 10, 8192, filters))
    val batch =
      new EmbeddingBatch(
        objects,
        objects,
        ledger,
        vectors,
        model,
        Set("example"),
        BatchLimits(4, 100, 2)
      )
    (batch, objects, ledger, port, model)

  test("successful work is published once and replay skips embedding") {
    val (batch, _, _, port, model) = setup()
    val job = EmbeddingJob(document, Map.empty)
    assertEquals(
      batch.run(EmbeddingManifest(document.provenance.runId, Vector(job))).head.status,
      JobStatus.Published
    )
    assertEquals(
      batch.run(EmbeddingManifest(document.provenance.runId, Vector(job))).head.status,
      JobStatus.Skipped
    )
    assertEquals(port.calls, 1)
    assertEquals(model.calls, 1)
  }

  test("a known failure records the attempt and permits one bounded retry") {
    val (batch, _, ledger, _, model) = setup()
    val job = EmbeddingJob(document, Map.empty)
    model.fail = true
    val failed = batch.run(EmbeddingManifest(document.provenance.runId, Vector(job))).head
    assertEquals(failed.status, JobStatus.Failed)
    assertEquals(
      ledger
        .embeddingAttempt(document.provenance.runId, batch.workIdentity(document, modelVersion), 1)
        .get
        .status,
      "FAILED"
    )
    model.fail = false
    assertEquals(
      batch.run(EmbeddingManifest(document.provenance.runId, Vector(job))).head.status,
      JobStatus.Published
    )
  }

  test("uncertain vector writes remain quarantined across replay") {
    val (batch, _, ledger, port, _) = setup()
    port.uncertain = true
    val job = EmbeddingJob(document, Map.empty)
    val result = batch.run(EmbeddingManifest(document.provenance.runId, Vector(job))).head
    assertEquals(result.status, JobStatus.Unknown)
    assertEquals(
      ledger
        .embeddingAttempt(document.provenance.runId, batch.workIdentity(document, modelVersion), 1)
        .get
        .status,
      "UNKNOWN"
    )
    assertEquals(
      batch.run(EmbeddingManifest(document.provenance.runId, Vector(job))).head.status,
      JobStatus.InProgress
    )
    assertEquals(port.calls, 1)
  }

  test("missing, corrupted, and unapproved source objects never reach the embedder") {
    val (batch, objects, _, port, model) = setup()
    val original = objects.rows("example" -> "profiles/1")
    objects.rows += ("example" -> "profiles/1") -> original.copy(bytes = Vector(0.toByte))
    assertEquals(
      batch
        .run(
          EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
        )
        .head
        .status,
      JobStatus.Failed
    )
    assertEquals(model.calls, 0)
    assertEquals(port.calls, 0)
    val unapproved = document.copy(textS3Uri = "s3://other/profiles/1")
    assertEquals(
      batch
        .run(
          EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(unapproved, Map.empty)))
        )
        .head
        .status,
      JobStatus.Failed
    )
  }

  test("manifest bounds are checked before work begins") {
    val (batch, _, _, _, _) = setup()
    intercept[IllegalArgumentException] {
      batch.run(
        EmbeddingManifest(
          document.provenance.runId,
          Vector.fill(5)(EmbeddingJob(document, Map.empty))
        )
      )
    }
  }

  test("model wire dimensions must match the configured index before ledger work") {
    val (batch, _, ledger, port, model) = setup()
    val manifest =
      EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
    model.version = "model@v1#3"
    assertEquals(batch.run(manifest).head.status, JobStatus.Failed)
    val identity = batch.workIdentity(document, model.version)
    assertEquals(ledger.read(TableKey.artifact(identity, "embedding")), None)
    assertEquals(ledger.read(TableKey.artifact(identity, "embedding-work-v1")), None)
    assertEquals(model.calls, 0)
    assertEquals(port.calls, 0)
    model.version = "model-v1"
    assertEquals(batch.run(manifest).head.status, JobStatus.Failed)
    model.version = modelVersion
    assertEquals(batch.run(manifest).head.status, JobStatus.Published)
  }

  test("each invalid embedding records its own rejection and a valid sibling publishes") {
    val (batch, _, ledger, port, model) = setup()
    model.outputs = Vector(Vector(1.0f), Vector(Float.NaN, 0.0f), Vector(1.0f, 0.0f))
    def numbered(n: Int) = document.copy(
      ordinal = Some(n),
      documentId = SemanticDocument.stableId(
        document.entityId,
        document.sourceVersion,
        document.documentType,
        Some(n),
        document.textHash
      )
    )
    val docs = Vector(numbered(1), numbered(2), numbered(3))
    val result = batch.run(
      EmbeddingManifest(document.provenance.runId, docs.map(doc => EmbeddingJob(doc, Map.empty)))
    )
    assertEquals(
      result.map(_.status),
      Vector(JobStatus.Failed, JobStatus.Failed, JobStatus.Published)
    )
    val first = ledger
      .embeddingAttempt(document.provenance.runId, batch.workIdentity(docs(0), modelVersion), 1)
      .get
    val second = ledger
      .embeddingAttempt(document.provenance.runId, batch.workIdentity(docs(1), modelVersion), 1)
      .get
    assert(first.failure.get.contains("wrong dimension"))
    assert(second.failure.get.contains("non-finite"))
    assertEquals(first.portAttempts, 0)
    assertEquals(second.portAttempts, 0)
    assertEquals(port.calls, 1)
    assertEquals(port.submitted.head.size, 1)
  }

  test("recorded failure survives a work-state crash and can be retried") {
    val (batch, _, _, _, model) = setup(failFinish = true)
    val manifest =
      EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
    model.fail = true
    assertEquals(batch.run(manifest).head.status, JobStatus.Unknown)
    model.fail = false
    assertEquals(batch.run(manifest).head.status, JobStatus.Published)
  }

  test("blank error messages produce retryable failures and a stable reason") {
    val (batch, _, ledger, _, model) = setup()
    val manifest =
      EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
    model.fail = true
    model.failureMessage = " \n\t "
    val first = batch.run(manifest).head
    assertEquals(first.status, JobStatus.Failed)
    assertEquals(first.detail, "operation failed")
    assertEquals(
      ledger
        .embeddingAttempt(document.provenance.runId, batch.workIdentity(document, modelVersion), 1)
        .get
        .failure,
      Some("operation failed")
    )
    model.fail = false
    assertEquals(batch.run(manifest).head.status, JobStatus.Published)
  }

  test("exact terminal work-state replay is accepted") {
    val (batch, _, _, _, _) = setup(replayFinish = true)
    val manifest =
      EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
    assertEquals(batch.run(manifest).head.status, JobStatus.Published)
    assertEquals(batch.run(manifest).head.status, JobStatus.Skipped)
  }

  test("missing index records a definitive failure and allows bounded replay") {
    val (batch, _, ledger, port, _) = setup()
    val manifest =
      EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
    port.missingIndex = true
    assertEquals(batch.run(manifest).head.status, JobStatus.Failed)
    val attempt = ledger
      .embeddingAttempt(document.provenance.runId, batch.workIdentity(document, modelVersion), 1)
      .get
    assertEquals(attempt.portAttempts, 1)
    port.missingIndex = false
    assertEquals(batch.run(manifest).head.status, JobStatus.Published)
  }

  test("a later rejection cannot erase an earlier ambiguous write") {
    val (batch, _, ledger, port, _) = setup(vectorAttempts = 2)
    port.commitThenReject = true
    val manifest =
      EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
    assertEquals(batch.run(manifest).head.status, JobStatus.Unknown)
    val attempt = ledger
      .embeddingAttempt(document.provenance.runId, batch.workIdentity(document, modelVersion), 1)
      .get
    assertEquals(attempt.status, "UNKNOWN")
    assertEquals(attempt.portAttempts, 2)
    assertEquals(batch.run(manifest).head.status, JobStatus.InProgress)
    assertEquals(port.calls, 2)
  }

  test("invalid selectors fail before reserving and a corrected job succeeds") {
    val (batch, _, ledger, port, model) = setup(filters = Set("topicId"))
    val bad = EmbeddingManifest(
      document.provenance.runId,
      Vector(EmbeddingJob(document, Map("topicId" -> "")))
    )
    assertEquals(batch.run(bad).head.status, JobStatus.Failed)
    val logical = batch.workIdentity(document, modelVersion)
    assertEquals(ledger.read(TableKey.artifact(logical, "embedding-work-v1")), None)
    assertEquals(model.calls, 0)
    assertEquals(port.calls, 0)
    val corrected = EmbeddingManifest(
      document.provenance.runId,
      Vector(EmbeddingJob(document, Map("topicId" -> "topic:openalex:T10001")))
    )
    assertEquals(batch.run(corrected).head.status, JobStatus.Published)
  }

  test("null selector map fails before claims and corrected replay succeeds") {
    val (batch, _, ledger, port, model) = setup()
    val bad = EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, null)))
    assertEquals(batch.run(bad).head.status, JobStatus.Failed)
    val logical = batch.workIdentity(document, modelVersion)
    assertEquals(ledger.read(TableKey.artifact(logical, "embedding-work-v1")), None)
    assertEquals(ledger.read(TableKey.artifact(logical, "embedding")), None)
    assertEquals(port.calls, 0)
    assertEquals(model.calls, 0)
    val good =
      EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
    assertEquals(batch.run(good).head.status, JobStatus.Published)
  }

  test("published optional selectors must satisfy every explicit replay binding") {
    val (batch, _, _, port, model) = setup(filters = Set("topicId"))
    val plain =
      EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
    assertEquals(batch.run(plain).head.status, JobStatus.Published)
    val withTopic = EmbeddingManifest(
      document.provenance.runId,
      Vector(EmbeddingJob(document, Map("topicId" -> "topic:openalex:T10001")))
    )
    val conflict = batch.run(withTopic).head
    assertEquals(conflict.status, JobStatus.Conflict)
    assert(conflict.detail.contains("reindex"))
    assertEquals(port.calls, 1)
    assertEquals(model.calls, 1)

    val (second, _, _, secondPort, _) = setup(filters = Set("topicId"))
    assertEquals(second.run(withTopic).head.status, JobStatus.Published)
    assertEquals(second.run(plain).head.status, JobStatus.Skipped)
    val different = EmbeddingManifest(
      document.provenance.runId,
      Vector(EmbeddingJob(document, Map("topicId" -> "topic:openalex:T10002")))
    )
    assertEquals(second.run(different).head.status, JobStatus.Conflict)
    assertEquals(secondPort.calls, 1)
  }

  test("rotated source pointer and version skip unchanged semantic identity") {
    val (batch, _, _, port, _) = setup()
    val first =
      EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
    val original = batch.run(first).head
    val rotated = document.copy(
      sourceVersion = "source-v2",
      textS3Uri = "s3://example/profiles/2",
      documentId = SemanticDocument.stableId(
        document.entityId,
        "source-v2",
        document.documentType,
        document.ordinal,
        document.textHash
      )
    )
    val replay = batch
      .run(EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(rotated, Map.empty))))
      .head
    assertEquals(replay.status, JobStatus.Skipped)
    assertEquals(replay.key, original.key)
    assertEquals(port.calls, 1)
  }

  test("distinct documents use one bounded vector batch and duplicates do not write twice") {
    val (batch, _, _, port, _) = setup()
    val other = document.copy(
      ordinal = Some(1),
      documentId = SemanticDocument.stableId(
        document.entityId,
        document.sourceVersion,
        document.documentType,
        Some(1),
        document.textHash
      )
    )
    val jobs = Vector(
      EmbeddingJob(document, Map.empty),
      EmbeddingJob(other, Map.empty),
      EmbeddingJob(document, Map.empty)
    )
    val result = batch.run(EmbeddingManifest(document.provenance.runId, jobs))
    assertEquals(
      result.map(_.status),
      Vector(JobStatus.Published, JobStatus.Published, JobStatus.InProgress)
    )
    assertEquals(port.submitted.map(_.size), Vector(2))
  }

  test("load manifest validates artifact bytes and record count before writing") {
    val (batch, objects, _, port, _) = setup()
    val base = Wire
      .readValidated[LoadManifest](
        java.nio.file.Files.readString(
          java.nio.file.Path.of("tests/module-unit/core/resources/export-v1/LoadManifest.v1.json")
        )
      )
      .toOption
      .get
    val bytes =
      (Wire.write(document) + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
    val hash = StoredObject.contentHash(bytes)
    val manifest = base.copy(
      destination = "S3_VECTORS",
      artifactUri = "s3://example/manifests/one",
      contentHash = hash,
      recordCount = 1
    )
    objects.rows += ("example" -> "manifests/one") -> StoredObject(bytes, hash, base.sourcePointers)
    intercept[IllegalArgumentException] {
      batch.runLoadManifest(manifest.copy(recordCount = 2), 4096)
    }
    intercept[IllegalArgumentException] {
      batch.runLoadManifest(manifest.copy(contentHash = "sha256:" + "a" * 64), 4096)
    }
    assertEquals(port.calls, 0)
    assertEquals(batch.runLoadManifest(manifest, 4096).head.status, JobStatus.Published)
  }
