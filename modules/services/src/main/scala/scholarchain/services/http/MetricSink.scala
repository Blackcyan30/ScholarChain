package scholarchain.services.http

import java.io.PrintStream
import scala.util.control.NonFatal
import ujson.{Arr, Obj, Str, write}

/** One application metric. The unit is a CloudWatch unit name such as `Count`. */
final case class Metric(name: String, value: Double, unit: String)

/** Receives application metrics. Implementations never throw into the caller. */
trait MetricSink:
  def record(metrics: Vector[Metric]): Unit

object MetricSink:
  /** Drops every metric. */
  val Noop: MetricSink = _ => ()

  /** Metric names the alarms and dashboards in `observability.tf` read. */
  object Names:
    val ApiErrors = "ApiErrors"
    val VectorWrites = "VectorWrites"
    val VectorQueryDurationMs = "VectorQueryDurationMs"
    val VectorRejected = "VectorRejected"
    val VectorRetries = "VectorRetries"

/** CloudWatch embedded metric format on stdout, namespace `ScholarChain`, one `Environment`
  * dimension, the same shape the Neptune interceptor emits. Carries no request data.
  */
final class EmfMetricSink(environmentName: String, out: PrintStream = System.out)
    extends MetricSink:
  override def record(metrics: Vector[Metric]): Unit =
    if metrics.nonEmpty then
      try
        val directive = Obj(
          "Namespace" -> EmfMetricSink.Namespace,
          "Dimensions" -> Arr(Arr("Environment")),
          "Metrics" -> Arr.from(
            metrics.map(m => Obj("Name" -> m.name, "Unit" -> m.unit))
          )
        )
        val line = Obj(
          "_aws" -> Obj(
            "Timestamp" -> ujson.Num(System.currentTimeMillis().toDouble),
            "CloudWatchMetrics" -> Arr(directive)
          ),
          "Environment" -> Str(environmentName)
        )
        metrics.foreach(m => line(m.name) = m.value)
        out.println(write(line))
      catch case NonFatal(_) => () // Telemetry must never alter a response.

object EmfMetricSink:
  val Namespace = "ScholarChain"
