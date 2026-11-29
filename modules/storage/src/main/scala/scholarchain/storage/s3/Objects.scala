package scholarchain.storage.s3

import java.nio.charset.StandardCharsets
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.{Base64, HexFormat}
import scala.jdk.CollectionConverters.*

import scholarchain.core.model.RunManifest
import scholarchain.core.ids.ExportHashFields
import scholarchain.core.validation.Validation
import scholarchain.core.wire.Wire
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.{GetObjectRequest, PutObjectRequest, S3Exception}

enum Zone(val prefix: String):
  case Raw extends Zone("raw")
  case Curated extends Zone("curated")
  case Graph extends Zone("graph")
  case SemanticContext extends Zone("semantic-context")
  case Reports extends Zone("reports")
  case Logs extends Zone("logs")

final case class ObjectPath(
    bucket: String,
    zone: Zone,
    runId: String,
    version: String,
    name: String
):
  require(bucket != null && bucket.trim.nonEmpty, "bucket is required")
  require(zone != null, "zone is required")
  private val segments = Vector(runId, version, name)
  require(
    segments.forall(s =>
      s != null && s.nonEmpty && s != "." && s != ".." &&
        !s.contains('/') && ExportHashFields.valid(s)
    ),
    "object key components must be single nonempty segments"
  )
  def key: String = s"${zone.prefix}/$runId/$version/$name"

final case class ObjectInput(bytes: Array[Byte], sourceReferences: Vector[String]):
  require(bytes != null, "bytes are required")
  require(
    sourceReferences != null && sourceReferences.nonEmpty &&
      sourceReferences.forall(s => s != null && s.trim.nonEmpty && ExportHashFields.valid(s)),
    "source references are required"
  )
  require(sourceReferences.distinct.size == sourceReferences.size, "duplicate source references")

final case class StoredObject(bytes: Vector[Byte], hash: String, sourceReferences: Vector[String])

final class ObjectIntegrityException(message: String) extends IllegalStateException(message)

object StoredObject:
  def contentHash(bytes: Vector[Byte]): String =
    contentHash(bytes.toArray)

  private[storage] def contentHash(bytes: Array[Byte]): String =
    "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

  private[storage] def checkHash(bytes: Vector[Byte], hash: String): Unit =
    if bytes == null || hash == null || hash != contentHash(bytes) then
      throw ObjectIntegrityException("object content hash mismatch")

  private[storage] def checkSources(sources: Vector[String]): Unit =
    if sources == null || sources.isEmpty || sources.exists(s => s == null || s.trim.isEmpty) ||
      sources.distinct.size != sources.size
    then throw ObjectIntegrityException("invalid object source references")

  def checked(bytes: Vector[Byte], hash: String, sources: Vector[String]): StoredObject =
    checkHash(bytes, hash)
    checkSources(sources)
    StoredObject(bytes, hash, sources)

trait ObjectStore:
  def get(bucket: String, key: String): Option[StoredObject]
  def putIfAbsent(bucket: String, key: String, value: StoredObject): Boolean

enum WriteOutcome:
  case Created, Unchanged

final class ImmutableObjects(store: ObjectStore):
  def writeRunManifest(
      path: ObjectPath,
      manifest: RunManifest,
      sourceReferences: Vector[String]
  ): WriteOutcome =
    require(Validation.errors(manifest).isEmpty, "invalid run manifest")
    require(path.runId == manifest.runId, "manifest run ID must match the object key")
    val json = Wire.toJson(manifest)
    json("parameters") = ujson.Obj.from(
      manifest.parameters.toVector
        .sortBy(_._1)
        .map((key, value) => key -> ujson.Str(value))
    )
    json("inputSnapshotIds") = ujson.Arr.from(manifest.inputSnapshotIds.distinct.sorted)
    json("inputRunIds") = ujson.Arr.from(manifest.inputRunIds.distinct.sorted)
    write(
      path,
      ObjectInput(
        ujson.write(json).getBytes(StandardCharsets.UTF_8),
        sourceReferences
      )
    )

  def write(path: ObjectPath, input: ObjectInput): WriteOutcome =
    val bytes = input.bytes.toVector
    val value = StoredObject(bytes, StoredObject.contentHash(bytes), input.sourceReferences)
    if store.putIfAbsent(path.bucket, path.key, value) then WriteOutcome.Created
    else
      val existing = store.get(path.bucket, path.key)
      if existing.contains(value) then WriteOutcome.Unchanged
      else throw IllegalStateException(s"conflicting object at ${path.bucket}/${path.key}")

/** Caller supplies an already configured client. No credentials are constructed here. */
object S3ObjectStore:
  private[storage] def decodeSources(value: String): Vector[String] =
    val bytes = try Base64.getDecoder.decode(value)
    catch
      case scala.util.control.NonFatal(_) =>
        throw ObjectIntegrityException("invalid source metadata")
    decodeSourcesJson(bytes)

  private[storage] def decodeSourcesJson(bytes: Array[Byte]): Vector[String] =
    try
      val decoder = StandardCharsets.UTF_8
        .newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
      val decoded = decoder.decode(ByteBuffer.wrap(bytes)).toString
      checkUnicodeEscapes(decoded)
      val values = ujson.read(decoded).arr.map(_.str).toVector
      if values.exists(s => !ExportHashFields.valid(s)) then
        throw ObjectIntegrityException("invalid source metadata")
      values
    catch
      case scala.util.control.NonFatal(_) =>
        throw ObjectIntegrityException("invalid source metadata")

  private def checkUnicodeEscapes(json: String): Unit =
    // ujson 4.4.3 accepts some non-hex digits in Unicode escapes.
    // Skip the escaped character so a literal backslash cannot start a second escape.
    var slash = json.indexOf('\\')
    while slash >= 0 && slash < json.length - 1 do
      val afterMarker = slash + 2
      val next =
        if json.charAt(slash + 1) == 'u' then
          val end = afterMarker + 4
          val _ = HexFormat.fromHexDigits(json, afterMarker, end)
          end
        else afterMarker
      slash = json.indexOf('\\', next)

final class S3ObjectStore(client: S3Client) extends ObjectStore:
  private def encode(values: Vector[String]): String =
    val json = ujson.write(ujson.Arr.from(values))
    Base64.getEncoder.encodeToString(json.getBytes(StandardCharsets.UTF_8))

  def get(bucket: String, key: String): Option[StoredObject] =
    try
      val result =
        client.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(key).build())
      val metadata = result.response().metadata().asScala
      val hash =
        metadata.getOrElse("sha256", throw ObjectIntegrityException("missing content hash"))
      val sources = try S3ObjectStore.decodeSources(metadata("sources"))
      catch
        case scala.util.control.NonFatal(_) =>
          throw ObjectIntegrityException("invalid source metadata")
      Some(StoredObject.checked(result.asByteArray().toVector, hash, sources))
    catch case e: S3Exception if e.statusCode() == 404 => None

  def putIfAbsent(bucket: String, key: String, value: StoredObject): Boolean =
    val metadata = Map("sha256" -> value.hash, "sources" -> encode(value.sourceReferences))
    val request = PutObjectRequest
      .builder()
      .bucket(bucket)
      .key(key)
      .ifNoneMatch("*")
      .metadata(metadata.asJava)
      .build()
    try
      client.putObject(request, RequestBody.fromBytes(value.bytes.toArray))
      true
    catch case e: S3Exception if e.statusCode() == 412 => false
