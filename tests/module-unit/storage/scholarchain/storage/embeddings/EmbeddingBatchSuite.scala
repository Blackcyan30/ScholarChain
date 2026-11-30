package scholarchain.storage.embeddings

import munit.FunSuite
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.{LoadManifest, SemanticDocument}
import scholarchain.core.wire.Wire
import scholarchain.storage.dynamodb.*
import scholarchain.storage.s3.*
import scholarchain.storage.vectors.*
import java.lang.reflect.{InvocationHandler, Method, Proxy}
import java.util.concurrent.{CountDownLatch, TimeUnit}
import software.amazon.awssdk.core.SdkBytes
import software.amazon.awssdk.core.exception.AbortedException
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient
import software.amazon.awssdk.services.bedrockruntime.model.{
  InvokeModelResponse,
  ThrottlingException
}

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
    var abortSecondWorkRead: Option[CountDownLatch] = None
    var workReads = 0
    var interruptReceipt = false
    var commitReceipt = false
    var receiptFailures = 0
    var receiptWrites = 0
    def get(key: TableKey): Option[StoredItem] = synchronized {
      require(!Thread.currentThread().isInterrupted, "interrupted DynamoDB call")
      if key.sort == "embedding-work-v2" then
        workReads += 1
        if workReads == 2 && abortSecondWorkRead.nonEmpty then
          abortSecondWorkRead.get.countDown()
          try Thread.sleep(60000)
          catch
            case e: InterruptedException =>
              Thread.currentThread().interrupt()
              throw AbortedException.create("reservation interrupted", e)
      rows.get(key)
    }
    def putIfAbsent(item: StoredItem): Boolean = synchronized {
      require(!Thread.currentThread().isInterrupted, "interrupted DynamoDB call")
      if item.key.sort.startsWith("embedding#") then receiptWrites += 1
      if receiptFailures > 0 && item.key.sort.startsWith("embedding#") then
        receiptFailures -= 1
        Thread.currentThread().interrupt()
        throw AbortedException.create("receipt unavailable", new InterruptedException())
      if interruptReceipt && item.key.sort.startsWith("embedding#") then
        interruptReceipt = false
        if commitReceipt then rows += item.key -> item
        Thread.currentThread().interrupt()
        throw AbortedException.create("receipt interrupted", new InterruptedException())
      if rows.contains(item.key) then false
      else
        rows += item.key -> item
        true
    }
    def putIfRevision(item: StoredItem, expected: Long): Boolean = synchronized {
      require(!Thread.currentThread().isInterrupted, "interrupted DynamoDB call")
      if failFinish && item.key.sort == "embedding-work-v2" then
        failFinish = false
        throw IllegalStateException("interrupted finishing work")
      if replayFinish && item.key.sort == "embedding-work-v2" then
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
      val current = submitted.flatten.map(vector => vector.key -> vector).toMap.values
      val matches = current.iterator
        .filter(v => filters.forall((field, value) => v.metadata.get(field).contains(value)))
        .map(v => VectorMatch(v.key, Some(0.1f), v.metadata))
        .take(topK)
        .toVector
      VectorQueryResult(matches, Vector.empty)

  private class FakeEmbedder extends Embedder:
    var calls = 0
    var fail = false
    var failureMessage = "model failed"
    var providerAttempts = 1
    var version: String = EmbeddingBatchSuite.this.modelVersion
    var outputs = Vector.empty[Vector[Float]]
    def modelVersion: String = version
    def embed(text: String): Vector[Float] =
      calls += 1
      if fail then throw IllegalStateException(failureMessage)
      if outputs.isEmpty then Vector(1.0f, 0.0f) else outputs(calls - 1)
    override def embedCounted(text: String, onAttempt: () => Unit): Vector[Float] =
      (1 to providerAttempts).foreach(_ => onAttempt())
      embed(text)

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

  test("interrupted second reservation read aborts before vector writes") {
    val (_, objects, _, _, _) = setup()
    val dynamo = new MemoryDynamo
    val entered = new CountDownLatch(1)
    dynamo.abortSecondWorkRead = Some(entered)
    val ledger = new DynamoStore(dynamo)
    val port = new MemoryVectors
    val model = new FakeEmbedder
    val vectors = new VectorStore(port, "vectors", VectorPolicy(2, 4096, 2, 1, 10, 8192, Set.empty))
    val batch = new EmbeddingBatch(
      objects,
      objects,
      ledger,
      vectors,
      model,
      Set("example"),
      BatchLimits(4, 100, 2)
    )
    val second = document.copy(windowStartYear = document.windowStartYear + 1)
    val manifest = EmbeddingManifest(
      document.provenance.runId,
      Vector(EmbeddingJob(document, Map.empty), EmbeddingJob(second, Map.empty))
    )
    @volatile var interrupted = false
    val worker = new Thread(() =>
      try { batch.run(manifest); () }
      catch case _: InterruptedException => interrupted = Thread.currentThread().isInterrupted
    )
    worker.start()
    assert(entered.await(5, TimeUnit.SECONDS))
    worker.interrupt()
    worker.join(5000)
    assert(!worker.isAlive)
    assert(interrupted)
    assertEquals(port.calls, 0)
    val receipt = ledger
      .embeddingAttempt(document.provenance.runId, batch.workIdentity(document, modelVersion), 1)
      .get
    assertEquals(receipt.status, "FAILED")
    assertEquals(receipt.portAttempts, 0)
    assertEquals(
      batch.run(manifest).map(_.status),
      Vector(JobStatus.Published, JobStatus.Published)
    )
  }

  test("pending interruption after successful embedding prevents vector writes") {
    val (_, objects, ledger, port, _) = setup()
    val model = new FakeEmbedder:
      override def embed(text: String): Vector[Float] =
        val result = super.embed(text)
        Thread.currentThread().interrupt()
        result
    val vectors = new VectorStore(port, "vectors", VectorPolicy(2, 4096, 2, 1, 10, 8192, Set.empty))
    val batch = new EmbeddingBatch(
      objects,
      objects,
      ledger,
      vectors,
      model,
      Set("example"),
      BatchLimits(4, 100, 2)
    )
    val manifest =
      EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
    @volatile var interrupted = false
    val worker = new Thread(() =>
      try { batch.run(manifest); () }
      catch case _: InterruptedException => interrupted = Thread.currentThread().isInterrupted
    )
    worker.start()
    worker.join(5000)
    assert(!worker.isAlive)
    assert(interrupted)
    assertEquals(port.calls, 0)
    assertEquals(
      ledger
        .embeddingAttempt(document.provenance.runId, batch.workIdentity(document, modelVersion), 1)
        .get
        .status,
      "FAILED"
    )
  }

  test("interrupted Bedrock backoff records both unwritten reservations for retry") {
    interruptionCase(false)
  }

  test("interrupted failure receipt retains exact outcome before and after commit") {
    for committed <- Vector(false, true) do
      val (_, objects, _, port, _) = setup()
      val dynamo = new MemoryDynamo
      val ledger = new DynamoStore(dynamo)
      val model = new FakeEmbedder:
        override def embed(text: String): Vector[Float] =
          calls += 1
          if calls == 2 then
            dynamo.interruptReceipt = true
            dynamo.commitReceipt = committed
            throw IllegalStateException("specific failure")
          Vector(1.0f, 0.0f)
      val vectors =
        new VectorStore(port, "vectors", VectorPolicy(2, 4096, 2, 1, 10, 8192, Set.empty))
      val batch = new EmbeddingBatch(
        objects,
        objects,
        ledger,
        vectors,
        model,
        Set("example"),
        BatchLimits(4, 100, 2)
      )
      val second = document.copy(windowStartYear = document.windowStartYear + 1)
      val manifest = EmbeddingManifest(
        document.provenance.runId,
        Vector(EmbeddingJob(document, Map.empty), EmbeddingJob(second, Map.empty))
      )
      @volatile var interrupted = false
      val worker = new Thread(() =>
        try { batch.run(manifest); () }
        catch case _: InterruptedException => interrupted = Thread.currentThread().isInterrupted
      )
      worker.start()
      worker.join(5000)
      assert(!worker.isAlive)
      assert(interrupted)
      assertEquals(port.calls, 0)
      val receipt = ledger
        .embeddingAttempt(
          document.provenance.runId,
          batch.workIdentity(second, model.modelVersion),
          1
        )
        .get
      assertEquals(receipt.failure, Some("specific failure"))
      assertEquals(receipt.embeddingAttempts, 1)
      assertEquals(
        batch.run(manifest).map(_.status),
        Vector(JobStatus.Published, JobStatus.Published)
      )
      assertEquals(port.calls, 1)
      assertEquals(
        ledger.embeddingAttempt(
          document.provenance.runId,
          batch.workIdentity(second, model.modelVersion),
          1
        ),
        Some(receipt)
      )
  }

  test("receipt recovery stops after bounded failures and preserves interruption") {
    val (_, objects, _, port, _) = setup()
    val dynamo = new MemoryDynamo
    val ledger = new DynamoStore(dynamo)
    val model = new FakeEmbedder:
      override def embed(text: String): Vector[Float] =
        dynamo.receiptFailures = 10
        throw IllegalStateException("failure")
    val vectors = new VectorStore(port, "vectors", VectorPolicy(2, 4096, 2, 1, 10, 8192, Set.empty))
    val batch = new EmbeddingBatch(
      objects,
      objects,
      ledger,
      vectors,
      model,
      Set("example"),
      BatchLimits(4, 100, 2)
    )
    @volatile var interrupted = false
    val worker = new Thread(() =>
      try {
        batch.run(
          EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
        );
        ()
      } catch case _: InterruptedException => interrupted = Thread.currentThread().isInterrupted
    )
    worker.start()
    worker.join(5000)
    assert(!worker.isAlive)
    assert(interrupted)
    assertEquals(dynamo.receiptWrites, 4)
    assertEquals(port.calls, 0)
    assertEquals(
      batch
        .run(
          EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
        )
        .head
        .status,
      JobStatus.InProgress
    )
  }

  test("repeated interruption cleans every prepared reservation independently") {
    for exhausted <- Vector(false, true) do
      val (_, objects, _, port, _) = setup()
      val dynamo = new MemoryDynamo
      val ledger = new DynamoStore(dynamo)
      val model = new FakeEmbedder:
        override def embed(text: String): Vector[Float] =
          calls += 1
          if calls == 4 then
            if exhausted then dynamo.receiptFailures = 4
            else dynamo.interruptReceipt = true
            Thread.currentThread().interrupt()
          Vector(1.0f, 0.0f)
      val vectors =
        new VectorStore(port, "vectors", VectorPolicy(2, 4096, 2, 1, 10, 8192, Set.empty))
      val batch = new EmbeddingBatch(
        objects,
        objects,
        ledger,
        vectors,
        model,
        Set("example"),
        BatchLimits(4, 100, 2)
      )
      val docs =
        (0 until 4).map(i => document.copy(windowStartYear = document.windowStartYear + i)).toVector
      val manifest =
        EmbeddingManifest(document.provenance.runId, docs.map(EmbeddingJob(_, Map.empty)))
      @volatile var caught: Option[(String, Boolean)] = None
      @volatile var failure: Option[InterruptedException] = None
      val worker = new Thread(() =>
        try { batch.run(manifest); () }
        catch
          case e: InterruptedException =>
            failure = Some(e)
            caught = Some((e.getMessage, Thread.currentThread().isInterrupted))
      )
      worker.start()
      worker.join(5000)
      assert(!worker.isAlive)
      assertEquals(caught, Some(("embedding batch interrupted", true)))
      if exhausted then
        assert(
          failure.get.getSuppressed.exists(
            _.getSuppressed.exists(_.getMessage.contains("recovery exhausted"))
          )
        )
      assertEquals(port.calls, 0)
      val receipts = docs.map(doc =>
        ledger.embeddingAttempt(
          document.provenance.runId,
          batch.workIdentity(doc, model.modelVersion),
          1
        )
      )
      assertEquals(
        receipts.map(_.map(_.failure)),
        if exhausted then
          Vector(
            None,
            Some(Some("embedding interrupted")),
            Some(Some("embedding interrupted")),
            Some(Some("embedding interrupted"))
          )
        else Vector.fill(4)(Some(Some("embedding interrupted")))
      )
      assert(receipts.flatten.forall(r => r.embeddingAttempts == 1 && r.portAttempts == 0))
      val replay = batch.run(manifest).map(_.status)
      assertEquals(
        replay,
        if exhausted then
          Vector(
            JobStatus.InProgress,
            JobStatus.Published,
            JobStatus.Published,
            JobStatus.Published
          )
        else Vector.fill(4)(JobStatus.Published)
      )
      assertEquals(port.submitted.flatten.size, if exhausted then 3 else 4)
  }

  test("SDK abort with interrupt flag records both unwritten reservations for retry") {
    interruptionCase(true)
  }

  test("cancelled embedding remains the primary exception if its receipt is interrupted") {
    for sdkAbort <- Vector(false, true) do
      val (_, objects, _, port, _) = setup()
      val dynamo = new MemoryDynamo
      val ledger = new DynamoStore(dynamo)
      val original = new InterruptedException("original cancellation")
      val model = new FakeEmbedder:
        override def embed(text: String): Vector[Float] =
          calls += 1
          if calls == 2 then
            dynamo.interruptReceipt = true
            if sdkAbort then
              Thread.currentThread().interrupt()
              throw AbortedException.create("original SDK abort", original)
            throw original
          Vector(1.0f, 0.0f)
      val vectors =
        new VectorStore(port, "vectors", VectorPolicy(2, 4096, 2, 1, 10, 8192, Set.empty))
      val batch = new EmbeddingBatch(
        objects,
        objects,
        ledger,
        vectors,
        model,
        Set("example"),
        BatchLimits(4, 100, 2)
      )
      val second = document.copy(windowStartYear = document.windowStartYear + 1)
      val docs = Vector(document, second)
      val manifest =
        EmbeddingManifest(document.provenance.runId, docs.map(EmbeddingJob(_, Map.empty)))
      @volatile var caught: Option[InterruptedException] = None
      @volatile var flag = false
      val worker = new Thread(() =>
        try { batch.run(manifest); () }
        catch
          case e: InterruptedException =>
            caught = Some(e)
            flag = Thread.currentThread().isInterrupted
      )
      worker.start()
      worker.join(5000)
      assert(!worker.isAlive && flag)
      if sdkAbort then assertEquals(caught.get.getCause.getMessage, "original SDK abort")
      else assert(caught.get eq original)
      assert(caught.get.getSuppressed.exists(_.getMessage == "failure receipt interrupted"))
      assertEquals(port.calls, 0)
      docs.foreach { doc =>
        val receipt = ledger
          .embeddingAttempt(
            document.provenance.runId,
            batch.workIdentity(doc, model.modelVersion),
            1
          )
          .get
        assertEquals(receipt.failure, Some("embedding interrupted"))
        assertEquals(receipt.embeddingAttempts, 1)
      }
      assertEquals(
        batch.run(manifest).map(_.status),
        Vector(JobStatus.Published, JobStatus.Published)
      )
      assertEquals(port.submitted.flatten.size, 2)
  }

  private def interruptionCase(sdkAbort: Boolean): Unit = {
    val (_, objects, ledger, port, _) = setup()
    val second = document.copy(windowStartYear = document.windowStartYear + 1)
    val entered = new CountDownLatch(1)
    var calls = 0
    val client = Proxy
      .newProxyInstance(
        classOf[BedrockRuntimeClient].getClassLoader,
        Array(classOf[BedrockRuntimeClient]),
        new InvocationHandler:
          override def invoke(proxy: Object, method: Method, args: Array[Object]): Object =
            if method.getName == "invokeModel" then
              calls += 1
              if calls != 2 then
                val body = ujson.Obj("embedding" -> ujson.Arr.from(Vector.fill(256)(0.5)))
                InvokeModelResponse
                  .builder()
                  .body(SdkBytes.fromUtf8String(ujson.write(body)))
                  .build()
              else if sdkAbort then
                entered.countDown()
                try Thread.sleep(60000)
                catch
                  case e: InterruptedException =>
                    Thread.currentThread().interrupt()
                    throw AbortedException.create("request interrupted", e)
                throw IllegalStateException("expected interruption")
              else throw ThrottlingException.builder().message("throttled").build()
            else throw UnsupportedOperationException(method.getName)
      )
      .asInstanceOf[BedrockRuntimeClient]
    val embedder = new BedrockTitanEmbedder(
      client,
      BedrockEmbeddingConfig(dimensions = 256, maxRequestsPerMinute = 0),
      _ => { entered.countDown(); Thread.sleep(60000) }
    )
    val vectors =
      new VectorStore(port, "vectors", VectorPolicy(2, 4096, 256, 1, 10, 8192, Set.empty))
    val batch = new EmbeddingBatch(
      objects,
      objects,
      ledger,
      vectors,
      embedder,
      Set("example"),
      BatchLimits(4, 100, 2)
    )
    val manifest = EmbeddingManifest(
      document.provenance.runId,
      Vector(EmbeddingJob(document, Map.empty), EmbeddingJob(second, Map.empty))
    )
    @volatile var interrupted = false
    val worker = new Thread(() =>
      try { batch.run(manifest); () }
      catch case _: InterruptedException => interrupted = Thread.currentThread().isInterrupted
    )
    worker.start()
    assert(entered.await(5, TimeUnit.SECONDS))
    worker.interrupt()
    worker.join(5000)
    assert(!worker.isAlive)
    assert(interrupted)
    assertEquals(port.calls, 0)
    for doc <- Vector(document, second) do
      val receipt = ledger
        .embeddingAttempt(doc.provenance.runId, batch.workIdentity(doc, embedder.modelVersion), 1)
        .get
      assertEquals(receipt.status, "FAILED")
      assertEquals(receipt.portAttempts, 0)
      assertEquals(receipt.embeddingAttempts, 1)
    assertEquals(
      batch.run(manifest).map(_.status),
      Vector(JobStatus.Published, JobStatus.Published)
    )
    assertEquals(port.calls, 1)
  }

  test("embedding provider attempts are durable for success and exhausted failure") {
    for failed <- Vector(false, true) do
      val (batch, _, ledger, _, model) = setup()
      model.providerAttempts = 3
      model.fail = failed
      val result = batch
        .run(
          EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
        )
        .head
      assertEquals(result.status, if failed then JobStatus.Failed else JobStatus.Published)
      val receipt = ledger
        .embeddingAttempt(document.provenance.runId, batch.workIdentity(document, modelVersion), 1)
        .get
      assertEquals(receipt.embeddingAttempts, 3)
      assertEquals(receipt.portAttempts, if failed then 0 else 1)
  }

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
    assertEquals(ledger.read(TableKey.artifact(identity, "embedding-work-v2")), None)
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
    assertEquals(ledger.read(TableKey.artifact(logical, "embedding-work-v2")), None)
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
    assertEquals(ledger.read(TableKey.artifact(logical, "embedding-work-v2")), None)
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

  private def manifestWithRows(
      objects: MemoryObjects,
      values: Vector[String],
      runId: String = document.provenance.runId
  ): LoadManifest =
    val base = Wire
      .readValidated[LoadManifest](
        java.nio.file.Files.readString(
          java.nio.file.Path.of("tests/module-unit/core/resources/export-v1/LoadManifest.v1.json")
        )
      )
      .toOption
      .get
    val bytes = values
      .mkString("", "\n", "\n")
      .getBytes(java.nio.charset.StandardCharsets.UTF_8)
      .toVector
    val hash = StoredObject.contentHash(bytes)
    val key = s"manifests/${runId.replace(':', '-')}/shard"
    objects.rows += ("example" -> key) -> StoredObject(
      bytes,
      hash,
      base.sourcePointers
    )
    base.copy(
      runId = runId,
      destination = "S3_VECTORS",
      artifactUri = s"s3://example/$key",
      contentHash = hash,
      recordCount = values.size,
      provenance = base.provenance.copy(runId = runId)
    )

  private val shard = Vector.tabulate(5) { offset =>
    Wire.write(document.copy(windowStartYear = document.windowStartYear + offset))
  }

  test("a worker renews between batches and resumes the verified shard after a lost lease") {
    val (batch, objects, _, vectors, model) = setup()
    val manifest = manifestWithRows(objects, shard)
    var before = Vector.empty[Int]
    def renew(): Unit =
      before :+= model.calls
      if before.size == 2 then throw IllegalStateException("SQS lease renewal failed")

    intercept[IllegalStateException] {
      batch.runLoadManifestBatched(manifest, 16384, 10, () => renew())
    }
    assertEquals(before, Vector(0, 4))
    assertEquals(model.calls, 4)
    val result = batch.runLoadManifestBatched(manifest, 16384, 10, () => before :+= model.calls)
    assertEquals(result.map(_.status), Vector.fill(4)(JobStatus.Skipped) :+ JobStatus.Published)
    assertEquals(before, Vector(0, 4, 4, 4))
    assertEquals(model.calls, 5)
    assertEquals(vectors.submitted.map(_.size), Vector(2, 2, 1))
  }

  test("a later malformed row or duplicate logical job rejects the whole shard before work") {
    val (batch, objects, _, vectors, model) = setup()
    def before(): Unit = fail("must validate every row before renewing or processing")
    val duplicate = document.copy(
      sourceVersion = "another-source-v1",
      documentId = SemanticDocument.stableId(
        document.entityId,
        "another-source-v1",
        document.documentType,
        document.ordinal,
        document.textHash
      )
    )
    val sources = Vector(shard.take(4) :+ Wire.write(duplicate), shard.take(4) :+ "not NDJSON")
    sources.foreach { rows =>
      val manifest = manifestWithRows(objects, rows)
      intercept[IllegalArgumentException](
        batch.runLoadManifestBatched(manifest, 16384, 10, () => before())
      )
    }
    val manifest = manifestWithRows(objects, shard)
    intercept[IllegalArgumentException](
      batch.runLoadManifestBatched(manifest, 16384, 4, () => before())
    )
    assertEquals(model.calls, 0)
    assertEquals(vectors.calls, 0)
  }

  private val secondRun = StableIds.runId(
    "spark-export",
    "sample-v1",
    1,
    IdHash.textHash("config"),
    2,
    Vector("snapshot:dblp:course"),
    Vector(document.provenance.runId),
    Map.empty
  )

  for sharedPointer <- Vector(false, true) do
    test(s"shared semantic document stays searchable and idempotent in each run ($sharedPointer)") {
      val (batch, objects, _, port, model) = setup(filters = Set("runId"))
      val other = document.copy(
        textS3Uri =
          if sharedPointer then document.textS3Uri else "s3://example/profiles/second-run",
        sourcePointers =
          if sharedPointer then document.sourcePointers else Vector("s3://example/inputs/2"),
        provenance = document.provenance.copy(runId = secondRun)
      )
      if !sharedPointer then
        val previous = objects.rows("example" -> "profiles/1")
        objects.rows += ("example" -> "profiles/second-run") -> previous.copy(
          sourceReferences = other.sourcePointers
        )
      val store = VectorStore(port, "vectors", VectorPolicy(2, 4096, 2, 1, 10, 8192, Set("runId")))
      val manifests = Vector(document, other).map { item =>
        manifestWithRows(objects, Vector(Wire.write(item)), item.provenance.runId)
      }
      val results = manifests.map(batch.runLoadManifestBatched(_, 16384, 10, () => ()).head)
      val hits = Vector(document, other).map { item =>
        store
          .query(
            VectorIndex.Researcher,
            Vector(1f, 0f),
            3,
            Map("runId" -> ujson.Str(item.provenance.runId))
          )
          .matches
      }
      assertEquals(hits.map(_.size), Vector(1, 1), clues(sharedPointer))
      assertEquals(results.map(_.status), Vector(JobStatus.Published, JobStatus.Published))
      assertNotEquals(results(0).key, results(1).key)
      assertEquals(hits.map(_.head.key), results.flatMap(_.key))
      assertEquals(
        hits.map(_.head.metadata("sourcePointersHash").str),
        Vector(document, other).map(item =>
          VectorProvenance.sourcePointersHash(item.sourcePointers)
        )
      )
      val replay = manifests.map(batch.runLoadManifestBatched(_, 16384, 10, () => ()).head)
      assertEquals(replay.map(_.status), Vector(JobStatus.Skipped, JobStatus.Skipped))
      assertEquals(replay.map(_.key), results.map(_.key))
      assertEquals(model.calls, 2)
      assertEquals(port.calls, 2)
    }

  for published <- Vector(false, true) do
    test(s"historical receipt applies only to its original run ($published)") {
      val (batch, _, ledger, port, model) = setup()
      val originalRun = document.provenance.runId
      val fields = Vector(
        "vectors",
        "researcher-profile-v1",
        document.documentType.wire,
        document.entityId,
        document.windowStartYear.toString,
        document.windowEndYear.toString,
        "",
        document.textHash,
        modelVersion
      )
      val legacy = "embedding:" + IdHash.digest("scholarchain/embedding-work/v1", fields)
      val key = TableKey.artifact(legacy, "embedding-work-v1")
      val row = StoredItem(
        key,
        ujson.write(ujson.Obj("runId" -> originalRun, "attempt" -> 1, "state" -> "IN_PROGRESS")),
        1L,
        None
      )
      val physicalKey = VectorKey.deriveCurrent(
        document.documentId,
        document.textHash,
        modelVersion,
        document.textS3Uri,
        document.windowStartYear,
        document.windowEndYear
      )
      assertEquals(ledger.create(row), WriteResult.Written)
      assertEquals(
        ledger.claimEmbedding(legacy, document.textHash, modelVersion),
        WriteResult.Written
      )
      val receipt = EmbeddingAttempt(
        originalRun,
        legacy,
        document.textHash,
        modelVersion,
        1,
        if published then "SUCCEEDED" else "UNKNOWN",
        Option.when(!published)("vector response lost"),
        document.sourcePointers,
        storedVectorKey = physicalKey
      )
      assertEquals(ledger.recordEmbeddingAttempt(receipt), WriteResult.Written)
      if published then
        assertEquals(ledger.markEmbeddingPublished(originalRun, legacy, 1), WriteResult.Written)
        val settled = ujson.read(row.payload)
        settled("state") = ujson.Str("SUCCEEDED")
        assertEquals(
          ledger.replace(row.copy(payload = ujson.write(settled), revision = 2L), 1L),
          WriteResult.Written
        )

      def run(doc: SemanticDocument): JobResult =
        batch
          .run(EmbeddingManifest(doc.provenance.runId, Vector(EmbeddingJob(doc, Map.empty))))
          .head

      val replay = run(document)
      assertEquals(replay.status, if published then JobStatus.Skipped else JobStatus.InProgress)
      if published then assertEquals(replay.key, Some(physicalKey))
      assertEquals(model.calls, 0)
      val other = run(document.copy(provenance = document.provenance.copy(runId = secondRun)))
      assertEquals(other.status, JobStatus.Published)
      assertNotEquals(other.key, Some(physicalKey))
      assertEquals(port.submitted.flatten.map(_.metadata("runId").str), Vector(secondRun))
      assertEquals(model.calls, 1)
      assertEquals(ledger.embeddingAttempt(originalRun, legacy, 1), Some(receipt))
    }
