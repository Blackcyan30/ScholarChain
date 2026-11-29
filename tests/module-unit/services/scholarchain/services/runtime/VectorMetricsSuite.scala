package scholarchain.services.runtime

import scala.collection.mutable.ArrayBuffer
import scholarchain.services.http.{Metric, MetricSink}
import scholarchain.storage.vectors.*

class VectorMetricsSuite extends munit.FunSuite:
  private final class Recorder extends MetricSink:
    val calls = ArrayBuffer.empty[Vector[Metric]]
    def record(metrics: Vector[Metric]): Unit = calls += metrics

  private final class Fake(
      query: () => VectorQueryResult = () => VectorQueryResult(Vector.empty, Vector.empty),
      put: () => Unit = () => ()
  ) extends VectorPort:
    def createBucket(name: String): Unit = ()
    def createIndex(bucket: String, index: VectorIndex, dimension: Int, distance: String): Unit = ()
    def put(bucket: String, index: VectorIndex, vectors: Vector[StoredVector]): Unit = put()
    def query(
        bucket: String,
        index: VectorIndex,
        vector: Vector[Float],
        topK: Int,
        filters: Map[String, ujson.Value]
    ): VectorQueryResult = query()

  private val index = VectorIndex.values.head
  private val vector = StoredVector("k", Vector(1f), Map.empty)
  private def query(port: VectorPort) = port.query("b", index, Vector(1f), 1, Map.empty)

  test("a query emits VectorQueryDurationMs in milliseconds") {
    val sink = new Recorder
    query(new MeteredVectorPort(new Fake(), sink))
    assertEquals(sink.calls.size, 1)
    val metric = sink.calls.head.head
    assertEquals((metric.name, metric.unit), ("VectorQueryDurationMs", "Milliseconds"))
    assert(metric.value >= 0)
  }

  test("rejected hits emit VectorRejected with their count") {
    val sink = new Recorder
    val rejected = Vector(VectorRejection(None, "bad", 1), VectorRejection(None, "bad", 1))
    query(new MeteredVectorPort(new Fake(() => VectorQueryResult(Vector.empty, rejected)), sink))
    assertEquals(
      sink.calls.flatten.map(m => (m.name, m.value)).toList,
      List(("VectorQueryDurationMs", sink.calls.head.head.value), ("VectorRejected", 2.0))
    )
  }

  test("a transient query failure emits only its duration, then rethrows") {
    val sink = new Recorder
    val port = new MeteredVectorPort(new Fake(() => throw new TransientVectorFailure("x")), sink)
    intercept[TransientVectorFailure](query(port))
    assertEquals(
      sink.calls.flatten.map(_.name).toList,
      List("VectorQueryDurationMs")
    )
  }

  test("a successful put emits VectorWrites with the batch size") {
    val sink = new Recorder
    new MeteredVectorPort(new Fake(), sink).put("b", index, Vector(vector, vector, vector))
    assertEquals(sink.calls.flatten.toList, List(Metric("VectorWrites", 3, "Count")))
  }

  test("only a repeated put of a failed batch counts as a retry") {
    val sink = new Recorder
    var fail = true
    val port = new MeteredVectorPort(
      new Fake(put = () => if fail then throw new TransientVectorFailure("x")),
      sink
    )
    intercept[TransientVectorFailure](port.put("b", index, Vector(vector)))
    assertEquals(sink.calls.flatten.toList, Nil)
    fail = false
    port.put("b", index, Vector(vector))
    assertEquals(
      sink.calls.flatten.toList,
      List(Metric("VectorRetries", 1, "Count"), Metric("VectorWrites", 1, "Count"))
    )
    port.put("b", index, Vector(vector))
    assertEquals(sink.calls.flatten.count(_.name == "VectorRetries"), 1)
  }

  test("put failures emit VectorRejected and never VectorWrites") {
    val rejected = new Recorder
    intercept[RejectedVectorWrite](
      new MeteredVectorPort(new Fake(put = () => throw new RejectedVectorWrite("x")), rejected)
        .put("b", index, Vector(vector, vector))
    )
    assertEquals(rejected.calls.flatten.toList, List(Metric("VectorRejected", 2, "Count")))
  }

  test("a failing sink never changes the vector result") {
    val port = new MeteredVectorPort(new Fake(), _ => throw new IllegalStateException("sink"))
    assertEquals(query(port).matches.size, 0)
  }
