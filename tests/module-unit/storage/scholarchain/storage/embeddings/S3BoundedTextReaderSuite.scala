package scholarchain.storage.embeddings

import java.io.{ByteArrayInputStream, FilterInputStream}
import java.lang.reflect.{InvocationHandler, Method, Proxy}
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64
import scala.collection.mutable.ArrayBuffer
import scala.jdk.CollectionConverters.*
import scholarchain.storage.s3.{ObjectIntegrityException, StoredObject}
import software.amazon.awssdk.core.ResponseInputStream
import software.amazon.awssdk.http.AbortableInputStream
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.{GetObjectRequest, GetObjectResponse, S3Exception}

class S3BoundedTextReaderSuite extends munit.FunSuite:
  private val bucket = "bucket"
  private val key = "graph/run/vector-jobs/part-00000"
  private val sidecarKey = s"$key.sources.json"
  private val payload = "payload".getBytes(UTF_8)
  private val payloadHash = hash(payload)
  private val sources = Vector("s3://input/z", "s3://input/caf\u00e9", "s3://input/a")
  private val sourcesJson = ujson.write(ujson.Arr.from(sources)).getBytes(UTF_8)
  private val malformedUnicode = "[\"s3://input/\\u004G\"]"
  private val sidecarLimit = 1024 * 1024

  private def hash(bytes: Array[Byte]): String = StoredObject.contentHash(bytes.toVector)

  private final class Body(bytes: Array[Byte], val metadata: Map[String, String] = Map.empty)
      extends FilterInputStream(new ByteArrayInputStream(bytes)):
    var bytesRead = 0
    var closed = false
    var aborted = false

    override def read(): Int =
      val next = super.read()
      if next != -1 then bytesRead += 1
      next

    override def read(target: Array[Byte], offset: Int, length: Int): Int =
      val count = super.read(target, offset, length)
      if count > 0 then bytesRead += count
      count

    override def close(): Unit =
      closed = true
      super.close()

  private final class FakeS3(objects: (String, Body)*):
    private val byKey = objects.toMap
    private var active: Option[Body] = None
    val gets = ArrayBuffer.empty[(String, String)]
    private val handler = new InvocationHandler:
      def invoke(proxy: Object, method: Method, args: Array[Object]): Object =
        if method.getName == "getObject" then
          val request = args(0).asInstanceOf[GetObjectRequest]
          assert(active.forall(body => body.closed || body.aborted), "previous GET is still open")
          gets += ((request.bucket(), request.key()))
          val body = byKey.getOrElse(
            request.key(),
            throw S3Exception.builder().statusCode(404).message("object missing").build()
          )
          active = Some(body)
          val response = GetObjectResponse.builder().metadata(body.metadata.asJava).build()
          val stream = AbortableInputStream.create(body, () => body.aborted = true)
          new ResponseInputStream(response, stream)
        else if method.getName == "serviceName" then "s3"
        else null
    private val client = Proxy
      .newProxyInstance(getClass.getClassLoader, Array(classOf[S3Client]), handler)
      .asInstanceOf[S3Client]

    def get(maxBytes: Int = payload.length): Option[StoredObject] =
      new S3BoundedTextReader(client).get(bucket, key, maxBytes)

  private def inlineMetadata(
      bytes: Array[Byte],
      json: Array[Byte] = sourcesJson
  ): Map[String, String] =
    Map("sha256" -> hash(bytes), "sources" -> Base64.getEncoder.encodeToString(json))

  private def external(bytes: Array[Byte]): Map[String, String] =
    Map("sha256" -> payloadHash, "sources-sha256" -> hash(bytes))

  test("oversized response aborts instead of draining the stream") {
    val bytes = Array.fill[Byte](100)(1)
    val body = new Body(bytes, inlineMetadata(bytes))
    intercept[ObjectIntegrityException] { new FakeS3(key -> body).get(4) }
    assert(body.aborted)
    assertEquals(body.bytesRead, 5)
  }

  test("inline lineage retains exact source order and uses one GET") {
    val body = new Body(payload, inlineMetadata(payload))
    val s3 = new FakeS3(key -> body)
    assertEquals(s3.get(), Some(StoredObject(payload.toVector, payloadHash, sources)))
    assertEquals(s3.gets.toVector, Vector(bucket -> key))
    assert(body.closed && !body.aborted)
  }

  test("both representations preserve valid Unicode escapes and escaped backslashes in order") {
    val json = (
      "[\"s3://input/z\\u0040\",\"s3://input/\\\\u004G\"," +
        "\"s3://input/\\uD83D\\uDE80\",\"s3:\\/\\/input\\/caf\\u00e9\"]"
    ).getBytes(UTF_8)
    val expected = Some(
      StoredObject(
        payload.toVector,
        payloadHash,
        Vector("s3://input/z@", "s3://input/\\u004G", "s3://input/🚀", "s3://input/café")
      )
    )
    val withInline = new FakeS3(key -> new Body(payload, inlineMetadata(payload, json)))
    val withSidecar =
      new FakeS3(key -> new Body(payload, external(json)), sidecarKey -> new Body(json))
    assertEquals(withInline.get(), expected)
    assertEquals(withSidecar.get(), expected)
  }

  test("external lineage closes the primary before opening the same-bucket derived key") {
    val manySources =
      sources ++ (40 to 1 by -1).map(i => s"s3://input/curated/normalized/run-$i/manifest.json")
    val json = ujson.write(ujson.Arr.from(manySources)).getBytes(UTF_8)
    assert(Base64.getEncoder.encode(json).length > 2048)
    val body = new Body(payload, external(json) + ("sources-key" -> "elsewhere.json"))
    val sidecar = new Body(json)
    val s3 = new FakeS3(key -> body, sidecarKey -> sidecar)
    assertEquals(s3.get(), Some(StoredObject(payload.toVector, payloadHash, manySources)))
    assertEquals(s3.gets.toVector, Vector(bucket -> key, bucket -> sidecarKey))
    assert(body.closed && !body.aborted)
    assert(sidecar.closed && !sidecar.aborted)
  }

  test("missing primary returns None and missing derived lineage is an integrity failure") {
    val empty = new FakeS3()
    assertEquals(empty.get(), None)
    assertEquals(empty.gets.toVector, Vector(bucket -> key))
    val primary = new Body(payload, external(sourcesJson))
    val incomplete = new FakeS3(key -> primary)
    intercept[ObjectIntegrityException] { incomplete.get() }
    assertEquals(incomplete.gets.toVector, Vector(bucket -> key, bucket -> sidecarKey))
    assert(primary.closed && !primary.aborted)
  }

  test("missing, ambiguous or malformed source metadata fails before reading the primary") {
    val invalid = Vector(
      Map("sha256" -> payloadHash),
      inlineMetadata(payload) ++ external(sourcesJson),
      external(sourcesJson).updated("sources-sha256", "sha256:" + "A" * 64),
      inlineMetadata(payload, malformedUnicode.getBytes(UTF_8))
    )
    invalid.foreach { metadata =>
      val primary = new Body(payload, metadata)
      val s3 = new FakeS3(key -> primary, sidecarKey -> new Body(sourcesJson))
      intercept[ObjectIntegrityException] { s3.get() }
      assertEquals(s3.gets.toVector, Vector(bucket -> key))
      assert(primary.aborted)
      assertEquals(primary.bytesRead, 0)
    }
  }

  test("payload hash is independently required and verified before fetching lineage") {
    val invalid = Vector(
      external(sourcesJson) - "sha256",
      external(sourcesJson).updated("sha256", hash(sourcesJson))
    )
    invalid.foreach { metadata =>
      val s3 = new FakeS3(key -> new Body(payload, metadata), sidecarKey -> new Body(sourcesJson))
      intercept[ObjectIntegrityException] { s3.get() }
      assertEquals(s3.gets.toVector, Vector(bucket -> key))
    }
  }

  test("the source digest binds the ordered JSON bytes") {
    val reordered = ujson.write(ujson.Arr.from(sources.reverse)).getBytes(UTF_8)
    val s3 =
      new FakeS3(key -> new Body(payload, external(sourcesJson)), sidecarKey -> new Body(reordered))
    intercept[ObjectIntegrityException] { s3.get() }
    assertEquals(s3.gets.toVector, Vector(bucket -> key, bucket -> sidecarKey))
  }

  test("external lineage rejects malformed UTF-8, non-array JSON and invalid sources") {
    val malformedUtf8 = Array[Byte](91, 34, 0xc3.toByte, 34, 93)
    val unescapedControl = Array[Byte](91, 34, 97, 10, 98, 34, 93)
    val invalid = Vector(
      "object" -> "{\"source\":\"a\"}",
      "truncated" -> "[\"a\"",
      "trailing data" -> "[\"a\"] trailing",
      "trailing comma" -> "[\"a\",]",
      "boolean" -> "[true]",
      "number" -> "[42]",
      "null" -> "[\"a\",null]",
      "nested array" -> "[[\"a\"]]",
      "empty array" -> "[]",
      "blank source" -> "[\" \"]",
      "duplicate source" -> "[\"a\",\"a\"]",
      "non-hex Unicode escape" -> malformedUnicode,
      "unpaired surrogate" -> "[\"a\",\"\\uD800\"]"
    ).map((label, json) => label -> json.getBytes(UTF_8)) ++
      Vector("malformed UTF-8" -> malformedUtf8, "unescaped control" -> unescapedControl)
    invalid.foreach { (label, bytes) =>
      val s3 = new FakeS3(key -> new Body(payload, external(bytes)), sidecarKey -> new Body(bytes))
      val failure = scala.util.Try(s3.get()).failed.toOption
      assert(failure.exists(_.isInstanceOf[ObjectIntegrityException]), s"invalid input: $label")
      assertEquals(s3.gets.toVector, Vector(bucket -> key, bucket -> sidecarKey))
    }
  }

  test("external lineage is accepted at 1 MiB and aborted one byte over the limit") {
    val exact = sourcesJson ++ Array.fill[Byte](sidecarLimit - sourcesJson.length)(32)
    val full = new Body(exact)
    val accepted = new FakeS3(key -> new Body(payload, external(exact)), sidecarKey -> full)
    assertEquals(accepted.get(), Some(StoredObject(payload.toVector, payloadHash, sources)))
    assert(full.closed && !full.aborted)
    assertEquals(full.bytesRead, sidecarLimit)

    val excess = exact ++ Array.fill[Byte](32)(32)
    val oversized = new Body(excess)
    val rejected = new FakeS3(key -> new Body(payload, external(excess)), sidecarKey -> oversized)
    intercept[ObjectIntegrityException] { rejected.get() }
    assert(oversized.aborted)
    assertEquals(oversized.bytesRead, sidecarLimit + 1)
  }
