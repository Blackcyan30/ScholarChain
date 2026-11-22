package scholarchain.hadoop

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.util.zip.GZIPInputStream
import org.apache.hadoop.conf.Configuration
import scala.jdk.CollectionConverters.*

/** Shared helpers of the hadoop unit tests: repository root, LocalJobRunner configuration, reading
  * gzip job output.
  */
object HadoopTestSupport:
  /** The repository root: the nearest parent of the working directory that holds build.sbt. */
  lazy val repoRoot: Path =
    Iterator
      .iterate(Paths.get("").toAbsolutePath)(_.getParent)
      .takeWhile(_ != null)
      .find(p => Files.exists(p.resolve("build.sbt")))
      .get

  lazy val sampleXml: Path = repoRoot.resolve("datasets/samples/dblp/dblp-sample.xml")
  lazy val sampleDtd: Path = repoRoot.resolve("datasets/samples/dblp/dblp-2023-06-28.dtd")

  def localConf(dir: Path): Configuration =
    val conf = new Configuration(false)
    conf.set("mapreduce.framework.name", "local")
    conf.set("fs.defaultFS", "file:///")
    conf.set("mapreduce.cluster.local.dir", dir.resolve("local").toString)
    conf.setInt("mapreduce.local.map.tasks.maximum", 1)
    conf

  def tempDir(prefix: String): Path = Files.createTempDirectory(prefix)

  def gunzip(p: Path): String =
    val in = new GZIPInputStream(Files.newInputStream(p))
    try
      val out = new ByteArrayOutputStream
      in.transferTo(out)
      new String(out.toByteArray, StandardCharsets.UTF_8)
    finally in.close()

  /** All lines of every part file under `dir`, files in name order, as written. */
  def partLines(dir: Path): Vector[String] =
    if !Files.exists(dir) then Vector.empty
    else
      val files = Files
        .list(dir)
        .iterator()
        .asScala
        .filter(_.getFileName.toString.startsWith("part-"))
        .toVector
        .sortBy(_.getFileName.toString)
      files.flatMap(f => gunzip(f).linesIterator.toVector)

  /** The same lines, sorted: the logical content of an output independent of partition layout. */
  def sortedPartLines(dir: Path): Vector[String] = partLines(dir).sorted
