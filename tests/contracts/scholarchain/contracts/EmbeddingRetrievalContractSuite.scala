package scholarchain.contracts

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8

import scala.collection.mutable

import scholarchain.contracts.ContractSupport.{decoded, textHashOf}
import scholarchain.core.model.*
import scholarchain.core.wire.Wire
import scholarchain.rag.semantic.*
import scholarchain.storage.dynamodb.*
import scholarchain.storage.embeddings.*
import scholarchain.storage.s3.*
import scholarchain.storage.vectors.*

import ujson.Value

class EmbeddingRetrievalContractSuite extends munit.FunSuite {
  private val work = decoded[WorkRecord]("WorkRecord")
  private val runId = work.provenance.runId
  private val textBucket = "phase-eight-text"
  private val index = VectorIndex.Paper
  private val model = EmbeddingModelVersion("contract-model", "v2", 2)
  private val oldModel = EmbeddingModelVersion("contract-model", "v1", 2)
  private val sources = Vector(s"s3://$textBucket/curated/paper.json")
  private val wrongSources = Vector(s"s3://$textBucket/curated/unrelated.json")
  private val text = "Graph mining by José Müller 🧪"
  private val otherText = "Protein folding"
  private val query = Vector(1.0f, 0.0f)

  private class MemoryObjects extends ObjectStore with BoundedTextReader {
    val entries = scala.collection.concurrent.TrieMap.empty[(String, String), StoredObject]

    def get(bucket: String, key: String): Option[StoredObject] = entries.get(bucket -> key)

    def get(bucket: String, key: String, maxBytes: Int): Option[StoredObject] =
      get(bucket, key).filter(_.bytes.size <= maxBytes)

    def putIfAbsent(bucket: String, key: String, value: StoredObject): Boolean =
      entries.putIfAbsent(bucket -> key, value).isEmpty
  }

  private class MemoryLedger extends DynamoPort {
    private val rows = scala.collection.concurrent.TrieMap.empty[TableKey, StoredItem]

    def get(key: TableKey): Option[StoredItem] = rows.get(key)

    def putIfAbsent(item: StoredItem): Boolean = rows.putIfAbsent(item.key, item).isEmpty

    def putIfRevision(item: StoredItem, expected: Long): Boolean = {
      val matches = rows.get(item.key).exists(_.revision == expected)
      if (matches) rows(item.key) = item
      matches
    }
  }

  private class MemoryVectors extends VectorPort {
    val entries = mutable.Map.empty[String, StoredVector]
    var submissions = 0
    var rejectBeforeWrite = false
    var loseAcknowledgment = false

    def createBucket(name: String): Unit = fail("fixture already has a vector bucket")

    def createIndex(bucket: String, index: VectorIndex, dimension: Int, distance: String): Unit =
      fail("fixture already has a paper index")

    def put(bucket: String, requestedIndex: VectorIndex, vectors: Vector[StoredVector]): Unit = {
      assertEquals(requestedIndex, index)
      submissions += 1
      if (rejectBeforeWrite) throw new RejectedVectorWrite("fixture index unavailable")
      vectors.foreach(value => entries(value.key) = value)
      if (loseAcknowledgment) throw new IOException("fixture acknowledgment lost")
    }

    def query(
        bucket: String,
        requestedIndex: VectorIndex,
        vector: Vector[Float],
        topK: Int,
        filters: Map[String, Value]
    ): VectorQueryResult = {
      assertEquals(requestedIndex, index)
      val matches = entries.valuesIterator
        .filter(stored =>
          filters.forall((key, expected) => stored.metadata.get(key).contains(expected))
        )
        .map { stored =>
          val distance = stored.values.zip(vector).map((a, b) => math.abs(a - b)).sum
          VectorMatch(stored.key, Some(distance), stored.metadata)
        }
        .toVector
        .sortBy(hit => (hit.distance, hit.key))
        .take(topK)
      VectorQueryResult(matches, Vector.empty)
    }
  }

  private class Harness {
    val objects = new MemoryObjects
    val ledger = DynamoStore(new MemoryLedger)
    val port = new MemoryVectors
    val calls = mutable.ArrayBuffer.empty[(String, String)]
    val policy =
      VectorPolicy(3, 2048, 2, 2, 3, 8192, Set("embeddingModel", "vectorSchemaVersion", "runId"))
    val store = VectorStore(port, "phase-eight-vectors", policy)
    val paperPath = ObjectPath(textBucket, Zone.Reports, runId, "v1", "graph-mining.txt")
    val retrieval = SemanticRetrieval(
      store,
      objects,
      TextScope(textBucket, s"${Zone.Reports.prefix.stripSuffix("/")}/"),
      ContextLimits(2048, 256, 4)
    )

    def worker(version: EmbeddingModelVersion = model): EmbeddingBatch = {
      val embedder = new Embedder {
        val modelVersion = version.wire

        def embed(normalizedText: String): Vector[Float] = {
          calls += ((modelVersion, normalizedText))
          normalizedText match {
            case `text` if version == model => Vector(0.75f, 0.25f)
            case `text`                     => query
            case `otherText`                => Vector(0.0f, 1.0f)
            case unexpected                 => fail(s"unexpected embedding input: $unexpected")
          }
        }
      }
      EmbeddingBatch(
        objects,
        objects,
        ledger,
        store,
        embedder,
        Set(textBucket),
        BatchLimits(4, 2048, 2)
      )
    }

    def paper(path: ObjectPath, value: String = text, ordinal: Int = 0): SemanticDocument = {
      val documentType = DocumentType.PaperAbstract
      val hash = textHashOf(value)
      val id =
        SemanticDocument.stableId(work.workId, "fixture-v1", documentType, Some(ordinal), hash)
      SemanticDocument(
        id,
        documentType,
        work.workId,
        "fixture-v1",
        Some(ordinal),
        2019,
        2019,
        hash,
        s"s3://${path.bucket}/${path.key}",
        sources,
        work.provenance
      )
    }

    def artifact(ndjson: String, count: Long, refs: Vector[String] = sources): LoadManifest = {
      val path = ObjectPath(textBucket, Zone.Reports, runId, "v1", "documents.ndjson")
      val bytes = ndjson.getBytes(UTF_8)
      assertEquals(
        ImmutableObjects(objects).write(path, ObjectInput(bytes, refs)),
        WriteOutcome.Created
      )
      val stored = objects.get(path.bucket, path.key).getOrElse(fail("missing NDJSON object"))
      LoadManifest(
        runId,
        "S3_VECTORS",
        s"s3://${path.bucket}/${path.key}",
        stored.hash,
        count,
        sources,
        work.provenance
      )
    }

    def receipt(document: SemanticDocument, vectorKey: String, attempt: Int): EmbeddingAttempt =
      Vector(vectorKey, worker().workIdentity(document, model.wire))
        .flatMap(key => ledger.embeddingAttempt(runId, key, attempt))
        .headOption
        .getOrElse(fail(s"missing ledger receipt for attempt $attempt"))

    def context(): Value = ujson.read(retrieval.retrieve(index, query, 1, Map.empty, model).toJson)
  }

  test(
    "versioned NDJSON publishes immutable NFC text and retrieves the expected current neighbor"
  ) {
    val env = new Harness
    val batch = env.worker()
    val paper = env.paper(env.paperPath)
    val otherPath = env.paperPath.copy(name = "protein-folding.txt")
    val other = env.paper(otherPath, otherText, 1)
    assertEquals(
      batch.storeText(paper, env.paperPath, "Graph mining by Jose\u0301 Müller 🧪"),
      WriteOutcome.Created
    )
    assertEquals(batch.storeText(paper, env.paperPath, text), WriteOutcome.Unchanged)
    assertEquals(batch.storeText(other, otherPath, otherText), WriteOutcome.Created)
    val manifest = env.artifact(Vector(paper, other).map(Wire.write(_)).mkString("\n") + "\n", 2)

    val published = batch.runLoadManifest(manifest, 8192)
    assertEquals(published.map(_.status), Vector(JobStatus.Published, JobStatus.Published))
    val key = published.head.key.getOrElse(fail("missing published key"))
    val current = env.port.entries(key)
    assertEquals(env.calls.toVector, Vector(model.wire -> text, model.wire -> otherText))
    val replay = batch.runLoadManifest(manifest, 8192)
    assertEquals(replay.map(_.status), Vector(JobStatus.Skipped, JobStatus.Skipped))
    assertEquals(replay.map(_.key), published.map(_.key))
    assertEquals(env.calls.size, 2)
    assertEquals(env.port.submissions, 1)

    val stale = env.worker(oldModel).runLoadManifest(manifest, 8192)
    assertEquals(stale.map(_.status), Vector(JobStatus.Published, JobStatus.Published))
    assert(stale.map(_.key).toSet.intersect(published.map(_.key).toSet).isEmpty)
    val legacyKey = VectorKey.derive(paper.documentId, paper.textHash, model.wire, paper.textS3Uri)
    val legacyMetadata = current.metadata - "vectorSchemaVersion" - "sourcePointersHash"
    env.port.entries(legacyKey) = StoredVector(legacyKey, query, legacyMetadata)
    assertEquals(
      env.store.query(index, query, 3, Map.empty).matches.take(2).map(_.key).toSet,
      Set(legacyKey, stale.head.key.getOrElse(fail("missing stale key")))
    )

    val context = env.context()
    assertEquals(context("evidenceScope").str, "SEMANTIC_CONTEXT")
    assertEquals(context("embeddingModel").str, model.wire)
    assertEquals(context("passages").arr.size, 1)
    val passage = context("passages")(0)
    assertEquals(passage("vectorKey").str, key)
    assertEquals(passage("entityId").str, work.workId)
    assertEquals(passage("textS3Uri").str, paper.textS3Uri)
    assertEquals(passage("textHash").str, textHashOf(text))
    assertEquals(passage("sourcePointersHash").str, VectorProvenance.sourcePointersHash(sources))
    assertEquals(passage("sourcePointers").arr.map(_.str).toVector, sources)
    assertEquals(passage("runId").str, runId)
    assertEquals(passage("source").str, work.source.wire)
    assertEquals(passage("excerpt").str, text)
    assert(!ujson.write(ujson.Obj.from(current.metadata)).contains(text))

    val address = env.paperPath.bucket -> env.paperPath.key
    val authoritative = env.objects.entries(address)
    env.objects.entries(address) = authoritative.copy(sourceReferences = wrongSources)
    val corrupted = env.context()
    assert(corrupted("passages").arr.isEmpty)
    assertEquals(corrupted("excludedHitCount").num, 1.0)
  }

  test("run-bound publication retains both vectors for the same immutable document") {
    val env = new Harness
    val batch = env.worker()
    val original = env.paper(env.paperPath)
    val otherRun = "run:520eca9b1e154fad8900bc68708b312f"
    val later = original.copy(provenance = original.provenance.copy(runId = otherRun))
    assertEquals(batch.storeText(original, env.paperPath, text), WriteOutcome.Created)

    val manifests = Vector(original, later).map { document =>
      EmbeddingManifest(document.provenance.runId, Vector(EmbeddingJob(document, Map.empty)))
    }
    val firstPublications = manifests.map(manifest => batch.run(manifest).head)
    assertEquals(firstPublications.map(_.status), Vector.fill(2)(JobStatus.Published))
    val keys = firstPublications.map(_.key.getOrElse(fail("missing publication key")))
    assertEquals(keys.distinct.size, 2)

    val replays = manifests.map(manifest => batch.run(manifest).head)
    assertEquals(replays.map(_.status), Vector.fill(2)(JobStatus.Skipped))
    assertEquals(replays.map(_.key), firstPublications.map(_.key))
    assertEquals(env.port.submissions, 2)
    manifests.zip(keys).foreach { (manifest, key) =>
      val filter = Map("runId" -> ujson.Str(manifest.runId))
      val hits = env.store.query(index, query, 3, filter).matches
      assertEquals(hits.map(_.key), Vector(key))
      assertEquals(hits.head.metadata("runId"), ujson.Str(manifest.runId))
    }

    val historicalKey = VectorKey.deriveCurrent(
      original.documentId,
      original.textHash,
      model.wire,
      original.textS3Uri,
      original.windowStartYear,
      original.windowEndYear
    )
    assert(!keys.contains(historicalKey))
    val current = env.port.entries(keys.head)
    env.port.entries(historicalKey) = current.copy(key = historicalKey)
    val schema2 = Map("vectorSchemaVersion" -> ujson.Str("2"))
    assertEquals(
      env.store.query(index, query, 3, schema2).matches.map(_.key).toSet,
      keys.toSet + historicalKey
    )
  }

  test("a truncated NDJSON manifest cannot publish an earlier valid row") {
    val env = new Harness
    val batch = env.worker()
    val paper = env.paper(env.paperPath)
    batch.storeText(paper, env.paperPath, text)
    val manifest = env.artifact(Wire.write(paper) + "\n{\"recordType\":", 2)

    intercept[IllegalArgumentException](batch.runLoadManifest(manifest, 8192))
    assert(env.calls.isEmpty)
    assertEquals(env.port.submissions, 0)
  }

  test("ingestion refuses manifest and text source reference substitutions") {
    val env = new Harness
    val batch = env.worker()
    val paper = env.paper(env.paperPath)
    val manifest = env.artifact(Wire.write(paper) + "\n", 1, wrongSources)
    ImmutableObjects(env.objects)
      .write(env.paperPath, ObjectInput(text.getBytes(UTF_8), wrongSources))

    intercept[IllegalArgumentException](batch.runLoadManifest(manifest, 8192))
    val direct = batch.run(EmbeddingManifest(runId, Vector(EmbeddingJob(paper, Map.empty))))
    assertEquals(direct.map(_.status), Vector(JobStatus.Failed))
    assert(env.calls.isEmpty)
    assertEquals(env.port.submissions, 0)
  }

  test("the ledger permits bounded retry after rejection and quarantines a lost acknowledgment") {
    val env = new Harness
    val batch = env.worker()
    val paper = env.paper(env.paperPath)
    batch.storeText(paper, env.paperPath, text)
    val manifest = env.artifact(Wire.write(paper) + "\n", 1)

    env.port.rejectBeforeWrite = true
    val rejected = batch.runLoadManifest(manifest, 8192).head
    assertEquals(rejected.status, JobStatus.Failed)
    val key = rejected.key.getOrElse(fail("missing rejected key"))
    assertEquals(env.receipt(paper, key, 1).status, "FAILED")
    assertEquals(env.receipt(paper, key, 1).portAttempts, 1)
    assert(env.port.entries.isEmpty)

    env.port.rejectBeforeWrite = false
    env.port.loseAcknowledgment = true
    val unknown = batch.runLoadManifest(manifest, 8192).head
    assertEquals(unknown.status, JobStatus.Unknown)
    assertEquals(unknown.key, Some(key))
    val receipt = env.receipt(paper, key, 2)
    assertEquals(receipt.status, "UNKNOWN")
    assertEquals(receipt.portAttempts, 1)
    assertEquals(receipt.textHash, paper.textHash)
    assertEquals(receipt.modelVersion, model.wire)
    assertEquals(receipt.sourcePointers, sources)
    assert(receipt.failure.exists(_.nonEmpty))
    assertEquals(env.port.entries.keySet.toSet, Set(key))

    env.port.loseAcknowledgment = false
    assertEquals(batch.runLoadManifest(manifest, 8192).map(_.status), Vector(JobStatus.InProgress))
    assertEquals(env.port.submissions, 2)
    assertEquals(env.calls.size, 2)
    assertEquals(env.receipt(paper, key, 2), receipt)
    assertEquals(env.ledger.publishedEmbedding(receipt.vectorKey), None)
  }

  test(
    "P08-B1/P08-B2: bounded Phase 15 ingestion with the approved profile and real adapter".ignore
  ) {
    fail("See tests/integration/vector-ingestion-phase15.md for the Phase 15 prerequisites")
  }
}
