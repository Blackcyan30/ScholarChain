package scholarchain.storage.dynamodb

import java.lang.reflect.{InvocationHandler, Method, Proxy}

import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.{
  GetItemRequest,
  GetItemResponse,
  PutItemRequest,
  PutItemResponse
}

class DynamoStoreSuite extends munit.FunSuite:
  test("conditional writes distinguish replay, conflict, and versioned updates") {
    val port = new MemoryPort
    val store = new DynamoStore(port)
    val key = TableKey.runLedger("run-1", "attempt-1")
    val first = StoredItem(key, "payload-a", 1, None)
    assertEquals(store.create(first), WriteResult.Written)
    assertEquals(store.create(first), WriteResult.Replayed)
    assertEquals(store.create(first.copy(payload = "payload-b")), WriteResult.Conflict)
    assertEquals(
      store.replace(first.copy(payload = "payload-b", revision = 2), 1),
      WriteResult.Written
    )
    assertEquals(
      store.replace(first.copy(payload = "payload-c", revision = 2), 1),
      WriteResult.Conflict
    )
    assertEquals(store.read(key).map(_.payload), Some("payload-b"))
  }

  test("TTL belongs only to disposable query sessions") {
    val store = new DynamoStore(new MemoryPort)
    intercept[IllegalArgumentException] {
      store.create(StoredItem(TableKey.artifact("a", "v"), "x", 1, Some(42)))
    }
    assertEquals(
      store.create(StoredItem(TableKey.querySession("q", "v"), "x", 1, Some(42))),
      WriteResult.Written
    )
  }

  test("embedding attempts preserve hash and model and expose retry history") {
    val store = new DynamoStore(new MemoryPort)
    val entry = EmbeddingAttempt(
      "run",
      "vector",
      "sha256:" + "a" * 64,
      "model-v1",
      2,
      "FAILED",
      Some("timeout"),
      Vector("s3://inputs/source")
    )
    store.claimEmbedding("vector", entry.textHash, entry.modelVersion)
    assertEquals(store.recordEmbeddingAttempt(entry), WriteResult.Written)
    assertEquals(store.recordEmbeddingAttempt(entry), WriteResult.Replayed)
    assertEquals(
      store.recordEmbeddingAttempt(entry.copy(textHash = "sha256:" + "b" * 64)),
      WriteResult.Conflict
    )
    assertEquals(store.embeddingAttempt("run", "vector", 2), Some(entry))
    val existing = store.read(TableKey.runLedger("run", "embedding#dmVjdG9y#2")).get
    intercept[IllegalArgumentException] {
      store.replace(existing.copy(payload = "changed", revision = 2), 1)
    }
  }

  test("legacy attempts without embedding retry counts decode and replay") {
    val port = new MemoryPort
    val store = new DynamoStore(port)
    val entry = EmbeddingAttempt(
      "run",
      "vector",
      "sha256:" + "a" * 64,
      "model-v1",
      1,
      "FAILED",
      Some("timeout"),
      Vector("s3://source/item")
    )
    store.claimEmbedding("vector", entry.textHash, entry.modelVersion)
    val key = TableKey.runLedger("run", "embedding#dmVjdG9y#1")
    val json = ujson.read(scholarchain.core.wire.StrictJson.write(entry)).obj
    json.remove("embeddingAttempts")
    port.force(StoredItem(key, ujson.write(ujson.Obj.from(json)), 1, None))
    assertEquals(store.embeddingAttempt("run", "vector", 1), Some(entry))
    assertEquals(store.recordEmbeddingAttempt(entry), WriteResult.Replayed)
    assertEquals(
      store.recordEmbeddingAttempt(entry.copy(embeddingAttempts = 1)),
      WriteResult.Conflict
    )
  }

  test("attempts and publication stay bound to their immutable identity") {
    val store = new DynamoStore(new MemoryPort)
    val hash = "sha256:" + "a" * 64
    val entry = EmbeddingAttempt(
      "run",
      "vector",
      hash,
      "model",
      1,
      "SUCCEEDED",
      None,
      Vector("s3://source/item")
    )
    assertEquals(store.recordEmbeddingAttempt(entry), WriteResult.Conflict)
    assertEquals(store.claimEmbedding("vector", hash, "model"), WriteResult.Written)
    assertEquals(
      store.recordEmbeddingAttempt(entry.copy(textHash = "sha256:" + "b" * 64)),
      WriteResult.Conflict
    )
    assertEquals(store.recordEmbeddingAttempt(entry), WriteResult.Written)
    assertEquals(store.recordEmbeddingAttempt(entry), WriteResult.Replayed)
    assertEquals(store.markEmbeddingPublished("run", "vector", 1), WriteResult.Written)
    assertEquals(store.publishedEmbedding("vector"), Some(entry))
    assertEquals(store.markEmbeddingPublished("run", "vector", 1), WriteResult.Replayed)
    val concurrent = entry.copy(runId = "run-2")
    assertEquals(store.recordEmbeddingAttempt(concurrent), WriteResult.Written)
    assertEquals(store.markEmbeddingPublished("run-2", "vector", 1), WriteResult.Replayed)
  }

  test("unknown results cannot be marked published") {
    val store = new DynamoStore(new MemoryPort)
    val hash = "sha256:" + "a" * 64
    store.claimEmbedding("vector", hash, "model")
    val entry = EmbeddingAttempt(
      "run",
      "vector",
      hash,
      "model",
      1,
      "UNKNOWN",
      Some("timeout"),
      Vector("s3://source/item")
    )
    assertEquals(store.recordEmbeddingAttempt(entry), WriteResult.Written)
    assertEquals(store.markEmbeddingPublished("run", "vector", 1), WriteResult.Conflict)
    assertEquals(store.publishedEmbedding("vector"), None)
  }

  test("reserved entries and malformed ledger rows never become success") {
    val port = new MemoryPort
    val store = new DynamoStore(port)
    val hash = "sha256:" + "a" * 64
    store.claimEmbedding("vector", hash, "model")
    val key = TableKey.runLedger("run", "embedding#dmVjdG9y#1")
    intercept[IllegalArgumentException](store.create(StoredItem(key, "bad", 1, None)))
    port.force(StoredItem(key, "bad", 1, None))
    intercept[IllegalStateException](store.embeddingAttempt("run", "vector", 1))
    intercept[IllegalStateException](store.markEmbeddingPublished("run", "vector", 1))
    val marker = TableKey.artifact("vector", "embedding-published")
    port.force(StoredItem(marker, "bad", 1, None))
    intercept[IllegalStateException](store.publishedEmbedding("vector"))
  }

  test("embedding identity detects changed text and model across runs") {
    val store = new DynamoStore(new MemoryPort)
    val hash = "sha256:" + "a" * 64
    assertEquals(store.claimEmbedding("vector", hash, "model-v1"), WriteResult.Written)
    assertEquals(store.claimEmbedding("vector", hash, "model-v1"), WriteResult.Replayed)
    assertEquals(store.claimEmbedding("vector", hash, "model-v2"), WriteResult.Conflict)
    assertEquals(
      store.claimEmbedding("vector", "sha256:" + "b" * 64, "model-v1"),
      WriteResult.Conflict
    )
  }

  test("AWS adapter constructs conditional writes and strongly consistent reads") {
    var put: Option[PutItemRequest] = None
    var get: Option[GetItemRequest] = None
    val handler = new InvocationHandler:
      def invoke(proxy: Object, method: Method, args: Array[Object]): Object =
        method.getName match
          case "putItem" =>
            put = Some(args(0).asInstanceOf[PutItemRequest])
            PutItemResponse.builder().build()
          case "getItem" =>
            get = Some(args(0).asInstanceOf[GetItemRequest])
            GetItemResponse.builder().build()
          case _ => throw new UnsupportedOperationException(method.getName)
    val client = Proxy
      .newProxyInstance(getClass.getClassLoader, Array(classOf[DynamoDbClient]), handler)
      .asInstanceOf[DynamoDbClient]
    val port = new AwsDynamoPort(client, Table.values.map(t => t -> t.toString).toMap)
    val key = TableKey.runLedger("run", "entry")
    assert(port.putIfAbsent(StoredItem(key, "payload", 1, None)))
    assertEquals(put.get.conditionExpression(), "attribute_not_exists(#pk)")
    assert(port.putIfRevision(StoredItem(key, "updated", 2, None), 1))
    assertEquals(put.get.expressionAttributeValues().get(":expected").n(), "1")
    assertEquals(port.get(key), None)
    assertEquals(get.get.consistentRead(), java.lang.Boolean.TRUE)
  }

  test("five table key constructors separate components") {
    val keys = Vector(
      TableKey.runLedger("a", "b"),
      TableKey.entityLink("a", "b"),
      TableKey.querySession("a", "b"),
      TableKey.evidenceBundle("a", "b"),
      TableKey.artifact("a", "b")
    )
    assertEquals(keys.map(_.table).distinct.size, 5)
    intercept[IllegalArgumentException](TableKey.runLedger("", "b"))
  }

  private class MemoryPort extends DynamoPort:
    private var entries = Map.empty[TableKey, StoredItem]
    def force(item: StoredItem): Unit = entries += item.key -> item
    def get(key: TableKey): Option[StoredItem] = entries.get(key)
    def putIfAbsent(item: StoredItem): Boolean =
      if entries.contains(item.key) then false
      else
        entries += item.key -> item
        true
    def putIfRevision(item: StoredItem, expected: Long): Boolean =
      if entries.get(item.key).exists(_.revision == expected) then
        entries += item.key -> item
        true
      else false
