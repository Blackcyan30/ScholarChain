package scholarchain.hadoop.common

import java.nio.channels.{FileChannel, OverlappingFileLockException}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path as LocalPath, Paths, StandardCopyOption}
import java.nio.file.StandardOpenOption.{CREATE, WRITE}
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import org.apache.hadoop.fs.Path
import scala.collection.immutable.SortedMap
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

/** A bounded stage receipt records the producer's completed artifacts before any consumer runs. */
private[hadoop] object LocalOutputReceipt:
  val Enabled = "scholarchain.bounded.local.output.receipt"
  private val FileName = "_local-output-receipt.json"
  private val Version = 1
  private val MaxReceiptBytes = 1024 * 1024
  private val NoFollow = LinkOption.NOFOLLOW_LINKS
  private val ActiveOutputs = ConcurrentHashMap.newKeySet[LocalPath]()

  def withOutputLock[A](output: LocalPath)(run: => A): A =
    Files.createDirectories(output)
    val root = output.toRealPath()
    def busy(): Nothing = throw new IllegalStateException(
      s"bounded pipeline is already using $root"
    )
    // A second channel closed by this JVM can release its process-wide filesystem lock.
    if !ActiveOutputs.add(root) then busy()
    try
      val channel = FileChannel.open(root.resolve("_local-pipeline.lock"), CREATE, WRITE, NoFollow)
      try
        val lock = try Option(channel.tryLock())
        catch case _: OverlappingFileLockException => None
        val acquired = lock.getOrElse(busy())
        try run
        finally acquired.release()
      finally channel.close()
    finally ActiveOutputs.remove(root)

  def prepare(dir: Path): Boolean =
    val root = Paths.get(dir.toUri)
    Vector(root.getParent.getParent, root.getParent, root).find(Files.isSymbolicLink(_)).foreach {
      path =>
        invalid(root, s"symlinked stage path $path")
    }
    if Files.notExists(root, NoFollow) then true
    else
      val receipt = root.resolve(FileName)
      if !Files.isDirectory(root, NoFollow) || !Files.isRegularFile(receipt, NoFollow) then
        invalid(root, s"missing $FileName (older or interrupted run)")
      val saved = try
        val in = Files.newInputStream(receipt, NoFollow)
        val bytes = try in.readNBytes(MaxReceiptBytes + 1)
        finally in.close()
        require(bytes.length <= MaxReceiptBytes, "receipt exceeds size limit")
        val json = ujson.read(bytes)
        require(json("version").num == Version, "unsupported receipt version")
        require(json("stage").str == stageId(root), "receipt belongs to another stage")
        json("artifacts").obj.iterator.map { (name, value) => name -> value.str }.toMap
      catch case NonFatal(error) => invalid(root, s"invalid $FileName: ${error.getMessage}")
      val actual = inventory(root)
      val changed = (saved.keySet ++ actual.keySet).iterator
        .filter(name => saved.get(name) != actual.get(name))
        .toVector
        .sorted
      if changed.nonEmpty then
        invalid(root, s"checksum or layout mismatch: ${changed.take(8).mkString(", ")}")
      false

  def publish(dir: Path): Unit =
    val root = Paths.get(dir.toUri)
    val artifacts =
      ujson.Obj.from(inventory(root).iterator.map((name, value) => name -> ujson.Str(value)))
    val json = ujson.Obj("version" -> Version, "stage" -> stageId(root), "artifacts" -> artifacts)
    val bytes = (ujson.write(json, indent = 2) + "\n").getBytes(UTF_8)
    if bytes.length > MaxReceiptBytes then invalid(root, s"$FileName exceeds size limit")
    val pending = Files.createTempFile(root, FileName, ".pending")
    try
      Files.write(pending, bytes)
      Files.move(pending, root.resolve(FileName), StandardCopyOption.ATOMIC_MOVE)
    finally Files.deleteIfExists(pending)

  private def stageId(root: LocalPath): String =
    root.subpath(root.getNameCount - 3, root.getNameCount).toString

  private def invalid(root: LocalPath, detail: String): Nothing =
    throw new IllegalStateException(
      s"invalid bounded output receipt for $root: $detail. Use a fresh output base to rerun."
    )

  private def visible(root: LocalPath): Vector[LocalPath] =
    val paths = Files.list(root)
    try
      paths
        .iterator()
        .asScala
        .filterNot { path =>
          val name = path.getFileName.toString
          name.startsWith("_") || name.startsWith(".")
        }
        .toVector
    finally paths.close()

  private def inventory(root: LocalPath): SortedMap[String, String] =
    val buffer = new Array[Byte](65536)
    def digest(file: LocalPath): String =
      if !Files.isRegularFile(file, NoFollow) then
        invalid(root, s"missing or non-regular file $file")
      val hash = MessageDigest.getInstance("SHA-256")
      val in = Files.newInputStream(file, NoFollow)
      try
        var n = in.read(buffer)
        while n != -1 do
          hash.update(buffer, 0, n)
          n = in.read(buffer)
      finally in.close()
      "sha256:" + hash.digest().map(b => f"${b & 0xff}%02x").mkString

    val metadata = Vector(JobSupport.SuccessFile, JobSupport.ManifestFile, JobSupport.CountersFile)
      .map(name => name -> digest(root.resolve(name)))
    val partitions = visible(root).flatMap { partition =>
      if !Files.isDirectory(partition, NoFollow) then
        invalid(root, s"expected a named output directory: $partition")
      val name = partition.getFileName.toString
      val parts = visible(partition).map { part =>
        if !part.getFileName.toString.matches("part-[mr]-[0-9]+\\.gz") then
          invalid(root, s"unexpected visible output: $part")
        s"$name/${part.getFileName}" -> digest(part)
      }
      (s"$name/" -> "directory") +: parts
    }
    SortedMap.from(metadata ++ partitions)
