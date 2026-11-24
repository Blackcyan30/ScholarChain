package scholarchain.storage.embeddings

import scala.jdk.CollectionConverters.*

import software.amazon.awssdk.services.sqs.SqsClient
import software.amazon.awssdk.services.sqs.model.{
  ChangeMessageVisibilityRequest,
  DeleteMessageRequest,
  ReceiveMessageRequest
}

final case class EmbeddingQueueMessage(body: String, receiptHandle: String)

trait EmbeddingQueue:
  def receive(): Option[EmbeddingQueueMessage]
  def delete(receiptHandle: String): Unit
  def renew(receiptHandle: String, visibilitySeconds: Int): Unit

/** The caller controls SDK timeouts and acknowledges only a completed delivery. */
final class AwsEmbeddingQueue(client: SqsClient, queueUrl: String) extends EmbeddingQueue:
  require(client != null && queueUrl != null && queueUrl.nonEmpty, "missing SQS queue binding")

  private val poll = ReceiveMessageRequest
    .builder()
    .queueUrl(queueUrl)
    .maxNumberOfMessages(1)
    .waitTimeSeconds(10)
    .build()

  override def receive(): Option[EmbeddingQueueMessage] =
    val messages = client.receiveMessage(poll).messages().asScala
    require(messages.size <= 1, "SQS returned more messages than requested")
    messages.headOption.map { message =>
      require(message != null && message.body() != null, "SQS returned a message without a body")
      val handle = message.receiptHandle()
      require(handle != null && !handle.isBlank, "SQS returned a message without a receipt handle")
      EmbeddingQueueMessage(message.body(), handle)
    }

  override def delete(receiptHandle: String): Unit =
    require(receiptHandle != null && !receiptHandle.isBlank, "receipt handle is required")
    val request = DeleteMessageRequest.builder().queueUrl(queueUrl).receiptHandle(receiptHandle)
    client.deleteMessage(request.build())
    ()

  override def renew(receiptHandle: String, visibilitySeconds: Int): Unit =
    require(receiptHandle != null && !receiptHandle.isBlank, "receipt handle is required")
    require(visibilitySeconds > 0 && visibilitySeconds <= 43200, "invalid SQS visibility renewal")
    val request = ChangeMessageVisibilityRequest
      .builder()
      .queueUrl(queueUrl)
      .receiptHandle(receiptHandle)
      .visibilityTimeout(visibilitySeconds)
    client.changeMessageVisibility(request.build())
    ()
