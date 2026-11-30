package scholarchain.services.runtime

import java.net.URI
import java.time.Duration
import java.util.concurrent.{FutureTask, TimeUnit, TimeoutException}
import scala.util.Using
import scala.util.control.NonFatal
import scholarchain.storage.dynamodb.{
  AwsDynamoPort,
  DynamoPort,
  DynamoStore,
  StoredItem,
  Table,
  TableKey
}
import scholarchain.storage.neptune.{
  NeptuneLoadCounters,
  SparkNeptuneLoad,
  SparkNeptuneLoadResult,
  SubmitOutcome
}
import software.amazon.awssdk.auth.credentials.{
  AnonymousCredentialsProvider,
  AwsCredentialsProvider,
  ContainerCredentialsProvider
}
import software.amazon.awssdk.core.{SdkRequest, SdkResponse}
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.core.interceptor.{Context, ExecutionAttributes, ExecutionInterceptor}
import software.amazon.awssdk.retries.StandardRetryStrategy
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.{
  GetLoaderJobStatusResponse,
  StartLoaderJobResponse
}
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.{GetObjectRequest, ListObjectsV2Request}

/** Private one-shot task using the approved deployment pins. It never starts an HTTP listener. */
private[runtime] object NeptuneLoadCommand:
  final case class Result(exitCode: Int, document: ujson.Obj)

  def run(validArguments: Boolean, environment: Map[String, String]): Result =
    if !validArguments then outcome(1, "invalid-config")
    else
      NeptuneLoadConfig.read(environment) match
        case Some(config) => boundedAdvance(config)
        case None         => outcome(1, "invalid-config")

  private val LoadId = "[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}".r

  private def boundedAdvance(config: NeptuneLoadConfig): Result =
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(config.maxSeconds)
    val advance = new FutureTask[Result](() => load(config, deadline))
    val worker = new Thread(advance, "scholarchain-neptune-load")
    worker.setDaemon(true)
    worker.start()
    try advance.get(config.maxSeconds, TimeUnit.SECONDS)
    catch
      case _: TimeoutException =>
        advance.cancel(true)
        outcome(1, "timed-out")
      case _: InterruptedException =>
        advance.cancel(true)
        Thread.currentThread().interrupt()
        outcome(1, "interrupted")
      case NonFatal(_) => outcome(1, "failed")

  private def load(config: NeptuneLoadConfig, deadline: Long): Result = Using
    .Manager { use =>
      val credentials: AwsCredentialsProvider = config.fixtureEndpoint match
        case Some(_) => AnonymousCredentialsProvider.create()
        case None    => use(ContainerCredentialsProvider.builder().build())
      val region = NeptuneLoadConfig.region
      val guard = new BeforeDeadline(deadline)
      val settings = ClientOverrideConfiguration
        .builder()
        .apiCallTimeout(Duration.ofSeconds(4))
        .apiCallAttemptTimeout(Duration.ofSeconds(3))
        .retryStrategy(StandardRetryStrategy.builder().maxAttempts(1).build())
        .addExecutionInterceptor(guard)
        .build()
      val s3Settings = settings
        .toBuilder()
        .apiCallTimeout(Duration.ofSeconds(config.s3CallSeconds))
        .apiCallAttemptTimeout(Duration.ofSeconds(config.s3AttemptSeconds))
        .addExecutionInterceptor(new S3ExpectedOwner(config.accountId))
        .build()
      val s3 = use(
        S3Client
          .builder()
          .region(region)
          .credentialsProvider(credentials)
          .endpointOverride(
            config.fixtureEndpoint.getOrElse(URI.create(s"https://s3.${region.id()}.amazonaws.com"))
          )
          .forcePathStyle(true)
          .overrideConfiguration(s3Settings)
          .build()
      )
      val dynamo = use(
        DynamoDbClient
          .builder()
          .region(region)
          .credentialsProvider(credentials)
          .endpointOverride(
            config.fixtureEndpoint
              .getOrElse(URI.create(s"https://dynamodb.${region.id()}.amazonaws.com"))
          )
          .overrideConfiguration(settings)
          .build()
      )
      val neptune = use(
        NeptunedataClient
          .builder()
          .region(region)
          .credentialsProvider(credentials)
          .endpointOverride(config.fixtureEndpoint.getOrElse(config.writerEndpoint))
          .overrideConfiguration(neptuneSettings(config, settings))
          .build()
      )
      val ledger = new DynamoStore(
        new ClusterLedger(new AwsDynamoPort(dynamo, config.tables), config.ledgerPrefix)
      )
      val result =
        new SparkNeptuneLoad(neptune, s3, ledger, config.bulkRole).advance(config.approval)
      receipt(config, result)
    }
    .getOrElse(outcome(1, "failed"))

  /** One attempt, but long enough for the loader to acknowledge a submit. */
  private[runtime] def neptuneSettings(
      config: NeptuneLoadConfig,
      base: ClientOverrideConfiguration
  ): ClientOverrideConfiguration =
    base
      .toBuilder()
      .apiCallTimeout(Duration.ofSeconds(config.neptuneCallSeconds))
      .apiCallAttemptTimeout(Duration.ofSeconds(config.neptuneAttemptSeconds))
      .addExecutionInterceptor(new LoaderResponses)
      .build()

  private def outcome(code: Int, name: String): Result =
    Result(code, ujson.Obj("schemaVersion" -> 1, "outcome" -> name))

  private def receipt(config: NeptuneLoadConfig, value: SparkNeptuneLoadResult): Result =
    import SparkNeptuneLoadResult.*

    def describe(code: Int, name: String): Result =
      val result = outcome(code, name)
      result.document("runId") = ujson.Str(config.approval.runId)
      result.document("exportUri") = ujson.Str(config.approval.exportUri)
      result.document("clusterResourceId") = ujson.Str(config.clusterResourceId)
      result.document("publicationIndexHash") = ujson.Str(config.approval.publicationIndexHash)
      result.document("loadManifestsHash") = ujson.Str(config.approval.loadManifestsHash)
      result

    def loadResult(code: Int, name: String, id: String, status: String): Result =
      require(LoadId.matches(id))
      val result = describe(code, name)
      result.document("loadId") = ujson.Str(id)
      result.document("loadStatus") = ujson.Str(status)
      result

    value match
      case Held(SubmitOutcome.InProgress) => describe(4, "held-in-progress")
      case Held(SubmitOutcome.Conflict)   => describe(4, "held-conflict")
      case Held(SubmitOutcome.Unknown)    => describe(4, "held-unknown")
      case Held(_)                        => outcome(1, "failed")
      case Pending(id, status)            => loadResult(3, "pending", id, status)
      case Rejected(id, status, counters) =>
        val result = loadResult(4, "rejected", id, status)
        counters.foreach(value => result.document("counters") = counts(value))
        result
      case Verified(id, source, approvedRows, counters) =>
        val result = loadResult(0, "verified", id, "LOAD_COMPLETED")
        result.document("sourceUri") = ujson.Str(source)
        result.document("approvedRows") = number(approvedRows)
        result.document("counters") = counts(counters)
        result

  private def number(value: Long): ujson.Num =
    require(value >= 0 && value <= 9007199254740991L)
    ujson.Num(value.toDouble)

  private def counts(count: NeptuneLoadCounters): ujson.Obj = ujson.Obj(
    "totalRecords" -> number(count.totalRecords),
    "totalDuplicates" -> number(count.totalDuplicates),
    "parsingErrors" -> number(count.parsingErrors),
    "datatypeMismatchErrors" -> number(count.datatypeMismatchErrors),
    "insertErrors" -> number(count.insertErrors)
  )

  private final class BeforeDeadline(deadline: Long) extends ExecutionInterceptor:
    override def beforeExecution(
        context: Context.BeforeExecution,
        attrs: ExecutionAttributes
    ): Unit =
      require(
        System.nanoTime() - deadline < 0 && !Thread.currentThread().isInterrupted,
        "loader deadline expired"
      )

  private final class S3ExpectedOwner(account: String) extends ExecutionInterceptor:
    override def modifyRequest(
        context: Context.ModifyRequest,
        attrs: ExecutionAttributes
    ): SdkRequest =
      context.request() match
        case request: GetObjectRequest => request.toBuilder().expectedBucketOwner(account).build()
        case request: ListObjectsV2Request =>
          request.toBuilder().expectedBucketOwner(account).build()
        case _ => throw new IllegalStateException("unexpected loader object-store operation")

  private final class LoaderResponses extends ExecutionInterceptor:
    override def modifyResponse(
        context: Context.ModifyResponse,
        attrs: ExecutionAttributes
    ): SdkResponse =
      val response = context.response()
      response match
        case start: StartLoaderJobResponse =>
          requireHttpOk(context)
          val id = Option(start.payload()).flatMap(payload => Option(payload.get("loadId")))
          // A malformed success is ambiguous after sending the POST. Fail before the
          // facade can persist a submitted ID so the durable reservation becomes unknown.
          require(
            start.status() == "200 OK" && id.exists(LoadId.matches),
            "malformed Neptune load acknowledgement"
          )
        case status: GetLoaderJobStatusResponse =>
          requireHttpOk(context)
          rejectContradictoryCompletion(status)
        case _ => ()
      response

    private def requireHttpOk(context: Context.ModifyResponse): Unit =
      require(context.httpResponse().statusCode() == 200, "unexpected Neptune response code")

    private def rejectContradictoryCompletion(status: GetLoaderJobStatusResponse): Unit =
      // The facade checks the envelope, source and counters. Failed feed details can
      // contradict an otherwise clean overall summary.
      for
        payload <- Option(status.payload()).filter(_.isMap())
        fields = payload.asMap()
        overall <- Option(fields.get("overallStatus")).filter(_.isMap())
        state <- Option(overall.asMap().get("status")).filter(_.isString())
        if state.asString() == "LOAD_COMPLETED" && fields.containsKey("failedFeeds")
      do
        val feeds = fields.get("failedFeeds")
        require(
          feeds != null && feeds.isList() && feeds.asList().isEmpty,
          "Neptune completion has contradictory failed feed details"
        )

  private final class ClusterLedger(port: DynamoPort, prefix: String) extends DynamoPort:
    private def scoped(key: TableKey): TableKey =
      require(key.table == Table.ArtifactRegistry && key.sort == "neptune-load-submission-v1")
      require(key.partition.matches("neptune:[0-9a-f]{64}"))
      TableKey.artifact(prefix + key.partition.stripPrefix("neptune:"), key.sort)

    override def get(key: TableKey): Option[StoredItem] =
      port.get(scoped(key)).map(_.copy(key = key))

    override def putIfAbsent(item: StoredItem): Boolean =
      port.putIfAbsent(item.copy(key = scoped(item.key)))

    override def putIfRevision(item: StoredItem, expected: Long): Boolean =
      port.putIfRevision(item.copy(key = scoped(item.key)), expected)
