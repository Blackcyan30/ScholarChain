package scholarchain.storage.embeddings

import java.nio.ByteBuffer
import java.nio.charset.{CodingErrorAction, StandardCharsets}
import java.util.Base64
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import scholarchain.storage.s3.{ObjectIntegrityException, StoredObject}
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.{GetObjectRequest, S3Exception}

/** Streams at most the configured cap plus one byte before rejecting oversized objects. */
final class S3BoundedTextReader(client: S3Client) extends BoundedTextReader:
  require(client != null)
  def get(bucket: String, key: String, maxBytes: Int): Option[StoredObject] =
    require(maxBytes > 0 && maxBytes < Int.MaxValue, "invalid byte bound")
    try
      val stream = client.getObject(GetObjectRequest.builder().bucket(bucket).key(key).build())
      var complete = false
      try
        val metadata = stream.response().metadata().asScala
        val encoded =
          metadata.getOrElse("sources", throw ObjectIntegrityException("missing sources"))
        val decoder = StandardCharsets.UTF_8
          .newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
        val sources = try
          val json = decoder.decode(ByteBuffer.wrap(Base64.getDecoder.decode(encoded))).toString
          ujson.read(json).arr.map(_.str).toVector
        catch case NonFatal(_) => throw ObjectIntegrityException("invalid source metadata")
        val bytes = stream.readNBytes(maxBytes + 1)
        if bytes.length > maxBytes then
          throw ObjectIntegrityException("text exceeds configured bound")
        complete = true
        val hash = metadata.getOrElse("sha256", throw ObjectIntegrityException("missing hash"))
        Some(StoredObject.checked(bytes.toVector, hash, sources))
      finally if complete then stream.close() else stream.abort()
    catch case e: S3Exception if e.statusCode() == 404 => None
