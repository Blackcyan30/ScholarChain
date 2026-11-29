package scholarchain.services.runtime

import java.net.InetSocketAddress
import java.time.Clock
import java.util.concurrent.atomic.AtomicBoolean
import scala.util.control.NonFatal
import scholarchain.services.http.*
import scholarchain.services.query.{QueryService, QuerySessions, QuerySettings}
import scholarchain.services.read.{
  AuditedQueryExecution,
  GraphReader,
  GraphReadService,
  PublishingQueryExecution,
  QueryArchive,
  QueryReadService,
  ReadExecutor
}
import scholarchain.storage.dynamodb.DynamoStore

enum ServiceComponent:
  case Queries, EvidenceAndExplain, Graph

final case class ServiceRuntimeSettings(
    query: QuerySettings = QuerySettings(),
    http: HttpLimits = HttpLimits(),
    httpWorkers: Int = 8,
    readTimeoutMs: Long = 2000,
    graphTimeoutMs: Long = 1500,
    readWorkers: Int = 4,
    readQueue: Int = 16,
    components: Set[ServiceComponent] = ServiceComponent.values.toSet,
    graphWorkers: Int = 4,
    graphQueue: Int = 16,
    graphCircuitFailureThreshold: Int = 3,
    graphCircuitResetMs: Long = 30000,
    metrics: MetricSink = MetricSink.Noop
):
  require(httpWorkers >= 1 && httpWorkers <= 32, "invalid HTTP worker count")
  require(readTimeoutMs >= 1 && readTimeoutMs <= 5000, "invalid read timeout")
  require(graphTimeoutMs >= 1 && graphTimeoutMs <= 5000, "invalid graph timeout")
  require(readWorkers >= 1 && readWorkers <= 32, "invalid read worker count")
  require(readQueue >= 1 && readQueue <= 128, "invalid read queue capacity")
  require(graphWorkers >= 1 && graphWorkers <= 32, "invalid graph worker count")
  require(graphQueue >= 1 && graphQueue <= 128, "invalid graph queue capacity")
  require(
    graphCircuitFailureThreshold >= 1 && graphCircuitFailureThreshold <= 100,
    "invalid graph circuit threshold"
  )
  require(graphCircuitResetMs >= 1 && graphCircuitResetMs <= 900000, "invalid graph circuit reset")

final class ServiceApplication private[runtime] (
    val dispatcher: ApiDispatcher,
    closeResources: () => Unit
) extends AutoCloseable:
  private val closed = new AtomicBoolean()
  override def close(): Unit = if closed.compareAndSet(false, true) then closeResources()

final class ServiceRuntime private (transport: JdkHttpTransport, application: ServiceApplication)
    extends AutoCloseable:
  def address: InetSocketAddress = transport.address
  private val closed = new AtomicBoolean()
  override def close(): Unit =
    if closed.compareAndSet(false, true) then
      try transport.close()
      finally application.close()

object ServiceRuntime:
  def start(
      bind: InetSocketAddress,
      execution: AuditedQueryExecution,
      store: DynamoStore,
      graph: GraphReader,
      authorization: Authorization,
      operations: Operations,
      cursorKey: Array[Byte],
      settings: ServiceRuntimeSettings = ServiceRuntimeSettings()
  ): ServiceRuntime =
    bindApplication(
      bind,
      application(execution, store, graph, authorization, operations, cursorKey, settings),
      settings.httpWorkers
    )

  private[runtime] def bindApplication(
      bind: InetSocketAddress,
      app: ServiceApplication,
      httpWorkers: Int
  ): ServiceRuntime =
    try new ServiceRuntime(JdkHttpTransport.start(bind, app.dispatcher, httpWorkers), app)
    catch
      case NonFatal(error) =>
        app.close()
        throw error

  def application(
      execution: AuditedQueryExecution,
      store: DynamoStore,
      graph: GraphReader,
      authorization: Authorization,
      operations: Operations,
      cursorKey: Array[Byte],
      settings: ServiceRuntimeSettings = ServiceRuntimeSettings()
  ): ServiceApplication =
    queryApplication(
      execution,
      store,
      authorization,
      operations,
      settings,
      Some(graph -> cursorKey)
    )

  private[runtime] def queryApplication(
      execution: AuditedQueryExecution,
      store: DynamoStore,
      authorization: Authorization,
      operations: Operations,
      settings: ServiceRuntimeSettings,
      graph: Option[(GraphReader, Array[Byte])] = None
  ): ServiceApplication =
    val readers = new ReadExecutor(settings.readWorkers, settings.readQueue, "archive")
    val writers = new ReadExecutor(settings.readWorkers, settings.readQueue, "publish")
    val graphReads =
      graph.map(_ => new ReadExecutor(settings.graphWorkers, settings.graphQueue, "graph"))
    val archive = new QueryArchive(store)
    lazy val queries: QueryService = new QueryService(
      new PublishingQueryExecution(
        execution,
        archive,
        writers,
        settings.readTimeoutMs,
        (id, context) => queries.artifactState(id, context)
      ),
      store,
      settings.query,
      metrics = settings.metrics
    )
    def close(): Unit =
      queries.close()
      readers.close()
      writers.close()
      graphReads.foreach(_.close())

    try
      val reads =
        new QueryReadService(archive, queries.artifactState, readers, settings.readTimeoutMs)
      val graphApi = graph.zip(graphReads).map { case ((reader, cursorKey), executor) =>
        graphService(reader, executor, cursorKey, settings)
      }
      val dispatcher = new ApiDispatcher(
        Some(queries),
        Some(reads),
        graphApi,
        Some(reads),
        componentAccess(authorization, settings),
        operations,
        settings.http,
        settings.metrics
      )
      new ServiceApplication(dispatcher, () => close())
    catch
      case NonFatal(error) =>
        close()
        throw error

  private[runtime] def graphApplication(
      graph: GraphReader,
      authorization: Authorization,
      operations: Operations,
      cursorKey: Array[Byte],
      settings: ServiceRuntimeSettings
  ): ServiceApplication =
    val graphReads = new ReadExecutor(settings.graphWorkers, settings.graphQueue, "graph")
    try
      val graphApi = graphService(graph, graphReads, cursorKey, settings)
      new ServiceApplication(
        new ApiDispatcher(
          None,
          None,
          Some(graphApi),
          None,
          authorization,
          operations,
          settings.http,
          settings.metrics
        ),
        () => graphReads.close()
      )
    catch
      case NonFatal(error) =>
        graphReads.close()
        throw error

  private def graphService(
      graph: GraphReader,
      graphReads: ReadExecutor,
      cursorKey: Array[Byte],
      settings: ServiceRuntimeSettings
  ): GraphReadService =
    new GraphReadService(
      graph,
      graphReads,
      cursorKey,
      settings.graphTimeoutMs,
      circuitFailureThreshold = settings.graphCircuitFailureThreshold,
      circuitResetMs = settings.graphCircuitResetMs
    )

  private[runtime] def evidenceApplication(
      store: DynamoStore,
      authorization: Authorization,
      operations: Operations,
      settings: ServiceRuntimeSettings,
      clock: Clock = Clock.systemUTC()
  ): ServiceApplication =
    val executor = new ReadExecutor(settings.readWorkers, settings.readQueue, "archive")
    val sessionCircuit = new DependencyCircuit(3, 30000, clock)
    val evidenceCircuit = new DependencyCircuit(3, 30000, clock)
    // The shorter transport probe can observe cooldowns without claiming a traffic permit.
    val guardedOperations = operations.copy(ready =
      () =>
        !sessionCircuit.coolingDown && !evidenceCircuit.coolingDown &&
          ReadExecutor.dependency(operations.ready()).getOrElse(false)
    )
    try
      val reads = new QueryReadService(
        new QueryArchive(store, Some(evidenceCircuit)),
        QuerySessions.readArtifactState(store, sessionCircuit),
        executor,
        settings.readTimeoutMs
      )
      val dispatcher = new ApiDispatcher(
        None,
        Some(reads),
        None,
        Some(reads),
        authorization,
        guardedOperations,
        settings.http,
        settings.metrics
      )
      new ServiceApplication(dispatcher, () => executor.close())
    catch
      case NonFatal(error) =>
        executor.close()
        throw error

  private def componentAccess(
      delegate: Authorization,
      settings: ServiceRuntimeSettings
  ): Authorization =
    new Authorization:
      override def challenge: String = delegate.challenge

      override def authorize(credentials: String, route: RouteAccess): Either[ApiError, Caller] =
        val component = route match
          case RouteAccess.Query | RouteAccess.Job | RouteAccess.JobResult =>
            Some(ServiceComponent.Queries)
          case RouteAccess.Evidence | RouteAccess.QueryEvidence | RouteAccess.Explain =>
            Some(ServiceComponent.EvidenceAndExplain)
          case RouteAccess.GraphNode | RouteAccess.GraphNeighbors => Some(ServiceComponent.Graph)
          case RouteAccess.Metrics                                => None
        if component.forall(settings.components.contains) then
          delegate.authorize(credentials, route)
        else Left(ApiError.NotFound)
