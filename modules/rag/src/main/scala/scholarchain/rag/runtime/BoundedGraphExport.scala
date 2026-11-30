package scholarchain.rag.runtime

import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.{CodingErrorAction, StandardCharsets}
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat

import scholarchain.core.ids.IdHash
import scholarchain.core.model.{LoadManifest, RunManifest}
import scholarchain.core.validation.Validator
import scholarchain.core.wire.{RecordCodec, Wire}
import software.amazon.awssdk.awscore.AwsRequestOverrideConfiguration
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.GetObjectRequest

/** Reads the producer's committed inventory and only the replay shards selected by the runtime.
  * This is startup work for a bounded release. Nothing discovered through a query is opened.
  */
private[runtime] final class BoundedGraphExport(
    client: S3Client,
    scope: GraphScope,
    manifestUri: String,
    manifestSha256: String,
    byteBudget: Long = BoundedGraphExport.MaxExportBytes,
    maxIndexEntries: Int = BoundedGraphExport.MaxIndexEntries,
    rowBudget: Long = BoundedGraphExport.MaxReplayRows
):
  import BoundedGraphExport.*

  private val address = URI.create(manifestUri)
  private val bucket = address.getHost
  private val key = Option(address.getRawPath).getOrElse("").stripPrefix("/")
  check(
    address.getScheme == "s3" && bucket != null && bucket.matches(
      "[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]"
    ) &&
      address.getRawAuthority == bucket && address.getRawQuery == null &&
      address.getRawFragment == null && validPath(key) && key.endsWith(s"/$Manifest"),
    "invalid graph export manifest URI"
  )
  private val prefix = key.stripSuffix(Manifest)
  private val root = s"s3://$bucket/$prefix"
  private val deadline = System.nanoTime() + LoadDeadline.toNanos
  private var bytesLeft: Long = byteBudget
  private var rowsLeft = rowBudget
  private var filesLeft = 2000

  private val index: Map[String, String] =
    val marker = text(read("_SUCCESS", 72))
    val digest = marker.stripSuffix("\n")
    check(
      marker.length == 72 && IdHash.TextHashPattern.matches(digest),
      "invalid graph export marker"
    )
    val contents = read("_publication-index.ndjson", bytesLeft)
    check(hash(contents) == digest, "graph export index checksum mismatch")
    val entries = lines(contents)
      .take(maxIndexEntries + 1)
      .map { line =>
        val entry = json(line).obj
        check(entry.keySet == Set("path", "sha256"), "invalid graph export index entry")
        val path = entry("path").str
        val checksum = s"sha256:${entry("sha256").str}"
        check(
          validPath(path) && IdHash.TextHashPattern.matches(checksum),
          "invalid graph export index entry"
        )
        path -> checksum
      }
      .toVector
    val indexed = entries.toMap
    check(
      entries.size <= maxIndexEntries && entries.size == indexed.size,
      "invalid graph export inventory size or duplicate paths"
    )
    indexed

  private val manifests: Map[String, LoadManifest] =
    val bytes = read(Manifest, bytesLeft)
    check(
      index.get(Manifest).contains(manifestSha256) && hash(bytes) == manifestSha256,
      "graph export manifest checksum mismatch"
    )
    val entries = lines(bytes)
      .take(maxIndexEntries + 1)
      .map { line =>
        val record = decode[LoadManifest](json(line))
        val path = record.artifactUri.stripPrefix(root)
        check(
          record.runId == scope.runId && record.artifactUri.startsWith(root) &&
            validPath(path.stripSuffix("/")),
          "graph export manifest contains a foreign run or artifact"
        )
        path -> record
      }
      .toVector
    val byPath = entries.toMap
    check(
      entries.size <= maxIndexEntries && entries.size == byPath.size,
      "invalid graph load manifest inventory size or duplicate paths"
    )
    byPath

  def verifySnapshot(snapshotId: String): Unit =
    val checksum = index.getOrElse(
      RunManifestFile,
      throw new InvalidExport("graph export run manifest is not indexed")
    )
    val bytes = read(RunManifestFile, MaxRunManifestBytes)
    check(hash(bytes) == checksum, "graph export run manifest checksum mismatch")
    val run = decode[RunManifest](ujson.read(text(bytes)))
    check(run.runId == scope.runId, "graph export run manifest identifies a different run")
    check(
      run.inputSnapshotIds.contains(snapshotId),
      "configured snapshot is not an input of the graph export"
    )
    check(
      run.parameters.get("windowStartYear").contains(scope.window.start.toString) &&
        run.parameters.get("windowEndYear").contains(scope.window.end.toString),
      "graph export run manifest window differs from the approved view"
    )

  def records[A](directory: String, destination: String)(
      decodeRow: (ujson.Value, String) => A
  ): Option[Vector[A]] =
    val directoryPrefix = s"$directory/"
    def shard(path: String): Boolean = path.startsWith(s"${directoryPrefix}part-")
    val indexedFiles = index.keySet.filter(shard)
    val listedFiles = manifests.keySet.filter(shard)
    check(indexedFiles == listedFiles, "graph export replay is missing indexed shards")
    check(listedFiles.size <= filesLeft, "graph export replay exceeds its artifact limit")
    filesLeft -= listedFiles.size
    Option.when(listedFiles.nonEmpty) {
      listedFiles.toVector.sorted.flatMap { path =>
        val entry = manifests(path)
        check(
          path.stripPrefix(directoryPrefix).matches("part-[A-Za-z0-9-]+") &&
            entry.destination == destination && index.get(path).contains(entry.contentHash) &&
            entry.recordCount <= rowsLeft,
          "invalid graph export replay shard manifest"
        )
        val bytes = read(path, bytesLeft)
        check(hash(bytes) == entry.contentHash, "graph export replay shard checksum mismatch")
        val rows = lines(bytes)
          .take(entry.recordCount.toInt + 1)
          .map { line =>
            decodeRow(json(line), entry.artifactUri)
          }
          .toVector
        check(rows.size.toLong == entry.recordCount, "graph export replay shard row count mismatch")
        rowsLeft -= entry.recordCount
        rows
      }
    }

  private def read(path: String, maxBytes: Long): Array[Byte] =
    val remaining = deadline - System.nanoTime()
    if remaining <= 0 then throw new ExportUnavailable
    val limit = math.min(math.min(bytesLeft, maxBytes), MaxObjectBytes)
    val timeout = Duration.ofNanos(math.min(remaining, Duration.ofSeconds(5).toNanos))
    val overrides = AwsRequestOverrideConfiguration
      .builder()
      .apiCallTimeout(timeout)
      .apiCallAttemptTimeout(timeout)
      .build()
    val request = GetObjectRequest
      .builder()
      .bucket(bucket)
      .key(prefix + path)
      .overrideConfiguration(overrides)
      .build()
    val stream = client.getObject(request)
    var complete = false
    try
      val length = stream.response().contentLength()
      check(length != null && length >= 0 && length <= limit, "graph export exceeds its byte limit")
      val bytes = stream.readNBytes(length.toInt + 1)
      check(bytes.length == length, "graph export object length mismatch")
      complete = true
      bytesLeft -= bytes.length
      if System.nanoTime() >= deadline then throw new ExportUnavailable
      bytes
    finally if complete then stream.close() else stream.abort()

private[runtime] object BoundedGraphExport:
  private val Manifest = "_load-manifests.ndjson"
  private val RunManifestFile = "_run-manifest.json"
  private val MaxRunManifestBytes = 1024 * 1024

  /** Total bytes one load may read from the export, index and shards together (4 GiB). */
  private[runtime] val MaxExportBytes = 4L * 1024 * 1024 * 1024

  /** Bytes of any single object; each object is held as one array while it is verified (512 MiB).
    */
  private[runtime] val MaxObjectBytes = 512L * 1024 * 1024

  /** Total replay rows one load may decode across all shards (5,000,000). */
  private[runtime] val MaxReplayRows = 5000000L

  /** Wall-clock limit for the whole startup load; a slower load fails closed as unavailable. */
  private[runtime] val LoadDeadline = Duration.ofMinutes(8)

  /** Most entries accepted in the publication index and in the load manifests (400,000). */
  private[runtime] val MaxIndexEntries = 400000
  private val MaxLineLength = 1024 * 1024

  final class InvalidExport(message: String) extends IllegalArgumentException(message)
  final class ExportUnavailable extends RuntimeException

  def check(valid: Boolean, reason: String): Unit =
    if !valid then throw new InvalidExport(reason)

  def decode[A: RecordCodec: Validator](value: ujson.Value): A =
    Wire
      .fromJsonValidated[A](value)
      .fold(_ => throw new InvalidExport("invalid graph export record"), identity)

  private def validPath(path: String): Boolean =
    path.length <= 1024 && path.matches("[A-Za-z0-9._=:/-]+") &&
      path.split("/", -1).forall(part => part.nonEmpty && part != "." && part != "..")

  private def hash(bytes: Array[Byte]): String =
    "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

  private def text(bytes: Array[Byte]): String = utf8(bytes, 0, bytes.length)

  private def utf8(bytes: Array[Byte], offset: Int, length: Int): String =
    StandardCharsets.UTF_8
      .newDecoder()
      .onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT)
      .decode(ByteBuffer.wrap(bytes, offset, length))
      .toString

  /** Splits on `\n` over the raw bytes and decodes each line strictly, so the whole object is never
    * held a second time as UTF-16 characters and a String. A multi-byte UTF-8 sequence never
    * contains the byte `\n`, so this is equivalent to decoding first.
    */
  private def lines(bytes: Array[Byte]): Iterator[String] =
    check(
      bytes.isEmpty || bytes(bytes.length - 1) == '\n'.toByte,
      "incomplete graph export NDJSON"
    )
    new Iterator[String]:
      private var start = 0
      def hasNext: Boolean = start < bytes.length
      def next(): String =
        if !hasNext then throw new NoSuchElementException
        var end = start
        while bytes(end) != '\n'.toByte do end += 1
        val line = utf8(bytes, start, end - start)
        start = end + 1
        line

  private def json(line: String): ujson.Value =
    check(line.nonEmpty && line.length <= MaxLineLength, "invalid graph export NDJSON row length")
    ujson.read(line)
