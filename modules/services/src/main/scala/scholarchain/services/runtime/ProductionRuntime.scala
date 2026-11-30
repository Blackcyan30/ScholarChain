package scholarchain.services.runtime

import java.time.{Clock, Duration}
import scala.util.control.NonFatal
import scholarchain.rag.runtime.*
import scholarchain.rag.semantic.{
  ContextLimits,
  EmbeddingModelVersion,
  SemanticRetrieval,
  TextScope
}
import scholarchain.services.http.{EmfMetricSink, Operations}
import scholarchain.services.query.QuerySettings
import scholarchain.storage.dynamodb.{AwsDynamoPort, DynamoStore, Table, TableKey}
import scholarchain.storage.embeddings.{
  AwsEmbeddingQueue,
  BatchLimits,
  BedrockEmbeddingConfig,
  BedrockTitanEmbedder,
  EmbeddingBatch,
  S3BoundedTextReader
}
import scholarchain.storage.s3.S3ObjectStore
import scholarchain.storage.vectors.{AwsVectorPort, VectorIndex, VectorPolicy, VectorStore}
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.retries.StandardRetryStrategy
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.sqs.SqsClient

/** The ECS task role supplies SDK credentials. All resource identifiers come from deployment
  * config.
  */
private[runtime] object ProductionRuntime:
  private[runtime] def evidenceSettings(environmentName: String) = ServiceRuntimeSettings(
    components = Set(ServiceComponent.EvidenceAndExplain),
    metrics = new EmfMetricSink(environmentName)
  )
  private[runtime] def graphSettings(environmentName: String) = ServiceRuntimeSettings(
    components = Set(ServiceComponent.Graph),
    metrics = new EmfMetricSink(environmentName)
  )
  private[runtime] def querySettings(environmentName: String, workerCount: Int) =
    ServiceRuntimeSettings(
      components = Set(ServiceComponent.Queries, ServiceComponent.EvidenceAndExplain),
      query = QuerySettings(workerCount = workerCount),
      metrics = new EmfMetricSink(environmentName)
    )

  def start(config: ServiceConfig): Either[StartupIssue, Unit] =
    val resources = new Resources
    try
      val region = config.region
      config.binding match
        case binding: ServiceBinding.Query          => bindQuery(config, binding, resources)
        case ServiceBinding.Graph(http, graph, key) =>
          val browser = graphBrowser(neptune(config, graph, resources), graph)
          val reader = new ProductionGraph(browser)
          val readiness = Operations(() => reader.ready(graph.tenants.keysIterator))
          val settings = graphSettings(config.environmentName)
          bind(
            http,
            ServiceRuntime
              .graphApplication(reader, http.authorization, readiness, key, settings),
            settings,
            resources
          )
        case ServiceBinding.Evidence(http) =>
          val store = dynamo(region, http.dynamoTables, resources)
          val settings = evidenceSettings(config.environmentName)
          val app = ServiceRuntime.evidenceApplication(
            store,
            http.authorization,
            dynamoReadiness(store),
            settings
          )
          bind(http, app, settings, resources)
        case binding: ServiceBinding.Worker => bindWorker(config, binding, resources)
      Runtime.getRuntime.addShutdownHook(
        new Thread(() => resources.close(), "scholarchain-service-shutdown")
      )
      Right(())
    catch
      case failure: InvalidPublication =>
        System.err.println(invalidPublicationLine(failure))
        resources.close()
        Left(StartupIssue.InvalidGraphPublication)
      case NonFatal(_) =>
        resources.close()
        Left(StartupIssue.StartupFailed)

  private def bindQuery(
      config: ServiceConfig,
      binding: ServiceBinding.Query,
      resources: Resources
  ): Unit =
    val region = config.region
    val store = dynamo(region, binding.http.dynamoTables, resources)
    val s3 = resources.add(
      S3Client.builder().region(region).overrideConfiguration(sdkSettings(3000)).build()
    )
    val graph = neptune(config, binding.graph, resources)
    val reader = new S3BoundedTextReader(s3)
    val vectors = vectorStore(region, binding.vectors, config.environmentName, resources)
    val embedder = embedding(region, binding.vectors, resources, None)
    val model = AnswerModels.create(
      config.region,
      binding,
      [A <: AutoCloseable] => (resource: A) => resources.add(resource)
    )
    val assets = SynthesisAssets
      .loadPackaged(getClass.getClassLoader)
      .fold(_ => throw new IllegalStateException("missing synthesis resources"), identity)
    val synthesis =
      new AnswerSynthesisAgent(model, assets, SynthesisLimits(maxOutputTokens = binding.maxTokens))
    val audit = new DynamoQueryAuditWriter(store)
    val planner = new QueryPlanner(java.time.Year.now(Clock.systemUTC()).getValue)
    val evidence = new EvidenceBuilder(
      EvidenceLimits(maxItems = 100, maxBytes = 160 * 1024, maxMillis = 1000)
    )
    val embedModel = EmbeddingModelVersion(binding.vectors.model, "v2", binding.vectors.dimension)
    System.err.println(replayScopeLine(binding.graph.replayScope))
    val tenants = binding.graph.tenants.view.mapValues { scope =>
      val publication = scope.publication.getOrElse(throw new InvalidPublication)
      val ports = BoundedGraphReaders
        .load(
          s3,
          scope.views.default,
          publication.uri,
          publication.sha256,
          Some(scope.snapshotId),
          binding.graph.replayScope
        )
        .fold(issue => throw new InvalidPublication(Some(issue)), identity)
      val uri = java.net.URI.create(publication.uri)
      val prefix = uri.getRawPath.stripPrefix("/").stripSuffix("_load-manifests.ndjson") + "texts/"
      val retrieval = new SemanticRetrieval(
        vectors,
        reader,
        TextScope(binding.vectors.ragBucket, prefix),
        ContextLimits(8192, 2048, 64)
      )
      val semantic = new IndexedWorkflowSemantic(
        new SemanticContextAgent(retrieval),
        embedder,
        embedModel,
        VectorIndex.values.toSet,
        approvedRunId = Some(scope.views.default.runId)
      )
      val resolver = new ResearcherResolver(ports.identity)
      val metrics = new CollaborationMetrics(ports.metrics)
      val pathReader = new NeptunePathReader(graph, ports.pathSupport)
      val paths = new PathFinder(new PathReader:
        def read(selection: PathSelection): Either[QueryIssue, Vector[CollaborationPath]] =
          if ports.supportsPaths(selection.scope) then pathReader.read(selection)
          else Left(QueryIssue.Unsupported(pathUnavailable(ports.replayScope))))
      val communities = new CommunityAnalyst(ports.communities)
      def workflow(context: Option[WorkflowSemantic]): QueryWorkflow = new QueryWorkflow(
        planner,
        resolver,
        metrics,
        paths,
        communities,
        context,
        evidence,
        synthesis,
        audit,
        scope.views
      )
      QueryTenant(scope, workflow(None), workflow(Some(semantic)))
    }.toMap
    val query = new ProductionQuery(tenants)
    val settings = querySettings(config.environmentName, binding.maxInFlight)
    val app = ServiceRuntime.queryApplication(
      query,
      store,
      binding.http.authorization,
      dynamoReadiness(store),
      settings
    )
    bind(binding.http, app, settings, resources)

  private def bindWorker(
      config: ServiceConfig,
      binding: ServiceBinding.Worker,
      resources: Resources
  ): Unit =
    val region = config.region
    val store = dynamo(region, binding.dynamoTables, resources)
    val s3 = resources.add(
      S3Client.builder().region(region).overrideConfiguration(sdkSettings(3000)).build()
    )
    val vectors = vectorStore(region, binding.vectors, config.environmentName, resources)
    val embedder = workerEmbedding(binding, resources)
    val sqs = resources.add(
      SqsClient.builder().region(region).overrideConfiguration(sdkSettings(15000)).build()
    )
    val batch = new EmbeddingBatch(
      new S3ObjectStore(s3),
      new S3BoundedTextReader(s3),
      store,
      vectors,
      embedder,
      Set(binding.vectors.ragBucket),
      BatchLimits(maxJobs = EmbeddingWorker.JobsPerSlice, maxTextBytes = 8192, maxAttempts = 3)
    )
    val queue = new AwsEmbeddingQueue(sqs, binding.queue)
    val evidence = new ShardEvidence(
      () => embedder.attemptsPerRegion(),
      () => embedder.deniedPerRegion(),
      () => embedder.unhealthyRegions()
    )
    resources.add(
      EmbeddingWorker.start(
        queue,
        (manifest, beforeBatch) =>
          try
            batch.runLoadManifestBatched(
              manifest,
              EmbeddingWorker.MaxShardBytes,
              EmbeddingWorker.MaxShardJobs,
              beforeBatch
            )
          finally System.err.println(evidence.line(manifest.runId))
      )
    )

  private def bind(
      http: HttpConfig,
      app: ServiceApplication,
      settings: ServiceRuntimeSettings,
      resources: Resources
  ): Unit =
    resources.add(ServiceRuntime.bindApplication(http.bind, app, settings.httpWorkers))
    ()

  private def graphBrowser(client: NeptunedataClient, config: GraphConfig): NeptuneGraphBrowser =
    new NeptuneGraphBrowser(client, config.tenants.view.mapValues(_.views.default.runId).toMap)

  private def neptune(
      config: ServiceConfig,
      graph: GraphConfig,
      resources: Resources
  ): NeptunedataClient =
    resources.add(
      NeptunedataClient
        .builder()
        .region(config.region)
        .endpointOverride(graph.endpoint)
        .overrideConfiguration(
          sdkSettings(2000)
            .toBuilder()
            .addExecutionInterceptor(new NeptuneQueryMetrics(config.environmentName))
            .build()
        )
        .build()
    )

  private def dynamo(
      region: Region,
      tables: Map[Table, String],
      resources: Resources
  ): DynamoStore =
    val client = resources.add(
      DynamoDbClient.builder().region(region).overrideConfiguration(sdkSettings(1000)).build()
    )
    new DynamoStore(new AwsDynamoPort(client, tables))

  private def dynamoReadiness(store: DynamoStore): Operations = Operations(() =>
    store.read(TableKey.querySession("service-readiness", "probe"))
    store.read(TableKey.evidenceBundle("service-readiness", "probe"))
    true
  )

  /** Query path: one attempt, no pacing. Worker path: five paced attempts under a 60 s deadline. */
  private[runtime] def embeddingConfig(
      config: VectorConfig,
      workerRpm: Option[Int]
  ): BedrockEmbeddingConfig =
    workerRpm match
      case None =>
        BedrockEmbeddingConfig(
          modelId = config.model,
          dimensions = config.dimension,
          maxAttempts = 1,
          callTimeoutMillis = QueryEmbeddingTimeoutMs,
          maxRequestsPerMinute = 0
        )
      case Some(rpm) =>
        BedrockEmbeddingConfig(
          modelId = config.model,
          dimensions = config.dimension,
          maxAttempts = 5,
          initialBackoffMillis = 500,
          maxBackoffMillis = 8000,
          totalDeadlineMillis = WorkerEmbedDeadlineMs,
          callTimeoutMillis = 8000,
          maxRequestsPerMinute = rpm
        )

  /** 8 jobs per slice times this must stay within the 150 s slice budget. */
  private[runtime] val WorkerEmbedDeadlineMs = 17000L

  private[runtime] val QueryEmbeddingTimeoutMs = 2500L
  private[runtime] val WorkerEmbeddingTimeoutMs = 10000L

  private[runtime] def pathUnavailable(scope: ReplayScope): String =
    if scope == ReplayScope.MetricsOnly then "not loaded (metrics-only replay scope)"
    else "no approved path view for this window"

  private[runtime] def replayScopeLine(scope: ReplayScope): String =
    ujson.write(ujson.Obj("event" -> "graph_replay_scope", "replayScope" -> scope.toString))

  /** One structured evidence line per shard with the change since the previous line, so lines sum
    * without double counting. Counters only, never a text or a secret.
    */
  private[runtime] final class ShardEvidence(
      attempts: () => Map[String, Long],
      denied: () => Map[String, Long],
      unhealthy: () => Set[String]
  ):
    private var lastAttempts = Map.empty[String, Long]
    private var lastDenied = Map.empty[String, Long]

    private def delta(now: Map[String, Long], before: Map[String, Long]) =
      ujson.Obj.from(
        now.toSeq.sortBy(_._1).map((k, v) => k -> ujson.Num((v - before.getOrElse(k, 0L)).toDouble))
      )

    def line(runId: String): String = synchronized {
      val a = attempts()
      val d = denied()
      val out = ujson.Obj(
        "event" -> "embedding_attempts_per_region",
        "runId" -> runId,
        "attemptsPerRegion" -> delta(a, lastAttempts),
        "deniedPerRegion" -> delta(d, lastDenied),
        "unhealthyRegions" -> ujson.Arr.from(unhealthy().toSeq.sorted.map(ujson.Str(_)))
      )
      lastAttempts = a
      lastDenied = d
      ujson.write(out)
    }

  /** Worker embedder: one client and pacer per configured region; the rate is per region. */
  private[runtime] def workerEmbedding(
      binding: ServiceBinding.Worker,
      resources: Resources
  ): BedrockTitanEmbedder =
    resources.add(
      BedrockTitanEmbedder.createMultiRegion(
        name =>
          BedrockRuntimeClient
            .builder()
            .region(Region.of(name))
            .overrideConfiguration(sdkSettings(WorkerEmbeddingTimeoutMs)),
        binding.embeddingRegions,
        embeddingConfig(binding.vectors, Some(binding.embeddingRpm))
      )
    )

  private[runtime] def embedding(
      region: Region,
      config: VectorConfig,
      resources: Resources,
      workerRpm: Option[Int]
  ): BedrockTitanEmbedder =
    val timeout = if workerRpm.isDefined then WorkerEmbeddingTimeoutMs else QueryEmbeddingTimeoutMs
    resources.add(
      BedrockTitanEmbedder.create(
        BedrockRuntimeClient.builder().region(region).overrideConfiguration(sdkSettings(timeout)),
        embeddingConfig(config, workerRpm)
      )
    )

  private def vectorStore(
      region: Region,
      config: VectorConfig,
      environmentName: String,
      resources: Resources
  ): VectorStore =
    val client = resources.add(
      S3VectorsClient.builder().region(region).overrideConfiguration(sdkSettings(1500)).build()
    )
    val filters = Set(
      "embeddingModel",
      "vectorSchemaVersion",
      "runId",
      "windowStartYear",
      "windowEndYear",
      "researcherId",
      "communityId",
      "topicId",
      "institutionId",
      "workId",
      "venueId",
      "startResearcherId",
      "endResearcherId"
    )
    new VectorStore(
      new MeteredVectorPort(new AwsVectorPort(client), new EmfMetricSink(environmentName)),
      config.bucket,
      VectorPolicy(
        batchSize = 8,
        metadataBytes = 2048,
        dimension = config.dimension,
        maxAttempts = 1,
        maxTopK = 50,
        maxRequestBytes = 512 * 1024,
        filterFields = filters
      )
    )

  private[runtime] def sdkSettings(timeoutMs: Long): ClientOverrideConfiguration =
    ClientOverrideConfiguration
      .builder()
      .apiCallTimeout(Duration.ofMillis(timeoutMs))
      .apiCallAttemptTimeout(Duration.ofMillis(timeoutMs - 100))
      .retryStrategy(StandardRetryStrategy.builder().maxAttempts(1).build())
      .build()

  private[runtime] final class Resources:
    private var owned = List.empty[AutoCloseable]

    def add[A <: AutoCloseable](resource: A): A =
      owned = resource :: owned
      resource

    def close(): Unit = owned.foreach { resource =>
      try resource.close()
      catch case NonFatal(_) => ()
    }

  private[runtime] final class InvalidPublication(val issue: Option[QueryIssue])
      extends RuntimeException(issue.map(_.toString).orNull):
    def this() = this(None)

  /** One structured startup-failure line: the issue kind and message, never a secret. */
  private[runtime] def invalidPublicationLine(failure: InvalidPublication): String =
    val (kind, message) = failure.issue match
      case Some(QueryIssue.InvalidRequest(m)) => ("InvalidRequest", m)
      case Some(QueryIssue.Unsupported(m))    => ("Unsupported", m)
      case Some(QueryIssue.InvalidData(m))    => ("InvalidData", m)
      case Some(QueryIssue.Unavailable(m))    => ("Unavailable", m)
      case None                               => ("MissingPublication", "no approved publication")
    ujson.write(
      ujson.Obj(
        "event" -> "graph_publication_load_failed",
        "issueKind" -> kind,
        "message" -> message
      )
    )
