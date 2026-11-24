package scholarchain.services.runtime

import java.time.Duration
import scala.collection.mutable.BitSet
import scala.util.Try
import scholarchain.core.model.{LoadManifest, Provenance, SourceType}
import scholarchain.core.wire.Wire
import scholarchain.storage.embeddings.{EmbeddingQueue, EmbeddingQueueMessage, JobResult, JobStatus}

class EmbeddingWorkerSuite extends munit.FunSuite:
  private val runId = s"run:${"1" * 32}"
  private val manifest = LoadManifest(
    runId,
    "S3_VECTORS",
    "s3://sample-bucket/bounded/part-00000",
    s"sha256:${"0" * 64}",
    2,
    Vector(runId),
    Provenance(SourceType.ScholarChain, Vector(runId), None, runId, Some("v1"), None)
  )

  test("only a fully and durably published manifest can be acknowledged") {
    val message = EmbeddingQueueMessage(Wire.write(manifest), "fixture-receipt")
    def result(status: JobStatus): JobResult = JobResult(None, status, "fixture")
    assert(EmbeddingWorker.process(message) { decoded =>
      assertEquals(decoded, manifest)
      Vector(result(JobStatus.Published), result(JobStatus.Skipped))
    })
    for status <- Seq(JobStatus.Unknown, JobStatus.Failed, JobStatus.InProgress, JobStatus.Conflict)
    do
      assert(
        !EmbeddingWorker.process(message)(_ => Vector(result(JobStatus.Published), result(status)))
      )
    assert(!EmbeddingWorker.process(message)(_ => Vector(result(JobStatus.Published))))
  }

  test("invalid, empty and mistargeted messages never reach the embedding batch") {
    val bodies = Vector(
      "not a wire record",
      "x" * 8193,
      Wire.write(manifest.copy(destination = "NEPTUNE")),
      Wire.write(manifest.copy(recordCount = 0)),
      Wire.write(manifest.copy(recordCount = 1025))
    )
    bodies.foreach { body =>
      assert(
        !EmbeddingWorker.process(EmbeddingQueueMessage(body, "fixture-receipt"))(_ =>
          fail("invalid ledger batch entered the worker")
        )
      )
    }
  }

  test("a completed shard renews each slice and acknowledges only a live receipt") {
    val message = EmbeddingQueueMessage(Wire.write(manifest), "fixture-receipt")
    val queue = new QueueFixture
    val outcomes = Vector.fill(2)(JobResult(None, JobStatus.Published, "fixture"))
    var now = 0L
    EmbeddingWorker.processDelivery(
      queue,
      message,
      (_, beforeSlice) =>
        beforeSlice()
        assertEquals(queue.events, Vector("renew:fixture-receipt:180"))
        now += Duration.ofSeconds(100).toNanos
        beforeSlice()
        outcomes
      ,
      () => now
    )
    assertEquals(
      queue.events,
      Vector("renew:fixture-receipt:180", "renew:fixture-receipt:180", "delete:fixture-receipt")
    )
  }

  test("no acknowledgement follows an expired or an unsuccessfully renewed receipt") {
    val message = EmbeddingQueueMessage(Wire.write(manifest), "fixture-receipt")
    val queue = new QueueFixture
    var now = 0L
    EmbeddingWorker.processDelivery(
      queue,
      message,
      (_, beforeSlice) =>
        beforeSlice()
        now += Duration.ofSeconds(170).toNanos
        Vector.fill(2)(JobResult(None, JobStatus.Published, "fixture"))
      ,
      () => now
    )
    assertEquals(queue.events, Vector("renew:fixture-receipt:180"))
    queue.renewError = true
    intercept[IllegalStateException] {
      EmbeddingWorker.processDelivery(
        queue,
        message,
        (_, beforeSlice) =>
          beforeSlice()
          fail("started a slice after renewal failed")
        ,
        () => now
      )
    }
    assertEquals(queue.events, Vector("renew:fixture-receipt:180"))
  }

  test("the largest Spark shard finishes at a valid per-row latency before SQS redrive exhausts") {
    val message = EmbeddingQueueMessage(Wire.write(manifest.copy(recordCount = 1024)), "delivery-1")
    val queue = new QueueFixture
    val published = BitSet.empty
    var now = 0L
    var deliveries = 0
    for delivery <- 1 to 3 if !queue.events.exists(_.startsWith("delete:")) do
      deliveries += 1
      val received = message.copy(receiptHandle = s"delivery-$delivery")
      val _ = Try(
        EmbeddingWorker.processDelivery(
          queue,
          received,
          (shard, beforeSlice) =>
            (0 until shard.recordCount.toInt)
              .grouped(8)
              .flatMap { indices =>
                beforeSlice()
                indices.map { index =>
                  val status = if published.add(index) then
                    now += Duration.ofMillis(2250).toNanos
                    JobStatus.Published
                  else JobStatus.Skipped
                  JobResult(None, status, "fixture")
                }
              }
              .toVector,
          () => now
        )
      )
    assertEquals(published.size, 1024)
    assertEquals(deliveries, 1)
    assertEquals(queue.events.count(_.startsWith("renew:")), 128)
    assertEquals(queue.events.last, "delete:delivery-1")
  }

  test(
    "a full shard retains time for manifest read, every bounded slice, and final acknowledgement"
  ) {
    val message =
      EmbeddingQueueMessage(Wire.write(manifest.copy(recordCount = 1024)), "slow-delivery")
    val queue = new QueueFixture
    val callNanos = Duration.ofSeconds(15).toNanos
    var now = 0L
    queue.onRenew = () => now += callNanos
    EmbeddingWorker.processDelivery(
      queue,
      message,
      (shard, beforeSlice) => {
        now += callNanos
        (0 until shard.recordCount.toInt)
          .grouped(8)
          .flatMap { indices =>
            beforeSlice()
            now += Duration.ofSeconds(150).toNanos
            indices.map(_ => JobResult(None, JobStatus.Published, "fixture"))
          }
          .toVector
      },
      () => now
    )
    assertEquals(queue.events.count(_.startsWith("renew:")), 128)
    assertEquals(queue.events.last, "delete:slow-delivery")
  }

  private final class QueueFixture extends EmbeddingQueue:
    var events = Vector.empty[String]
    var renewError = false
    var onRenew: () => Unit = () => ()
    def receive(): Option[EmbeddingQueueMessage] = None
    def renew(receiptHandle: String, seconds: Int): Unit =
      if renewError then throw new IllegalStateException("fixture renewal failed")
      events :+= s"renew:$receiptHandle:$seconds"
      onRenew()
    def delete(receiptHandle: String): Unit = events :+= s"delete:$receiptHandle"
