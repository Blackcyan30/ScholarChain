package scholarchain.services.runtime

import java.nio.charset.StandardCharsets.UTF_8
import java.time.Duration
import scala.util.control.NonFatal
import scholarchain.core.model.LoadManifest
import scholarchain.core.wire.Wire
import scholarchain.storage.embeddings.{EmbeddingQueue, EmbeddingQueueMessage, JobResult, JobStatus}

/** Only completed, published work is deleted. SQS redrive owns unavailable or malformed work. */
private[runtime] object EmbeddingWorker:
  val JobsPerSlice = 8
  val MaxShardJobs = 1024
  val MaxShardBytes = 8 * 1024 * 1024

  private val MaxMessageBytes = 8192
  private val VisibilitySeconds = 180
  private val VisibilityNanos = Duration.ofSeconds(VisibilitySeconds).toNanos
  private val MinimumDeliveryNanos = Duration.ofMinutes(12).toNanos
  private[runtime] val SliceNanos = Duration.ofSeconds(150).toNanos
  private val QueueCallNanos = Duration.ofSeconds(15).toNanos
  private val RenewedSliceNanos = QueueCallNanos + SliceNanos
  private val ReadManifestNanos = Duration.ofSeconds(15).toNanos

  private type RunShard = (LoadManifest, () => Unit) => Vector[JobResult]

  def process(message: EmbeddingQueueMessage)(run: LoadManifest => Vector[JobResult]): Boolean =
    val body = message.body
    if body == null || body.length > MaxMessageBytes || body
        .getBytes(UTF_8)
        .length > MaxMessageBytes
    then false
    else
      Wire.readValidated[LoadManifest](body).toOption.exists { manifest =>
        if manifest.destination != "S3_VECTORS" || manifest.recordCount <= 0L ||
          manifest.recordCount > MaxShardJobs
        then false
        else
          val results = run(manifest)
          results.size.toLong == manifest.recordCount && results.forall(result =>
            result.status == JobStatus.Published || result.status == JobStatus.Skipped
          )
      }

  /** Renew before each bounded slice. Leave previously published records available for redelivery
    * to resume if a lease or the total delivery budget runs out before the entire shard completes.
    */
  def processDelivery(
      queue: EmbeddingQueue,
      message: EmbeddingQueueMessage,
      run: RunShard,
      nanoTime: () => Long = () => System.nanoTime()
  ): Unit =
    val start = nanoTime()
    var deadline = start
    var visibleUntil = start + VisibilityNanos
    def hasTime(remaining: Long, minimum: Long): Boolean =
      !Thread.currentThread().isInterrupted && remaining >= minimum
    def ensureTime(remaining: Long, minimum: Long): Unit =
      if !hasTime(remaining, minimum) then throw new DeliveryBudgetExceeded
    def remaining(now: Long): Long = math.min(deadline - now, visibleUntil - now)
    def renew(): Unit =
      val requestedAt = nanoTime()
      ensureTime(deadline - requestedAt, RenewedSliceNanos)
      ensureTime(visibleUntil - requestedAt, QueueCallNanos)
      queue.renew(message.receiptHandle, VisibilitySeconds)
      // Measuring from the start of the call gives a conservative local lease expiry.
      visibleUntil = requestedAt + VisibilityNanos
      ensureTime(remaining(nanoTime()), SliceNanos)

    val completed = process(message) { manifest =>
      deadline = start + deliveryBudget(manifest.recordCount)
      run(manifest, renew)
    }
    if completed && hasTime(remaining(nanoTime()), QueueCallNanos)
    then queue.delete(message.receiptHandle)

  private def deliveryBudget(jobs: Long): Long =
    val slices = (jobs + JobsPerSlice - 1L) / JobsPerSlice
    // Account for manifest validation, every lease renewal and slice, and the final delete.
    // A full shard has 128 slices and a 5h 52m 30s total budget, within SQS's 12-hour limit.
    math.max(MinimumDeliveryNanos, ReadManifestNanos + slices * RenewedSliceNanos + QueueCallNanos)

  def start(queue: EmbeddingQueue, run: RunShard): AutoCloseable =
    val thread = new Thread(() => loop(queue, run), "scholarchain-embedding-worker")
    thread.start()
    () =>
      thread.interrupt()
      thread.join(2000)

  private def loop(queue: EmbeddingQueue, run: RunShard): Unit =
    try
      while !Thread.currentThread().isInterrupted do
        try queue.receive().foreach(message => processDelivery(queue, message, run))
        catch case NonFatal(_) if !Thread.currentThread().isInterrupted => Thread.sleep(1000)
    catch
      case _: InterruptedException                             => Thread.currentThread().interrupt()
      case NonFatal(_) if Thread.currentThread().isInterrupted => ()

  private final class DeliveryBudgetExceeded extends RuntimeException
