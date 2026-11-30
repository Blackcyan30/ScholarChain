package scholarchain.rag.runtime

import scala.util.control.NonFatal

import scholarchain.core.model.ResearcherMetrics
import scholarchain.rag.semantic.YearWindow
import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.retries.StandardRetryStrategy
import software.amazon.awssdk.services.s3.S3Client

/** P15-T67 test-scope diagnostic for the query service's startup graph load.
  *
  * It calls BoundedGraphReaders.load with the same arguments ProductionRuntime passes and prints
  * the QueryIssue that ProductionRuntime discards. On a failure it then repeats the load step by
  * step to print the first failing step and the exception the load folded into its issue.
  *
  * Read-only: it issues S3 GetObject requests and nothing else. The default replay scope is
  * metrics-only, which runs the same index, manifest, snapshot, metrics and researcher checks as
  * full and skips only the community and graph-path shards.
  */
object QueryLoadDiagnostic:
  val Usage: String =
    "usage: QueryLoadDiagnostic run=<runId> metric=<metricVersion> from=<yearFrom> " +
      "to=<yearTo> snapshot=<snapshotId> uri=<s3 manifest uri> sha=<sha256:hex or hex> " +
      "[scope=metrics-only|full] [clientTimeoutMs=<ms, default 3000 as in production>]"

  final case class Inputs(
      view: GraphScope,
      manifestUri: String,
      manifestSha256: String,
      snapshotId: String,
      replayScope: ReplayScope,
      clientTimeoutMs: Long = DefaultClientTimeoutMs
  )

  /** ProductionRuntime.sdkSettings(3000) for the query S3 client. */
  val DefaultClientTimeoutMs = 3000L

  private val Required = Vector("run", "metric", "from", "to", "snapshot", "uri", "sha")

  def parse(args: Seq[String]): Either[String, Inputs] =
    val pairs = args.map { arg =>
      arg.split("=", 2) match
        case Array(key, value) => Right(key -> value)
        case _                 => Left(s"not a key=value argument: $arg")
    }
    pairs.collectFirst { case Left(error) => error } match
      case Some(error) => Left(error)
      case None        =>
        val values = pairs.collect { case Right(pair) => pair }.toMap
        val unknown = values.keySet -- Required.toSet - "scope" - "clientTimeoutMs"
        val missing = Required.filterNot(values.contains)
        if unknown.nonEmpty then
          Left(s"unknown arguments: ${unknown.toVector.sorted.mkString(", ")}")
        else if missing.nonEmpty then Left(s"missing arguments: ${missing.mkString(", ")}")
        else
          val scope = values.getOrElse("scope", "metrics-only") match
            case "metrics-only" => Right(ReplayScope.MetricsOnly)
            case "full"         => Right(ReplayScope.Full)
            case other          => Left(s"scope must be metrics-only or full, not $other")
          val years = for
            from <- values("from").toIntOption
            to <- values("to").toIntOption
          yield YearWindow(from, to)
          // The service config carries the digest as sha256:<hex>; accept bare hex for convenience.
          val sha = values("sha")
          val digest = if sha.matches("[0-9a-f]{64}") then s"sha256:$sha" else sha
          val timeout = values
            .get("clientTimeoutMs")
            .fold(Option(DefaultClientTimeoutMs))(_.toLongOption)
            .filter(ms => ms >= 200 && ms <= 600000)
          for
            replay <- scope
            clientTimeout <- timeout.toRight("clientTimeoutMs must be 200 to 600000")
            window <- years.toRight("from and to must be whole years")
          yield Inputs(
            GraphScope(values("run"), values("metric"), window),
            values("uri"),
            digest,
            values("snapshot"),
            replay,
            clientTimeout
          )

  def main(args: Array[String]): Unit =
    parse(args.toSeq) match
      case Left(error) =>
        println(s"ARGUMENT ERROR: $error")
        println(Usage)
      case Right(inputs) =>
        val region = sys.env.get("AWS_REGION").filter(_.nonEmpty).getOrElse("us-east-2")
        val client = S3Client
          .builder()
          .region(Region.of(region))
          .overrideConfiguration(clientSettings(inputs.clientTimeoutMs))
          .build()
        try run(client, inputs, line => println(line))
        finally client.close()

  /** Same shape as ProductionRuntime.sdkSettings: whole-call and attempt timeouts, no retries. */
  def clientSettings(timeoutMs: Long): ClientOverrideConfiguration =
    ClientOverrideConfiguration
      .builder()
      .apiCallTimeout(java.time.Duration.ofMillis(timeoutMs))
      .apiCallAttemptTimeout(java.time.Duration.ofMillis(timeoutMs - 100))
      .retryStrategy(StandardRetryStrategy.builder().maxAttempts(1).build())
      .build()

  /** Returns true when the load succeeded. */
  def run(client: S3Client, inputs: Inputs, out: String => Unit): Boolean =
    out(
      s"inputs: view=${inputs.view} snapshot=${inputs.snapshotId} " +
        s"replayScope=${inputs.replayScope} clientTimeoutMs=${inputs.clientTimeoutMs}"
    )
    out(s"inputs: manifestUri=${inputs.manifestUri} manifestSha256=${inputs.manifestSha256}")
    val started = System.nanoTime()
    val result = BoundedGraphReaders.load(
      client,
      inputs.view,
      inputs.manifestUri,
      inputs.manifestSha256,
      Some(inputs.snapshotId),
      inputs.replayScope
    )
    val elapsed = (System.nanoTime() - started) / 1000000
    result match
      case Right(readers) =>
        out(
          s"LOADED replayScope=${readers.replayScope} " +
            s"pathsSupported=${readers.supportsPaths(inputs.view)} elapsedMs=$elapsed"
        )
        true
      case Left(issue) =>
        out(s"FAILED QueryIssue: $issue elapsedMs=$elapsed")
        if !inputs.view.valid then out("note: the view is invalid (run ID, metric label or years)")
        probe(client, inputs, out)
        false

  /** Repeats the load in the order BoundedGraphReaders.load runs it and stops at the first failure.
    * Community and graph-path shards (full scope only) are not probed.
    */
  private def probe(client: S3Client, inputs: Inputs, out: String => Unit): Unit =
    def step[A](name: String)(body: => A): Option[A] =
      try
        val value = body
        out(s"probe ok: $name")
        Some(value)
      catch
        case NonFatal(error) =>
          out(s"probe FAILED at: $name")
          describe(error, out)
          None

    for
      replay <- step("_SUCCESS, _publication-index.ndjson and _load-manifests.ndjson checks") {
        new BoundedGraphExport(client, inputs.view, inputs.manifestUri, inputs.manifestSha256)
      }
      _ <- step("_run-manifest.json run, snapshot and window checks") {
        replay.verifySnapshot(inputs.snapshotId)
      }
      metrics <- step("replay/runtime-metrics shards, decode and view checks") {
        replay
          .records("replay/runtime-metrics", "S3") { (row, _) =>
            val metric = BoundedGraphExport.decode[ResearcherMetrics](row)
            BoundedGraphExport.check(
              CollaborationMetrics.inScope(inputs.view, metric),
              s"researcher metrics differ from the approved graph view: ${metric.researcherId}"
            )
            metric.researcherId
          }
          .getOrElse(
            throw new BoundedGraphExport.InvalidExport("researcher metrics replay is missing")
          )
      }
      _ <- step("replay/runtime-metrics duplicate check") {
        BoundedGraphExport.check(
          metrics.distinct.size == metrics.size,
          "duplicate researcher metrics in graph replay"
        )
      }
    yield out(
      "probe: every probed step passed; the failure is in a step not probed " +
        "(researcher identities, communities or graph paths)"
    )

  private def describe(error: Throwable, out: String => Unit): Unit =
    var current: Throwable = error
    var depth = 0
    while current != null && depth < 5 do
      val detail = current match
        case aws: AwsServiceException =>
          val code = Option(aws.awsErrorDetails()).map(_.errorCode()).orNull
          s" status=${aws.statusCode()} errorCode=$code"
        case _ => ""
      out(s"  cause[$depth]: ${current.getClass.getName}: ${current.getMessage}$detail")
      current = current.getCause
      depth += 1
    error.getStackTrace.take(6).foreach(frame => out(s"    at $frame"))
    error match
      case _: BoundedGraphExport.ExportUnavailable =>
        out("  hint: ExportUnavailable means the 8 minute load deadline or the byte budget ran out")
      case NonFatal(other) if other.getClass.getSimpleName.startsWith("ApiCall") =>
        out(
          "  hint: one GetObject exceeded the client's attempt timeout (clientTimeoutMs - 100) " +
            "or the 120 s per-call cap; the index object is about 34 MB"
        )
      case _ => ()
