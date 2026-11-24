package scholarchain.storage.embeddings

import scala.jdk.CollectionConverters.*

import scholarchain.core.ids.IdHash
import scholarchain.storage.s3.{ObjectIntegrityException, S3ObjectStore, StoredObject}
import software.amazon.awssdk.core.ResponseInputStream
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.{GetObjectRequest, GetObjectResponse, S3Exception}

/** The primary retains its `sha256` and exactly one lineage metadata field.
  *
  * Legacy `sources` holds a base64 UTF-8 JSON array. `sources-sha256` binds the exact UTF-8 JSON
  * bytes at the same bucket and key plus `.sources.json`. The companion is read after the primary
  * closes. Each stream reads at most its bound plus one byte, with a 1 MiB companion bound.
  */
final class S3BoundedTextReader(client: S3Client) extends BoundedTextReader:
  require(client != null)

  private val maxSourcesBytes = 1024 * 1024

  def get(bucket: String, key: String, maxBytes: Int): Option[StoredObject] =
    require(maxBytes > 0 && maxBytes < Int.MaxValue, "invalid byte bound")
    readObject(bucket, key) { stream =>
      val metadata = stream.response().metadata().asScala
      val hash = metadata.getOrElse("sha256", throw ObjectIntegrityException("missing hash"))
      val sourceMetadata = (metadata.get("sources"), metadata.get("sources-sha256")) match
        case (Some(encoded), None) => Left(S3ObjectStore.decodeSources(encoded))
        case (None, Some(digest)) if IdHash.TextHashPattern.matches(digest) => Right(digest)
        case (None, None) => throw ObjectIntegrityException("missing sources")
        case _            => throw ObjectIntegrityException("invalid or ambiguous source metadata")
      val bytes = readBounded(stream, maxBytes, "text exceeds configured bound").toVector
      (bytes, hash, sourceMetadata)
    }.map { case (bytes, hash, sourceMetadata) =>
      StoredObject.checkHash(bytes, hash)
      val sources = sourceMetadata match
        case Left(inlineSources) => inlineSources
        case Right(digest)       => readSources(bucket, key, digest)
      StoredObject.checkSources(sources)
      StoredObject(bytes, hash, sources)
    }

  private def readSources(bucket: String, key: String, digest: String): Vector[String] =
    val bytes = readObject(bucket, s"$key.sources.json") { stream =>
      readBounded(stream, maxSourcesBytes, "source metadata exceeds configured bound")
    }.getOrElse(throw ObjectIntegrityException("source metadata object missing"))
    if StoredObject.contentHash(bytes) != digest then
      throw ObjectIntegrityException("source metadata hash mismatch")
    S3ObjectStore.decodeSourcesJson(bytes)

  private def readBounded(
      stream: ResponseInputStream[GetObjectResponse],
      maxBytes: Int,
      boundError: String
  ): Array[Byte] =
    val bytes = stream.readNBytes(maxBytes + 1)
    if bytes.length > maxBytes then throw ObjectIntegrityException(boundError)
    bytes

  private def readObject[A](bucket: String, key: String)(
      consume: ResponseInputStream[GetObjectResponse] => A
  ): Option[A] =
    val request = GetObjectRequest.builder().bucket(bucket).key(key).build()
    val opened = try Some(client.getObject(request))
    catch case e: S3Exception if e.statusCode() == 404 => None
    opened.map { stream =>
      var complete = false
      try
        val result = consume(stream)
        complete = true
        result
      finally if complete then stream.close() else stream.abort()
    }
