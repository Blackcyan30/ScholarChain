package scholarchain.services.runtime

import scala.util.control.NonFatal
import scholarchain.services.http.{Metric, MetricSink}
import scholarchain.services.http.MetricSink.Names
import scholarchain.storage.vectors.{
  RejectedVectorWrite,
  StoredVector,
  TransientVectorFailure,
  VectorIndex,
  VectorPort,
  VectorQueryResult
}

/** Reports S3 Vectors calls to the sink: writes, query latency, rejections and retries. A retry is
  * a put of a batch that just failed with a retryable error; the last failed attempt is not one,
  * and queries are never retried. Rejections that `VectorStore` decides itself, before any port
  * call, never reach this port. Only counts and timing leave; no vector, key, filter or metadata
  * value does.
  */
private[runtime] final class MeteredVectorPort(delegate: VectorPort, sink: MetricSink)
    extends VectorPort:
  private val MaxRemembered = 256
  private val failedBatches =
    java.util.concurrent.ConcurrentHashMap.newKeySet[(VectorIndex, Set[String])]()

  private def emit(metrics: Metric*): Unit =
    try sink.record(metrics.toVector)
    catch case NonFatal(_) => ()

  override def createBucket(name: String): Unit = delegate.createBucket(name)

  override def createIndex(
      bucket: String,
      index: VectorIndex,
      dimension: Int,
      distance: String
  ): Unit = delegate.createIndex(bucket, index, dimension, distance)

  override def put(bucket: String, index: VectorIndex, vectors: Vector[StoredVector]): Unit =
    val batch = (index, vectors.map(_.key).toSet)
    if failedBatches.remove(batch) then emit(Metric(Names.VectorRetries, 1, "Count"))
    try
      delegate.put(bucket, index, vectors)
      emit(Metric(Names.VectorWrites, vectors.size.toDouble, "Count"))
    catch
      case error: TransientVectorFailure =>
        if failedBatches.size >= MaxRemembered then failedBatches.clear()
        failedBatches.add(batch)
        throw error
      case error: RejectedVectorWrite =>
        emit(Metric(Names.VectorRejected, vectors.size.toDouble, "Count"))
        throw error

  override def query(
      bucket: String,
      index: VectorIndex,
      vector: Vector[Float],
      topK: Int,
      filters: Map[String, ujson.Value]
  ): VectorQueryResult =
    val started = System.nanoTime()
    def elapsed = Metric(
      Names.VectorQueryDurationMs,
      (System.nanoTime() - started).max(0L) / 1000000.0,
      "Milliseconds"
    )
    try
      val result = delegate.query(bucket, index, vector, topK, filters)
      emit(elapsed)
      if result.rejected.nonEmpty then
        emit(Metric(Names.VectorRejected, result.rejected.size.toDouble, "Count"))
      result
    catch
      case error: RejectedVectorWrite =>
        emit(elapsed, Metric(Names.VectorRejected, 1, "Count"))
        throw error
      case error: Throwable =>
        emit(elapsed)
        throw error
