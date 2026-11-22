package scholarchain.contracts

import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.HexFormat

import scala.collection.mutable

import scholarchain.contracts.ContractSupport.decoded
import scholarchain.core.model.RunManifest
import scholarchain.core.wire.Wire
import scholarchain.storage.dynamodb.*
import scholarchain.storage.s3.*

class StorageReplayContractSuite extends munit.FunSuite {
  private class FakeObjectStore extends ObjectStore {
    private val objects = mutable.Map.empty[(String, String), StoredObject]

    override def get(bucket: String, key: String): Option[StoredObject] =
      objects.get((bucket, key))

    override def putIfAbsent(bucket: String, key: String, value: StoredObject): Boolean = {
      val address = (bucket, key)
      if (objects.contains(address)) false
      else {
        objects(address) = value
        true
      }
    }
  }

  test("ordinary S3 round-trips a normalized manifest, digest and provenance on replay") {
    val manifest = decoded[RunManifest]("RunManifest")
    val path = ObjectPath("test-storage-bucket", Zone.Reports, manifest.runId, "v1", "run.json")
    val source = Vector("s3://test-storage-bucket/raw/dblp/2024-06-01.xml")
    val objects = new FakeObjectStore
    val writer = ImmutableObjects(objects)

    assertEquals(writer.writeRunManifest(path, manifest, source), WriteOutcome.Created)
    val first = objects.get(path.bucket, path.key).getOrElse(fail("no stored manifest"))
    val bytes = first.bytes.toArray
    val digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
    assertEquals(first.hash, s"sha256:$digest")
    assertEquals(first.sourceReferences, source)
    assertEquals(Wire.readValidated[RunManifest](String(bytes, UTF_8)), Right(manifest))

    val repeated =
      manifest.copy(inputSnapshotIds = manifest.inputSnapshotIds ++ manifest.inputSnapshotIds)
    assertEquals(writer.writeRunManifest(path, repeated, source), WriteOutcome.Unchanged)
    intercept[Exception] {
      writer.writeRunManifest(path, manifest, Vector("s3://test-storage-bucket/raw/other.xml"))
    }
    assertEquals(objects.get(path.bucket, path.key), Some(first))
  }

  test("ordinary S3 rejects a manifest assigned to a different run and invalid key segments") {
    val manifest = decoded[RunManifest]("RunManifest")
    val otherRun = "run:" + "0" * 32
    val path = ObjectPath("test-storage-bucket", Zone.Reports, otherRun, "v1", "run.json")
    val objects = new FakeObjectStore

    intercept[IllegalArgumentException] {
      ImmutableObjects(objects).writeRunManifest(
        path,
        manifest,
        Vector("s3://test-storage-bucket/raw/dblp")
      )
    }
    assertEquals(objects.get(path.bucket, path.key), None)
    Vector("manifest\u001f.json", "manifest" + 0xd800.toChar + ".json").foreach { name =>
      intercept[IllegalArgumentException] {
        ObjectPath(path.bucket, Zone.Reports, otherRun, "v1", name)
      }
    }
  }

  private class FakeDynamo extends DynamoPort {
    private val rows = mutable.Map.empty[TableKey, StoredItem]

    override def get(key: TableKey): Option[StoredItem] = rows.get(key)

    override def putIfAbsent(item: StoredItem): Boolean = {
      if (rows.contains(item.key)) false
      else {
        rows(item.key) = item
        true
      }
    }

    override def putIfRevision(item: StoredItem, expected: Long): Boolean = {
      if (!rows.get(item.key).exists(_.revision == expected)) false
      else {
        rows(item.key) = item
        true
      }
    }
  }

  test(
    "DynamoDB conditional writes distinguish identical replay, stale revision and changed intent"
  ) {
    val port = new FakeDynamo
    val store = DynamoStore(port)
    val key = TableKey.querySession("query:test", "state")
    val pending = StoredItem(key, "pending", 1, Some(2000000000L))
    val ready = pending.copy(payload = "ready", revision = 2)

    assertEquals(store.create(pending), WriteResult.Written)
    assertEquals(store.create(pending), WriteResult.Replayed)
    assertEquals(store.create(pending.copy(expiresAt = Some(2000000001L))), WriteResult.Conflict)
    assertEquals(store.replace(ready, 1), WriteResult.Written)
    assertEquals(store.replace(ready, 1), WriteResult.Replayed)
    assertEquals(store.replace(ready.copy(payload = "failed"), 1), WriteResult.Conflict)
    val later = ready.copy(payload = "served", revision = 3)
    assertEquals(store.replace(later, 2), WriteResult.Written)
    assertEquals(store.replace(ready, 1), WriteResult.Conflict)
    assertEquals(port.get(key), Some(later))
  }
}
