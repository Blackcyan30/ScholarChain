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
    manifestSha256: String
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
  private val deadline = System.nanoTime() + Duration.ofMinutes(1).toNanos
  private var bytesLeft = 32 * 1024 * 1024
  private var rowsLeft = 100000L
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
      .take(MaxIndexEntries + 1)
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
      entries.size <= MaxIndexEntries && entries.size == indexed.size,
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
      .take(MaxIndexEntries + 1)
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
      entries.size <= MaxIndexEntries && entries.size == byPath.size,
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

  private def read(path: String, maxBytes: Int): Array[Byte] =
    val remaining = deadline - System.nanoTime()
    if remaining <= 0 then throw new ExportUnavailable
    val limit = math.min(bytesLeft, maxBytes)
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
  private val MaxIndexEntries = 100000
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

  private def text(bytes: Array[Byte]): String =
    StandardCharsets.UTF_8
      .newDecoder()
      .onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT)
      .decode(ByteBuffer.wrap(bytes))
      .toString

  private def lines(bytes: Array[Byte]): Iterator[String] =
    val contents = text(bytes)
    check(contents.isEmpty || contents.endsWith("\n"), "incomplete graph export NDJSON")
    contents.linesIterator

  private def json(line: String): ujson.Value =
    check(line.nonEmpty && line.length <= MaxLineLength, "invalid graph export NDJSON row length")
    ujson.read(line)
