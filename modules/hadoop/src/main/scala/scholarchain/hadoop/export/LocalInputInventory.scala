package scholarchain.hadoop.graphoutput

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path as LocalPath, Paths}
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import org.apache.hadoop.fs.Path

/** The bounded driver's literal, nonrecursive local Hadoop input selection. */
private[graphoutput] object LocalInputInventory:
  final case class Selection(root: LocalPath, files: Vector[LocalPath]):
    def path: Path = new Path(root.toUri)

  def checkedPath(path: Path): LocalPath =
    val uri = path.toUri
    require(
      uri.getScheme == "file" && uri.getAuthority == null,
      s"expected a local file path: $path"
    )
    require(
      !uri.getPath.exists(ch => "*?[]{}\\,;".contains(ch)),
      s"P04-B9: glob or path separator characters in local input unsupported: $path"
    )
    val local = Paths.get(uri)
    Iterator.iterate(local)(_.getParent).takeWhile(_ != null).foreach { entry =>
      require(!Files.isSymbolicLink(entry), s"P04-B9: symlinked local input unsupported: $entry")
    }
    local

  def hidden(file: LocalPath): Boolean =
    val name = file.getFileName.toString
    name.startsWith("_") || name.startsWith(".")

  def select(path: Path): Selection =
    val root = checkedPath(path)
    require(root.getFileName != null && !hidden(root), s"hidden local input unsupported: $root")
    require(Files.exists(root), s"missing input: $root")
    val files = if Files.isDirectory(root) then
      val stream = Files.list(root)
      try stream.iterator().asScala.filterNot(hidden).toVector.sortBy(_.toString)
      finally stream.close()
    else Vector(root)
    files.foreach { file =>
      checkedPath(new Path(file.toUri))
      require(
        Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS),
        s"expected a regular local input file: $file"
      )
    }
    Selection(root, files)

  def requireDisjoint(selections: Vector[Selection]): Unit =
    val seen = mutable.HashMap.empty[AnyRef, LocalPath]
    selections.flatMap(_.files).foreach { file =>
      val attrs =
        Files.readAttributes(file, classOf[BasicFileAttributes], LinkOption.NOFOLLOW_LINKS)
      val identity = Option(attrs.fileKey()).getOrElse(file.toRealPath())
      seen.put(identity, file).foreach { earlier =>
        throw new IllegalArgumentException(s"overlapping local inputs: $earlier and $file")
      }
    }

  def fingerprint(selections: Vector[Selection], locatedFrom: Int = Int.MaxValue): String =
    requireDisjoint(selections)
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = new Array[Byte](65536)
    selections.zipWithIndex.foreach { (selection, index) =>
      selection.files.foreach { file =>
        val location = if index >= locatedFrom || file == selection.root then file.toString
        else selection.root.relativize(file).toString
        val label = s"$index:${location.length}:$location:${Files.size(file)}\n"
        digest.update(label.getBytes(UTF_8))
        val in = Files.newInputStream(file)
        try
          var n = in.read(buffer)
          while n != -1 do
            digest.update(buffer, 0, n)
            n = in.read(buffer)
        finally in.close()
      }
    }
    "sha256:" + digest.digest().map(b => f"${b & 0xff}%02x").mkString
