package scholarchain.storage.s3

import munit.FunSuite
import java.nio.file.{Files, Paths}
import scala.collection.immutable.ListMap
import scholarchain.core.model.RunManifest
import scholarchain.core.ids.StableIds
import scholarchain.core.wire.Wire

class ObjectsSuite extends FunSuite:
  test("immutable write is idempotent and rejects conflicting content") {
    val store = new ObjectStore:
      private var objects = Map.empty[String, StoredObject]
      def get(bucket: String, key: String): Option[StoredObject] = objects.get(s"$bucket/$key")
      def putIfAbsent(bucket: String, key: String, value: StoredObject): Boolean =
        val id = s"$bucket/$key"
        if objects.contains(id) then false
        else
          objects += id -> value
          true
    val writer = ImmutableObjects(store)
    val path = ObjectPath("bucket", Zone.Curated, "run-1", "v1", "works.json")
    val input = ObjectInput("hello".getBytes("UTF-8"), Vector("source:record"))
    assertEquals(writer.write(path, input), WriteOutcome.Created)
    assertEquals(writer.write(path, input), WriteOutcome.Unchanged)
    intercept[IllegalStateException](
      writer.write(path, input.copy(bytes = "other".getBytes("UTF-8")))
    )
  }

  test("object keys reject traversal and missing source references") {
    intercept[IllegalArgumentException](ObjectPath("bucket", Zone.Raw, "..", "v1", "a"))
    intercept[IllegalArgumentException](ObjectInput(Array[Byte](1), Vector.empty))
    intercept[IllegalArgumentException](ObjectPath("bucket", Zone.Raw, "run", "v1", "\ud800"))
  }

  test("S3 bytes must match their stored content hash") {
    intercept[ObjectIntegrityException](
      StoredObject.checked(Vector[Byte](1), "sha256:" + "0" * 64, Vector("source"))
    )
  }

  test("invalid UTF-8 in source metadata is rejected") {
    val invalid =
      java.util.Base64.getEncoder.encodeToString(Array[Byte](0x5b, 0x22, 0xc3.toByte, 0x22, 0x5d))
    intercept[ObjectIntegrityException](S3ObjectStore.decodeSources(invalid))
  }

  test("manifest parameter iteration order does not change stored bytes") {
    val fixture = Files.readString(Paths.get("tests/contracts/resources/wire/RunManifest.v1.json"))
    val manifest = Wire.readValidated[RunManifest](fixture).toOption.get
    val store = new ObjectStore:
      private var current: Option[StoredObject] = None
      def get(bucket: String, key: String): Option[StoredObject] = current
      def putIfAbsent(bucket: String, key: String, value: StoredObject): Boolean =
        if current.nonEmpty then false else { current = Some(value); true }
    val writer = ImmutableObjects(store)
    val path = ObjectPath("bucket", Zone.Graph, manifest.runId, "v1", "manifest.json")
    val first = manifest.copy(parameters = ListMap.from(manifest.parameters.toVector.sortBy(_._1)))
    val second =
      manifest.copy(parameters = ListMap.from(manifest.parameters.toVector.sortBy(_._1).reverse))
    assertEquals(writer.writeRunManifest(path, first, Vector("source")), WriteOutcome.Created)
    assertEquals(writer.writeRunManifest(path, second, Vector("source")), WriteOutcome.Unchanged)
  }

  test("manifest input order is canonical") {
    val fixture = Files.readString(Paths.get("tests/contracts/resources/wire/RunManifest.v1.json"))
    val original = Wire.readValidated[RunManifest](fixture).toOption.get
    val snapshots = Vector("snapshot:dblp:2024-06-01", "snapshot:openalex:2024-01-01")
    val inputs = Vector("run:" + "1" * 32, "run:" + "2" * 32)
    val runId = StableIds.runId(
      original.jobName,
      original.codeVersion,
      original.configVersion,
      original.configDigest,
      original.attempt,
      snapshots,
      inputs,
      original.parameters
    )
    val manifest = original.copy(runId = runId, inputSnapshotIds = snapshots, inputRunIds = inputs)
    val store = new ObjectStore:
      private var current: Option[StoredObject] = None
      def get(bucket: String, key: String): Option[StoredObject] = current
      def putIfAbsent(bucket: String, key: String, value: StoredObject): Boolean =
        if current.nonEmpty then false else { current = Some(value); true }
    val writer = ImmutableObjects(store)
    val path = ObjectPath("bucket", Zone.Graph, runId, "v1", "manifest.json")
    assertEquals(writer.writeRunManifest(path, manifest, Vector("source")), WriteOutcome.Created)
    val reversed = manifest.copy(inputSnapshotIds = snapshots.reverse, inputRunIds = inputs.reverse)
    assertEquals(writer.writeRunManifest(path, reversed, Vector("source")), WriteOutcome.Unchanged)
    val duplicates =
      manifest.copy(inputSnapshotIds = snapshots ++ snapshots, inputRunIds = inputs ++ inputs)
    assertEquals(
      writer.writeRunManifest(path, duplicates, Vector("source")),
      WriteOutcome.Unchanged
    )
  }

  test("run manifests are validated and bound to their object key") {
    val fixture = Files.readString(Paths.get("tests/contracts/resources/wire/RunManifest.v1.json"))
    val manifest = Wire.readValidated[RunManifest](fixture).toOption.get
    val store = new ObjectStore:
      def get(bucket: String, key: String): Option[StoredObject] = None
      def putIfAbsent(bucket: String, key: String, value: StoredObject): Boolean = true
    val writer = ImmutableObjects(store)
    val good = ObjectPath("bucket", Zone.Graph, manifest.runId, "v1", "manifest.json")
    assertEquals(
      writer.writeRunManifest(good, manifest, Vector("source:one")),
      WriteOutcome.Created
    )
    val bad = ObjectPath("bucket", Zone.Graph, "other-run", "v1", "manifest.json")
    intercept[IllegalArgumentException](
      writer.writeRunManifest(bad, manifest, Vector("source:one"))
    )
  }
