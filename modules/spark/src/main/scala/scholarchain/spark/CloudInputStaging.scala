package scholarchain.spark

import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.HexFormat
import scala.util.Using

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path

private[spark] final case class StagedDecision(artifact: DecisionArtifact, path: Path)

private[spark] object CloudInputStaging:
  private val MinimumInventoryBytes = 512 * 1024
  private val InventoryBytesPerObject = 512L
  private val Manifest = "_run-manifest.json"
  private val Success = "_SUCCESS"
  private val Required = Set(Manifest, Success)

  /** Run-configured staging bounds; the defaults are also the hard ceilings. */
  final case class Limits(maxBytes: Long, maxObjects: Int):
    require(
      maxBytes >= 1L && maxBytes <= Limits.CeilingBytes,
      s"cloud input byte bound must be 1-${Limits.CeilingBytes}, got $maxBytes"
    )
    require(
      maxObjects >= 1 && maxObjects <= Limits.CeilingObjects,
      s"cloud input object bound must be 1-${Limits.CeilingObjects}, got $maxObjects"
    )

    /** The inventory lists at most `maxObjects` rows, each a path or URI plus a digest. */
    def maxInventoryBytes: Int =
      math.max(MinimumInventoryBytes.toLong, maxObjects * InventoryBytesPerObject).toInt

  object Limits:
    val CeilingBytes: Long = 2L * 1024L * 1024L * 1024L
    val CeilingObjects: Int = 8192
    val Default: Limits = Limits(CeilingBytes, CeilingObjects)

  final case class Inputs(j09: Path, decisions: Vector[StagedDecision])

  def stage(
      conf: Configuration,
      destination: Path,
      j09: String,
      decisionPaths: Vector[String],
      manifestSha256: String,
      inventoryUri: String,
      inventorySha256: String,
      limits: Limits = Limits.Default
  ): Inputs =
    val source = concrete(j09, directory = true)
    val inventory = concrete(inventoryUri)
    val inventoryLimit = limits.maxInventoryBytes
    val bytes = Using.resource(inventory.getFileSystem(conf).open(inventory)) { stream =>
      stream.readNBytes(inventoryLimit + 1)
    }
    require(bytes.length <= inventoryLimit, "oversized cloud input inventory")
    require(
      hex(MessageDigest.getInstance("SHA-256").digest(bytes)) == inventorySha256,
      "cloud input inventory SHA-256 mismatch"
    )
    val document =
      fields(ujson.read(String(bytes, UTF_8)), Set("schemaVersion", "j09", "decisions"))
    require(document("schemaVersion").num == 1, "unknown cloud input inventory schema version")
    val j09Rows = document("j09").arr
    val decisionRows = document("decisions").arr
    require(
      j09Rows.size + decisionRows.size <= limits.maxObjects,
      s"too many cloud input objects: ${j09Rows.size + decisionRows.size} listed, " +
        s"limit ${limits.maxObjects}"
    )
    val parts = rows(j09Rows.iterator, "path")
    val decisions = rows(decisionRows.iterator, "uri")
    require(Required.subsetOf(parts.keySet), "cloud input inventory lacks J09 metadata")
    require(parts(Manifest) == manifestSha256, "J09 manifest SHA-256 mismatch with inventory")
    require(
      decisions.keySet == decisionPaths.toSet,
      "cloud input inventory decisions differ from --decisions"
    )
    val stages = parts.keysIterator.filterNot(Required).toSet
    require(
      stages.forall { name =>
        val components = name.split("/", -1)
        components.length == 2 && SparkInputs.ConsumedPartitions.contains(components(0)) &&
        components(1).matches("part-[a-zA-Z0-9._-]+")
      },
      "invalid J09 part path in cloud input inventory"
    )
    require(stages.exists(_.startsWith("works/")), "cloud input inventory lacks a J09 works part")
    verifyParts(conf, source, stages)

    val stageJ09 = new Path(destination, "j09")
    val stageDecisions = new Path(destination, "decisions")
    val selected = decisions.toVector.sortBy(_._1).zipWithIndex.map { case ((uri, hash), index) =>
      val original = concrete(uri)
      val staged = new Path(new Path(stageDecisions, s"$index"), original.getName)
      (original, StagedDecision(DecisionArtifact(uri, s"sha256:$hash"), staged), hash)
    }
    val inputCopies = parts.toVector.sortBy(_._1).map { (name, hash) =>
      (new Path(source, name), new Path(stageJ09, name), hash)
    } ++ selected.map((source, decision, hash) => (source, decision.path, hash))
    require(
      inputCopies.map(_._1.toUri.normalize()).distinct.size == inputCopies.size,
      "duplicate cloud input object across J09 and decisions"
    )
    // Sum the listed sizes first so an oversized run is refused before any byte is copied.
    checkListedSize(conf, inputCopies.map(_._1), limits.maxBytes)
    val destinationFs = destination.getFileSystem(conf)
    require(destinationFs.mkdirs(new Path(stageJ09, "works")), "cannot initialize staged J09")
    var remaining = limits.maxBytes
    inputCopies.foreach { (from, to, hash) =>
      remaining -= copyBounded(conf, from, to, hash, remaining, limits.maxBytes)
    }
    Inputs(stageJ09, selected.map(_._2))

  private def rows(entries: Iterator[ujson.Value], pathKey: String): Map[String, String] =
    val pairs = entries.map { entry =>
      val row = fields(entry, Set(pathKey, "sha256"))
      val hash = row("sha256").str
      require(hash.matches("[0-9a-f]{64}"), "invalid cloud input inventory SHA-256")
      row(pathKey).str -> hash
    }.toVector
    val index = pairs.toMap
    require(index.size == pairs.size, s"duplicate $pathKey in cloud input inventory")
    index

  private def fields(value: ujson.Value, expected: Set[String]): ujson.Obj =
    value match
      case obj: ujson.Obj if obj.obj.keySet == expected => obj
      case _ => throw IllegalArgumentException("unexpected cloud input inventory fields")

  private def concrete(value: String, directory: Boolean = false): Path =
    val uri = URI.create(value)
    val path = Option(uri.getPath).getOrElse("")
    val s3 = uri.getScheme == "s3" && Option(uri.getAuthority).exists(_.matches("[a-z0-9.-]+"))
    val file = uri.getScheme == "file" && uri.getAuthority == null
    val trimmed = if directory then path.stripSuffix("/") else path
    require(
      (s3 || file) && uri.getRawPath == path && trimmed.matches("/[a-zA-Z0-9._/=+-]+") &&
        uri.getQuery == null && uri.getFragment == null &&
        trimmed.drop(1).split("/", -1).forall(p => p.nonEmpty && p != "." && p != ".."),
      s"invalid concrete cloud input URI $value"
    )
    new Path(uri)

  private def verifyParts(conf: Configuration, source: Path, expected: Set[String]): Unit =
    val fs = source.getFileSystem(conf)
    var unmatched = expected
    SparkInputs.ConsumedPartitions.foreach { partition =>
      val path = new Path(source, partition)
      if fs.exists(path) then
        val files = fs.listStatusIterator(path)
        while files.hasNext do
          val observed = files.next()
          val name = observed.getPath.getName
          if name.startsWith("part-") then
            val relative = s"$partition/$name"
            require(observed.isFile && unmatched(relative), s"unlisted J09 part $relative")
            unmatched -= relative
    }
    require(unmatched.isEmpty, "cloud input inventory lists missing J09 parts")

  /** Rejects when the listed lengths together pass the bound; the copy check stays a backstop. */
  private def checkListedSize(conf: Configuration, sources: Vector[Path], total: Long): Unit =
    var remaining = total
    sources.foreach { source =>
      val status = source.getFileSystem(conf).getFileStatus(source)
      require(
        status.isFile && status.getLen <= remaining,
        s"cloud input exceeds byte limit at $source: total limit $total bytes"
      )
      remaining -= status.getLen
    }

  private def copyBounded(
      conf: Configuration,
      source: Path,
      target: Path,
      expected: String,
      limit: Long,
      total: Long
  ): Long =
    def exceeded = s"cloud input exceeds byte limit at $source: total limit $total bytes"
    val sourceFs = source.getFileSystem(conf)
    val targetFs = target.getFileSystem(conf)
    val status = sourceFs.getFileStatus(source)
    require(status.isFile && status.getLen <= limit, exceeded)
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = new Array[Byte](64 * 1024)
    var count = 0L
    Using.resources(sourceFs.open(source), targetFs.create(target, false)) { (in, out) =>
      def next(): Int = in.read(buffer, 0, math.min(buffer.length.toLong, limit - count + 1).toInt)
      var size = next()
      while size != -1 do
        require(size <= limit - count, exceeded)
        out.write(buffer, 0, size)
        digest.update(buffer, 0, size)
        count += size
        size = next()
    }
    require(hex(digest.digest()) == expected, s"cloud input SHA-256 mismatch at $source")
    count

  private def hex(bytes: Array[Byte]): String = HexFormat.of().formatHex(bytes)
