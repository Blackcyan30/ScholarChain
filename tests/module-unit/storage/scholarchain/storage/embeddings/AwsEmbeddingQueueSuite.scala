package scholarchain.storage.embeddings

import java.lang.reflect.Proxy

import munit.FunSuite
import software.amazon.awssdk.services.sqs.SqsClient
import software.amazon.awssdk.services.sqs.model.{
  ChangeMessageVisibilityRequest,
  ChangeMessageVisibilityResponse,
  DeleteMessageRequest,
  DeleteMessageResponse,
  Message,
  QueueDoesNotExistException,
  ReceiveMessageRequest,
  ReceiveMessageResponse,
  SqsException
}

class AwsEmbeddingQueueSuite extends FunSuite:
  private val queueUrl = "https://sqs.us-east-2.amazonaws.com/123456789012/test-embedding"

  private final class QueueFixture:
    var received = Vector.empty[ReceiveMessageRequest]
    var deleted = Vector.empty[DeleteMessageRequest]
    var renewed = Vector.empty[ChangeMessageVisibilityRequest]
    var response = ReceiveMessageResponse.builder().build()
    var failure: Option[SqsException] = None
    val client: SqsClient = Proxy
      .newProxyInstance(
        classOf[SqsClient].getClassLoader,
        Array(classOf[SqsClient]),
        (_, method, arguments) =>
          method.getName match
            case "receiveMessage" =>
              received :+= arguments(0).asInstanceOf[ReceiveMessageRequest]
              failure.foreach(throw _)
              response
            case "deleteMessage" =>
              deleted :+= arguments(0).asInstanceOf[DeleteMessageRequest]
              failure.foreach(throw _)
              DeleteMessageResponse.builder().build()
            case "changeMessageVisibility" =>
              renewed :+= arguments(0).asInstanceOf[ChangeMessageVisibilityRequest]
              failure.foreach(throw _)
              ChangeMessageVisibilityResponse.builder().build()
            case _ => throw UnsupportedOperationException(method.getName)
      )
      .asInstanceOf[SqsClient]

    def reply(body: String, receipt: String): Unit =
      response = ReceiveMessageResponse
        .builder()
        .messages(Message.builder().body(body).receiptHandle(receipt).build())
        .build()

  test("receive long-polls for one message without acknowledgement") {
    val fixture = new QueueFixture
    val queue: EmbeddingQueue = AwsEmbeddingQueue(fixture.client, queueUrl)
    assertEquals(queue.receive(), None)
    fixture.reply("{\"job\":1}", "receipt-1+/")
    assertEquals(queue.receive(), Some(EmbeddingQueueMessage("{\"job\":1}", "receipt-1+/")))
    assertEquals(fixture.received.map(_.queueUrl()), Vector(queueUrl, queueUrl))
    assertEquals(fixture.received.map(_.maxNumberOfMessages().intValue()), Vector(1, 1))
    assertEquals(fixture.received.map(_.waitTimeSeconds().intValue()), Vector(10, 10))
    assertEquals(fixture.deleted.size, 0)
    queue.delete("receipt-1+/")
    assertEquals(
      fixture.deleted.map(r => (r.queueUrl(), r.receiptHandle())),
      Vector(queueUrl -> "receipt-1+/")
    )
  }

  test("SQS failures reach the caller and unusable handles are never acknowledged") {
    val fixture = new QueueFixture
    val queue = AwsEmbeddingQueue(fixture.client, queueUrl)
    val unavailable = QueueDoesNotExistException.builder().message("queue unavailable").build()
    fixture.failure = Some(unavailable)
    assert(intercept[SqsException](queue.receive()) eq unavailable)
    assert(intercept[SqsException](queue.delete("receipt-1")) eq unavailable)
    assertEquals(fixture.received.size, 1)
    assertEquals(fixture.deleted.size, 1)
    fixture.failure = None
    intercept[IllegalArgumentException](queue.delete(" "))
    fixture.reply("job", null)
    intercept[IllegalArgumentException](queue.receive())
    assertEquals(fixture.deleted.size, 1)
  }

  test("renewal changes only the current receipt visibility with an explicit bounded lease") {
    val fixture = new QueueFixture
    val queue: EmbeddingQueue = AwsEmbeddingQueue(fixture.client, queueUrl)
    intercept[IllegalArgumentException](queue.renew(" ", 300))
    intercept[IllegalArgumentException](queue.renew("receipt-1", 0))
    intercept[IllegalArgumentException](queue.renew("receipt-1", 43201))
    assertEquals(fixture.renewed.size, 0)
    queue.renew("receipt-1", 300)
    val renewal = fixture.renewed.head
    assertEquals(renewal.queueUrl(), queueUrl)
    assertEquals(renewal.receiptHandle(), "receipt-1")
    assertEquals(renewal.visibilityTimeout().intValue(), 300)
    assertEquals(fixture.deleted.size, 0)
    val unavailable = QueueDoesNotExistException.builder().message("queue unavailable").build()
    fixture.failure = Some(unavailable)
    assert(intercept[SqsException](queue.renew("receipt-1", 300)) eq unavailable)
    assertEquals(fixture.renewed.size, 2)
  }
