package scholarchain.hadoop.graphoutput

import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.HexFormat
import org.apache.hadoop.fs.{FileStatus, FileSystem, Path}
import scala.collection.immutable.SortedMap
import scala.util.{Try, Using}
import scholarchain.hadoop.common.JobSupport

/** The bounded Hadoop bridge binds completed metadata and part bytes before enabling reuse. */
private[graphoutput] object HadoopStageReceipt:
  type Artifacts = SortedMap[String, String]
  final case class Attestation(artifacts: Artifacts, receiptSha256: String):
    def manifestSha256: String = artifacts(JobSupport.ManifestFile).stripPrefix("sha256:")

  private val ReceiptFile = "_bounded-hadoop-receipt.json"
  private val Version = 1
  private val MaxReceiptBytes = 1024 * 1024

  def verify(fs: FileSystem, root: Path): Attestation =
    val path = new Path(root, ReceiptFile)
    if !fs.exists(path) || !fs.getFileLinkStatus(path).isFile then
      invalid(root, s"missing $ReceiptFile")
    val (saved, sha256) = Try {
      val bytes = Using.resource(fs.open(path))(_.readNBytes(MaxReceiptBytes + 1))
      require(bytes.length <= MaxReceiptBytes, "receipt exceeds size limit")
      val json = ujson.read(bytes)
      require(json("version").num == Version, "unsupported receipt version")
      require(json("stage").str == stageId(root), "receipt belongs to another stage")
      val artifacts = json("artifacts").obj.iterator.map { (name, value) =>
        name -> value.str
      }.toMap
      (artifacts, digestBytes(bytes))
    }.fold(error => invalid(root, s"invalid receipt: ${error.getMessage}"), identity)
    val actual = inventory(fs, root)
    val changed = (saved.keySet ++ actual.keySet).toVector.sorted.filter(name =>
      saved.get(name) != actual.get(name)
    )
    if changed.nonEmpty then
      invalid(root, s"checksum or layout mismatch: ${changed.take(8).mkString(", ")}")
    Attestation(actual, sha256)

  def publish(fs: FileSystem, root: Path): Attestation =
    val artifacts = inventory(fs, root)
    val json = ujson.Obj(
      "version" -> Version,
      "stage" -> stageId(root),
      "artifacts" -> ujson.Obj.from(
        artifacts.iterator.map((name, value) => name -> ujson.Str(value))
      )
    )
    val bytes = (ujson.write(json, indent = 2) + "\n").getBytes(UTF_8)
    if bytes.length > MaxReceiptBytes then invalid(root, "receipt exceeds size limit")
    val pending = new Path(root, ReceiptFile + ".pending")
    try
      Using.resource(fs.create(pending, false))(_.write(bytes))
      if !fs.rename(pending, new Path(root, ReceiptFile)) then
        invalid(root, "could not publish receipt")
    finally if fs.exists(pending) then fs.delete(pending, false)
    Attestation(artifacts, digestBytes(bytes))

  private def digestBytes(bytes: Array[Byte]): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

  private def stageId(root: Path): String =
    s"${root.getParent.getParent.getName}/${root.getParent.getName}/${root.getName}"

  private def invalid(root: Path, detail: String): Nothing =
    throw new IllegalStateException(s"invalid bounded Hadoop receipt for $root: $detail")

  private def visible(fs: FileSystem, root: Path): Vector[FileStatus] =
    fs.listStatus(root).toVector.filterNot { status =>
      val name = status.getPath.getName
      name.startsWith("_") || name.startsWith(".")
    }

  private def inventory(fs: FileSystem, root: Path): Artifacts =
    val buffer = new Array[Byte](64 * 1024)
    def digest(path: Path): String =
      if !fs.getFileLinkStatus(path).isFile then invalid(root, s"invalid artifact $path")
      val hash = MessageDigest.getInstance("SHA-256")
      Using.resource(fs.open(path)) { in =>
        var bytes = in.read(buffer)
        while bytes >= 0 do
          hash.update(buffer, 0, bytes)
          bytes = in.read(buffer)
      }
      "sha256:" + HexFormat.of().formatHex(hash.digest())

    val metadata = Vector(JobSupport.SuccessFile, JobSupport.ManifestFile, JobSupport.CountersFile)
      .map(name => name -> digest(new Path(root, name)))
    val partitions = visible(fs, root).flatMap { status =>
      val path = status.getPath
      if !fs.getFileLinkStatus(path).isDirectory then
        invalid(root, s"expected a named output directory: $path")
      val parts = visible(fs, path).map { part =>
        val file = part.getPath
        if !file.getName.matches("part-[mr]-[0-9]+\\.gz") then
          invalid(root, s"unexpected visible output: $file")
        s"${path.getName}/${file.getName}" -> digest(file)
      }
      (s"${path.getName}/" -> "directory") +: parts
    }
    SortedMap.from(metadata ++ partitions)
