package scholarchain.spark

import java.io.OutputStream
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import scala.jdk.CollectionConverters.*

import munit.FunSuite
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{
  FSDataInputStream,
  FSDataOutputStream,
  FSInputStream,
  FileStatus,
  FileSystem,
  Path
}
import org.apache.hadoop.fs.permission.FsPermission
import org.apache.hadoop.util.Progressable

/** Content of a synthetic object: generated on read, never materialized. */
private final case class Synthetic(length: Long, seed: Int)

private object Synthetic:
  /** Fills `buffer` with the deterministic bytes of the object starting at `position`. */
  def fill(seed: Int, position: Long, buffer: Array[Byte], offset: Int, size: Int): Unit =
    var i = 0
    while i < size do
      buffer(offset + i) = ((position + i) * 31 + seed).toByte
      i += 1

  def sha256(item: Synthetic): String =
    val digest = MessageDigest.getInstance("SHA-256")
    val chunk = new Array[Byte](8192)
    var position = 0L
    while position < item.length do
      val size = math.min(chunk.length.toLong, item.length - position).toInt
      fill(item.seed, position, chunk, 0, size)
      digest.update(chunk, 0, size)
      position += size
    HexFormat.of().formatHex(digest.digest())

/** An in-memory filesystem whose big objects are generated streams and whose sink discards. */
private object GeneratedStore:
  val objects = new ConcurrentHashMap[String, Either[Array[Byte], Synthetic]]()
  val written = new ConcurrentHashMap[String, AtomicLong]()

  /** Status lengths reported below the stream length, to model growth after listing. */
  val understated = new ConcurrentHashMap[String, Long]()
  val largestRead = new AtomicLong(0)
  val largestWrite = new AtomicLong(0)

  def reset(): Unit =
    objects.clear()
    written.clear()
    understated.clear()
    largestRead.set(0)
    largestWrite.set(0)

  def recordMax(target: AtomicLong, value: Long): Unit =
    var seen = target.get()
    while value > seen && !target.compareAndSet(seen, value) do seen = target.get()

final class GeneratedFileSystem extends FileSystem:
  private var base: URI = scala.compiletime.uninitialized
  private var cwd: Path = new Path("/")

  override def initialize(name: URI, conf: Configuration): Unit =
    super.initialize(name, conf)
    base = URI.create(s"${name.getScheme}://${name.getAuthority}")

  override def getUri: URI = base
  override def getWorkingDirectory: Path = cwd
  override def setWorkingDirectory(dir: Path): Unit = cwd = dir

  private def key(path: Path): String = path.toUri.getPath.stripSuffix("/")

  private def length(entry: Either[Array[Byte], Synthetic]): Long =
    entry.fold(_.length.toLong, _.length)

  private def reported(name: String, entry: Either[Array[Byte], Synthetic]): Long =
    Option(GeneratedStore.understated.get(name)).map(_.longValue).getOrElse(length(entry))

  private def hasChildren(path: Path): Boolean =
    val prefix = key(path) + "/"
    GeneratedStore.objects.keySet().asScala.exists(_.startsWith(prefix))

  override def getFileStatus(path: Path): FileStatus =
    Option(GeneratedStore.objects.get(key(path))) match
      case Some(entry) =>
        new FileStatus(reported(key(path), entry), false, 1, 1L << 20, 0L, path)
      case None if hasChildren(path) => new FileStatus(0L, true, 1, 0L, 0L, path)
      case None                      => throw new java.io.FileNotFoundException(path.toString)

  override def listStatus(path: Path): Array[FileStatus] =
    val prefix = key(path) + "/"
    GeneratedStore.objects
      .entrySet()
      .asScala
      .filter(_.getKey.startsWith(prefix))
      .filterNot(_.getKey.drop(prefix.length).contains("/"))
      .toArray
      .sortBy(_.getKey)
      .map(e => getFileStatus(new Path(base.toString + e.getKey)))

  override def open(path: Path, bufferSize: Int): FSDataInputStream =
    val name = key(path)
    val entry = Option(GeneratedStore.objects.get(name))
      .getOrElse(throw new java.io.FileNotFoundException(path.toString))
    new FSDataInputStream(new FSInputStream:
      private var position = 0L
      override def seek(to: Long): Unit = position = to
      override def getPos: Long = position
      override def seekToNewSource(target: Long): Boolean = false
      override def read(): Int =
        val one = new Array[Byte](1)
        if read(one, 0, 1) == -1 then -1 else one(0) & 0xff
      override def read(buffer: Array[Byte], offset: Int, size: Int): Int =
        GeneratedStore.recordMax(GeneratedStore.largestRead, size.toLong)
        val total = length(entry)
        if size == 0 then 0
        else if position >= total then -1
        else
          val count = math.min(size.toLong, total - position).toInt
          entry match
            case Left(bytes)      => System.arraycopy(bytes, position.toInt, buffer, offset, count)
            case Right(synthetic) => Synthetic.fill(synthetic.seed, position, buffer, offset, count)
          position += count
          count)

  override def create(
      path: Path,
      permission: FsPermission,
      overwrite: Boolean,
      bufferSize: Int,
      replication: Short,
      blockSize: Long,
      progress: Progressable
  ): FSDataOutputStream =
    val counter = new AtomicLong(0)
    GeneratedStore.written.put(key(path), counter)
    new FSDataOutputStream(
      new OutputStream:
        override def write(b: Int): Unit = counter.incrementAndGet()
        override def write(b: Array[Byte], off: Int, len: Int): Unit =
          GeneratedStore.recordMax(GeneratedStore.largestWrite, len.toLong)
          counter.addAndGet(len.toLong)
      ,
      null
    )

  override def append(path: Path, bufferSize: Int, progress: Progressable): FSDataOutputStream =
    throw new UnsupportedOperationException("append")
  override def rename(src: Path, dst: Path): Boolean = throw new UnsupportedOperationException
  override def delete(path: Path, recursive: Boolean): Boolean = false
  override def mkdirs(path: Path, permission: FsPermission): Boolean = true

final class CloudInputStagingSuite extends FunSuite:
  private val Mib = 1024L * 1024L

  private def conf(): Configuration =
    val result = new Configuration(false)
    for scheme <- Seq("s3", "genstage") do
      result.set(s"fs.$scheme.impl", classOf[GeneratedFileSystem].getName)
      result.setBoolean(s"fs.$scheme.impl.disable.cache", true)
    result

  private def hex(bytes: Array[Byte]): String = HexFormat.of().formatHex(bytes)
  private def sha(bytes: Array[Byte]): String = hex(
    MessageDigest.getInstance("SHA-256").digest(bytes)
  )

  private val Source = "s3://gen-bucket/pipeline-work/run-x/hadoop/j09"
  private val Inventory = "s3://gen-bucket/pipeline-work/run-x/hadoop/j09/_input-inventory.json"

  /** Registers a J09 directory with generated `works` parts and returns the inventory pin. */
  private def register(parts: Vector[Synthetic], extraRows: Vector[ujson.Value] = Vector.empty) =
    GeneratedStore.reset()
    val manifest = """{"manifest":true}""".getBytes(UTF_8)
    def put(name: String, entry: Either[Array[Byte], Synthetic]): Unit =
      GeneratedStore.objects.put(s"/pipeline-work/run-x/hadoop/j09/$name", entry)
    put("_run-manifest.json", Left(manifest))
    put("_SUCCESS", Left(Array.emptyByteArray))
    val rows = Vector(
      ujson.Obj("path" -> "_run-manifest.json", "sha256" -> sha(manifest)),
      ujson.Obj("path" -> "_SUCCESS", "sha256" -> sha(Array.emptyByteArray))
    ) ++ parts.zipWithIndex.map { (part, index) =>
      val name = f"works/part-$index%05d"
      put(name, Right(part))
      ujson.Obj("path" -> name, "sha256" -> Synthetic.sha256(part))
    } ++ extraRows
    val document = ujson
      .write(
        ujson.Obj("schemaVersion" -> 1, "j09" -> ujson.Arr.from(rows), "decisions" -> ujson.Arr())
      )
      .getBytes(UTF_8)
    GeneratedStore.objects.put(
      "/pipeline-work/run-x/hadoop/j09/_input-inventory.json",
      Left(document)
    )
    (sha(manifest), sha(document))

  private def stage(
      manifest: String,
      inventory: String,
      limits: CloudInputStaging.Limits = CloudInputStaging.Limits.Default
  ) = CloudInputStaging.stage(
    conf(),
    new Path("genstage://stage/inputs"),
    Source,
    Vector.empty,
    manifest,
    Inventory,
    inventory,
    limits
  )

  test("the default bounds are 2 GiB and 8192 objects and stay the ceiling") {
    assertEquals(CloudInputStaging.Limits.Default.maxBytes, 2048L * Mib)
    assertEquals(CloudInputStaging.Limits.Default.maxObjects, 8192)
    Vector((0L, 1), (-1L, 1), (2048L * Mib + 1L, 1), (Mib, 0), (Mib, 8193)).foreach {
      (bytes, objects) =>
        val error = intercept[IllegalArgumentException](
          CloudInputStaging.Limits(maxBytes = bytes, maxObjects = objects)
        )
        assert(error.getMessage.contains("cloud input"), error.getMessage)
    }
    CloudInputStaging.Limits(maxBytes = 2048L * Mib, maxObjects = 8192)
  }

  test("staging streams more than the old 64 MiB cap through a bounded buffer") {
    val parts = Vector(Synthetic(40 * Mib, 1), Synthetic(40 * Mib, 2), Synthetic(41 * Mib, 3))
    val (manifest, inventory) = register(parts)
    val inputs = stage(manifest, inventory)
    assertEquals(inputs.j09, new Path("genstage://stage/inputs/j09"))
    parts.zipWithIndex.foreach { (part, index) =>
      val target = f"/inputs/j09/works/part-$index%05d"
      assertEquals(GeneratedStore.written.get(target).get(), part.length)
    }
    // No read or write ever asked for more than one buffer, so no whole object was held.
    assert(GeneratedStore.largestRead.get() <= Mib, GeneratedStore.largestRead.get().toString)
    assert(GeneratedStore.largestWrite.get() <= Mib, GeneratedStore.largestWrite.get().toString)
  }

  test("a run over the stated byte bound is refused with a clear reject") {
    val parts = Vector(Synthetic(3 * Mib, 1), Synthetic(3 * Mib, 2))
    val (manifest, inventory) = register(parts)
    val error = intercept[IllegalArgumentException](
      stage(manifest, inventory, CloudInputStaging.Limits(maxBytes = 4 * Mib, maxObjects = 100))
    )
    assert(error.getMessage.contains("cloud input exceeds byte limit"), error.getMessage)
    assert(error.getMessage.contains(s"${4 * Mib}"), error.getMessage)
    // The listed sizes are summed first, so nothing is copied before the reject.
    assertEquals(GeneratedStore.written.size, 0)
    stage(manifest, inventory, CloudInputStaging.Limits(maxBytes = 7 * Mib, maxObjects = 100))
    assertEquals(GeneratedStore.written.size, 4)
  }

  test("a part that grows after the upfront sum is still stopped during the copy") {
    val parts = Vector(Synthetic(Mib, 1))
    val (manifest, inventory) = register(parts)
    val grown = Synthetic(Mib, 1)
    // The status length lies low, as for a file appended between listing and read.
    GeneratedStore.objects.put(
      "/pipeline-work/run-x/hadoop/j09/works/part-00000",
      Right(grown)
    )
    GeneratedStore.understated.put("/pipeline-work/run-x/hadoop/j09/works/part-00000", 16L)
    val error = intercept[IllegalArgumentException](
      stage(manifest, inventory, CloudInputStaging.Limits(maxBytes = Mib / 2, maxObjects = 100))
    )
    assert(error.getMessage.contains("cloud input exceeds byte limit"), error.getMessage)
  }

  test("a run over the stated object bound is refused with a clear reject") {
    val (manifest, inventory) = register(Vector(Synthetic(10, 1), Synthetic(10, 2)))
    // 2 metadata objects plus 2 works parts make 4 objects.
    val error = intercept[IllegalArgumentException](
      stage(manifest, inventory, CloudInputStaging.Limits(maxBytes = Mib, maxObjects = 3))
    )
    assert(error.getMessage.contains("too many cloud input objects"), error.getMessage)
    stage(manifest, inventory, CloudInputStaging.Limits(maxBytes = Mib, maxObjects = 4))
  }

  test("thousands of objects fit the default object bound and the inventory cap") {
    val parts = Vector.tabulate(5000)(i => Synthetic(16, i))
    val (manifest, inventory) = register(parts)
    stage(manifest, inventory)
    assertEquals(GeneratedStore.written.size, 5002)
  }

  test("a changed generated object still fails its inventory SHA-256") {
    val parts = Vector(Synthetic(2 * Mib, 1))
    val (manifest, inventory) = register(parts)
    GeneratedStore.objects.put(
      "/pipeline-work/run-x/hadoop/j09/works/part-00000",
      Right(Synthetic(2 * Mib, 9))
    )
    val error = intercept[IllegalArgumentException](stage(manifest, inventory))
    assert(error.getMessage.contains("cloud input SHA-256 mismatch"), error.getMessage)
  }
