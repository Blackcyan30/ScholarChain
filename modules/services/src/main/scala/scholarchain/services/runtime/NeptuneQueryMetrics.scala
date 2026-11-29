package scholarchain.services.runtime

import scala.util.control.NonFatal
import software.amazon.awssdk.core.interceptor.{
  Context,
  ExecutionAttribute,
  ExecutionAttributes,
  ExecutionInterceptor
}
import software.amazon.awssdk.services.neptunedata.model.ExecuteOpenCypherQueryRequest
import ujson.{Arr, Obj, Str, write}

/** Emit only operation timing and outcome. SDK execution callbacks surround all attempts. */
private[runtime] final class NeptuneQueryMetrics(environmentName: String)
    extends ExecutionInterceptor:
  import NeptuneQueryMetrics.{Directives, StartedAt}

  private val environmentJson = write(Str(environmentName))

  override def beforeExecution(
      context: Context.BeforeExecution,
      attributes: ExecutionAttributes
  ): Unit =
    if context.request().isInstanceOf[ExecuteOpenCypherQueryRequest] then
      attributes.putAttribute(StartedAt, Long.box(System.nanoTime()))

  override def afterExecution(
      context: Context.AfterExecution,
      attributes: ExecutionAttributes
  ): Unit = emit(attributes, errors = 0)

  override def onExecutionFailure(
      context: Context.FailedExecution,
      attributes: ExecutionAttributes
  ): Unit = emit(attributes, errors = 1)

  private def emit(attributes: ExecutionAttributes, errors: Int): Unit =
    Option(attributes.getAttribute(StartedAt)).foreach { started =>
      try
        attributes.putAttribute(StartedAt, null)
        val elapsedMs = (System.nanoTime() - started.longValue()).max(0L) / 1000000.0
        // Keep the epoch milliseconds an integer JSON token even above the 32-bit range.
        val timestamp = System.currentTimeMillis()
        val metadata = s"""{"Timestamp":$timestamp,"CloudWatchMetrics":$Directives}"""
        val sample = s""""QueryDurationMs":$elapsedMs,"QueryErrors":$errors"""
        System.out.println(
          s"""{"_aws":$metadata,"Environment":$environmentJson,$sample}"""
        )
      catch case NonFatal(_) => () // Telemetry must leave the SDK result or exception untouched.
    }

private object NeptuneQueryMetrics:
  val StartedAt = new ExecutionAttribute[java.lang.Long]("ScholarChain.NeptuneQueryStartedAt")
  val Directives = write(
    Arr(
      Obj(
        "Namespace" -> "ScholarChain/Neptune",
        "Dimensions" -> Arr(Arr("Environment")),
        "Metrics" -> Arr(
          Obj("Name" -> "QueryDurationMs", "Unit" -> "Milliseconds"),
          Obj("Name" -> "QueryErrors", "Unit" -> "Count")
        )
      )
    )
  )
