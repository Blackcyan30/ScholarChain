package scholarchain.spark

import java.io.{BufferedReader, BufferedWriter, InputStreamReader, OutputStream, OutputStreamWriter}
import java.nio.charset.StandardCharsets.UTF_8
import java.security.{DigestInputStream, MessageDigest}
import java.util.HexFormat
import scala.util.Using

import org.apache.hadoop.fs.{FileSystem, Path}

private[spark] object CloudExportPublication:
  private val Index = "_publication-index.ndjson"
  private val Success = "_SUCCESS"

  def writeText(fs: FileSystem, path: Path, text: String): Unit =
    Using.resource(fs.create(path, false))(_.write(text.getBytes(UTF_8)))

  def readText(fs: FileSystem, path: Path): String =
    Using.resource(fs.open(path))(stream => String(stream.readAllBytes(), UTF_8))

  /** Copy and read back each payload without collecting data or a file inventory in memory. */
  def publish(
      stagingFs: FileSystem,
      stage: Path,
      outputFs: FileSystem,
      output: Path,
      required: Set[String]
  ): Unit =
    require(!outputFs.exists(output), s"cloud output already exists at $output")
    require(
      required.forall(name => stagingFs.getFileStatus(new Path(stage, name)).isFile),
      "missing required staged export metadata"
    )
    val stagePrefix = stagingFs.makeQualified(stage).toUri.getPath.stripSuffix("/") + "/"
    val inputIndex = new Path(stage, Index)
    val files = stagingFs.listFiles(stage, true)
    Using.resource(
      new BufferedWriter(new OutputStreamWriter(stagingFs.create(inputIndex, false), UTF_8))
    ) { index =>
      def copyFile(source: Path, name: String): Unit =
        val hash = copyVerified(stagingFs, source, outputFs, child(output, name))
        index.write(ujson.write(ujson.Obj("path" -> name, "sha256" -> hash)))
        index.newLine()
      while files.hasNext do
        val source = files.next().getPath
        val fullPath = source.toUri.getPath
        require(fullPath.startsWith(stagePrefix), s"invalid staged export path $source")
        val name = fullPath.stripPrefix(stagePrefix)
        if name != Index && name != Success && !required(name) then copyFile(source, name)
      required.toVector.sorted.foreach(name => copyFile(new Path(stage, name), name))
    }
    val publishedHash = copyVerified(stagingFs, inputIndex, outputFs, new Path(output, Index))
    writeText(outputFs, new Path(output, Success), s"sha256:$publishedHash\n")

  /** A prior run is reusable only when the marker binds a complete and intact inventory. */
  def verify(fs: FileSystem, output: Path, required: Set[String]): Unit =
    val marker = new Path(output, Success)
    val index = new Path(output, Index)
    require(fs.exists(marker) && fs.exists(index), s"incomplete cloud export at $output")
    require(fs.getFileStatus(marker).getLen == 72L, s"invalid cloud export marker at $output")
    require(
      readText(fs, marker) == s"sha256:${sha256(fs, index)}\n",
      s"cloud export index checksum mismatch at $output"
    )
    var missing = required
    Using.resource(new BufferedReader(new InputStreamReader(fs.open(index), UTF_8))) { reader =>
      Iterator.continually(reader.readLine()).takeWhile(_ != null).foreach { line =>
        val entry = ujson.read(line)
        val name = entry("path").str
        val hash = entry("sha256").str
        val path = child(output, name)
        require(
          fs.exists(path) && sha256(fs, path) == hash,
          s"cloud export file missing or checksum mismatch at $path"
        )
        missing -= name
      }
    }
    require(missing.isEmpty, s"incomplete cloud export metadata at $output")

  private def child(root: Path, name: String): Path =
    val parts = name.split("/", -1)
    require(
      name.matches("[a-zA-Z0-9_./=-]+") && parts.forall(p => p.nonEmpty && p != "." && p != ".."),
      s"invalid relative export path $name"
    )
    new Path(root, name)

  private def copyVerified(
      sourceFs: FileSystem,
      source: Path,
      targetFs: FileSystem,
      target: Path
  ): String =
    val hash = Using.resource(targetFs.create(target, false)) { stream =>
      sha256(sourceFs, source, stream)
    }
    require(sha256(targetFs, target) == hash, s"cloud export checksum mismatch at $target")
    hash

  private def sha256(
      fs: FileSystem,
      file: Path,
      target: OutputStream = OutputStream.nullOutputStream()
  ): String =
    val digest = MessageDigest.getInstance("SHA-256")
    Using.resource(new DigestInputStream(fs.open(file), digest))(_.transferTo(target))
    HexFormat.of().formatHex(digest.digest())
