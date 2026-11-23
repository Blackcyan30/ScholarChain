package scholarchain.storage.embeddings

import java.io.ByteArrayInputStream
import java.lang.reflect.{InvocationHandler, Method, Proxy}
import java.util.Base64
import scala.jdk.CollectionConverters.*
import scholarchain.storage.s3.{ObjectIntegrityException, StoredObject}
import software.amazon.awssdk.core.ResponseInputStream
import software.amazon.awssdk.http.AbortableInputStream
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.GetObjectResponse

class S3BoundedTextReaderSuite extends munit.FunSuite:
  test("oversized response aborts instead of draining the stream") {
    var aborted = false
    val bytes = Array.fill[Byte](100)(1)
    val body = AbortableInputStream.create(new ByteArrayInputStream(bytes), () => aborted = true)
    val source = Base64.getEncoder.encodeToString("[\"s3://input/item\"]".getBytes("UTF-8"))
    val response = GetObjectResponse
      .builder()
      .metadata(
        Map(
          "sources" -> source,
          "sha256" -> StoredObject.contentHash(bytes.toVector)
        ).asJava
      )
      .build()
    val handler = new InvocationHandler:
      def invoke(proxy: Object, method: Method, args: Array[Object]): Object =
        if method.getName == "getObject" then new ResponseInputStream(response, body)
        else if method.getName == "serviceName" then "s3"
        else null
    val client = Proxy
      .newProxyInstance(getClass.getClassLoader, Array(classOf[S3Client]), handler)
      .asInstanceOf[S3Client]
    intercept[ObjectIntegrityException] { new S3BoundedTextReader(client).get("bucket", "key", 4) }
    assert(aborted)
  }
