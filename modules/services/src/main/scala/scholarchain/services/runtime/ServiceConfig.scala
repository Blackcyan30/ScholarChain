package scholarchain.services.runtime

import java.net.{InetSocketAddress, URI}
import java.nio.charset.StandardCharsets.{US_ASCII, UTF_8}
import java.security.MessageDigest
import java.util.HexFormat
import scala.util.control.NonFatal
import scholarchain.core.ids.StableIds
import scholarchain.rag.runtime.{
  AnswerProvider,
  ApprovedGraphViews,
  GraphScope,
  MantleAnswerConfig,
  MantleTokenParameter,
  ReplayScope
}
import scholarchain.rag.semantic.YearWindow
import scholarchain.services.http.{ApiError, Authorization, Caller, HttpJson, RouteAccess}
import scholarchain.storage.dynamodb.Table
import scholarchain.storage.embeddings.EmbeddingRegions
import software.amazon.awssdk.regions.Region

private[runtime] enum StartupIssue(val message: String):
  case InvalidComponent extends StartupIssue("Invalid SCHOLARCHAIN_COMPONENT.")
  case InvalidRegion extends StartupIssue("Invalid AWS_REGION.")
  case InvalidPort extends StartupIssue("Invalid SCHOLARCHAIN_PORT.")
  case InvalidApiConfig extends StartupIssue("Invalid SCHOLARCHAIN_API_CONFIG.")
  case InvalidGraphConfig extends StartupIssue("Invalid Neptune endpoint or graph configuration.")
  case InvalidModelConfig extends StartupIssue("Invalid answer or embedding model configuration.")
  case UnknownAnswerProvider
      extends StartupIssue(
        "Unknown SCHOLARCHAIN_ANSWER_PROVIDER; use bedrock-converse or bedrock-mantle."
      )
  case InvalidAnswerModelForProvider
      extends StartupIssue("SCHOLARCHAIN_ANSWER_MODEL is not in the form its provider expects.")
  case UnsupportedMantleAuth
      extends StartupIssue(
        "SCHOLARCHAIN_MANTLE_AUTH supports only sigv4; api-key is not available."
      )
  case InvalidVectorConfig extends StartupIssue("Invalid vector bucket, dimension or RAG bucket.")
  case InvalidGraphPublication
      extends StartupIssue("The approved graph publication could not be verified.")
  case InvalidWorkerConfig
      extends StartupIssue("Invalid embedding queue or worker table configuration.")
  case StartupFailed extends StartupIssue("The service could not start.")

private[runtime] final case class HttpConfig(
    bind: InetSocketAddress,
    authorization: Authorization,
    dynamoTables: Map[Table, String],
    routeTenants: Set[String],
    graphCursorKey: Option[Array[Byte]]
)

private[runtime] final case class GraphPublication(uri: String, sha256: String)

private[runtime] final case class TenantGraph(
    views: ApprovedGraphViews,
    snapshotId: String,
    publication: Option[GraphPublication]
)

private[runtime] final case class GraphConfig(
    endpoint: URI,
    tenants: Map[String, TenantGraph],
    replayScope: ReplayScope = ReplayScope.Full
)

private[runtime] final case class VectorConfig(
    bucket: String,
    ragBucket: String,
    model: String,
    dimension: Int
)

/** Settings read only when the answer provider is bedrock-mantle. Auth is SigV4 from the task role;
  * a Bedrock API key needs a Secrets Manager client the build does not carry yet.
  */
private[runtime] final case class MantleSettings(
    tokenParameter: MantleTokenParameter,
    reasoningEffort: Option[String]
)

private[runtime] object MantleSettings:
  val Default: MantleSettings = MantleSettings(MantleTokenParameter.MaxCompletionTokens, None)

private[runtime] enum ServiceBinding:
  case Evidence(http: HttpConfig)
  case Graph(http: HttpConfig, graph: GraphConfig, cursorKey: Array[Byte])
  case Query(
      http: HttpConfig,
      graph: GraphConfig,
      vectors: VectorConfig,
      model: String,
      version: String,
      maxTokens: Int,
      maxInFlight: Int,
      provider: AnswerProvider = AnswerProvider.Default,
      mantle: MantleSettings = MantleSettings.Default
  )
  case Worker(
      queue: String,
      dynamoTables: Map[Table, String],
      vectors: VectorConfig,
      embeddingRpm: Int = 50,
      embeddingRegions: Vector[String] = Vector(EmbeddingRegions.Primary)
  )

private[runtime] final case class ServiceConfig(
    region: Region,
    environmentName: String,
    binding: ServiceBinding
)

private[runtime] object ServiceConfig:
  import StartupIssue.*

  private val regionPattern = "[a-z]{2}(?:-[a-z0-9]+)+-[0-9]+".r
  private val environmentPattern = "[a-z][a-z0-9-]{0,15}".r
  private val tablePattern = "[a-zA-Z0-9_.-]{3,255}".r
  private val identityPattern = "[a-zA-Z0-9][a-zA-Z0-9._@:-]{0,127}".r
  private val digestPattern = "[0-9a-f]{64}".r
  private val bucketPattern = "[a-z0-9][a-z0-9-]{1,61}[a-z0-9]".r
  private val modelPattern = "[a-z0-9][a-z0-9.-]{1,158}:[0-9]+".r
  // The bedrock-mantle model ID has no ":N" suffix, for example openai.gpt-5.6-luna.
  private val mantleModelPattern = "[a-z0-9][a-z0-9._-]{1,127}".r
  private val bearerPattern = """(?i:Bearer) ([a-zA-Z0-9._~+/\-]{32,512}={0,2})""".r
  private val routeNames = Map(
    "query" -> RouteAccess.Query,
    "job" -> RouteAccess.Job,
    "job-result" -> RouteAccess.JobResult,
    "evidence" -> RouteAccess.Evidence,
    "query-evidence" -> RouteAccess.QueryEvidence,
    "graph-node" -> RouteAccess.GraphNode,
    "graph-neighbors" -> RouteAccess.GraphNeighbors,
    "explain" -> RouteAccess.Explain,
    "metrics" -> RouteAccess.Metrics
  )

  def read(environment: Map[String, String]): Either[StartupIssue, ServiceConfig] =
    for
      role <- environment
        .get("SCHOLARCHAIN_COMPONENT")
        .filter(Set("evidence", "graph", "query", "worker"))
        .toRight(InvalidComponent)
      region <- environment
        .get("AWS_REGION")
        .filter(value => value.length <= 48 && regionPattern.matches(value))
        .map(Region.of)
        .toRight(InvalidRegion)
      binding <- role match
        case "evidence" =>
          http(
            environment,
            Set(RouteAccess.Evidence, RouteAccess.QueryEvidence, RouteAccess.Explain)
          )
            .map(ServiceBinding.Evidence(_))
        case "graph" =>
          for
            api <- http(environment, Set(RouteAccess.GraphNode, RouteAccess.GraphNeighbors))
            graph <- graphConfig(environment)
            _ <- Either.cond(
              api.routeTenants.subsetOf(graph.tenants.keySet),
              (),
              InvalidGraphConfig
            )
            key <- api.graphCursorKey.toRight(InvalidApiConfig)
          yield ServiceBinding.Graph(api, graph, key)
        case "query" =>
          for
            api <- http(environment, Set(RouteAccess.Query))
            graph <- graphConfig(environment)
            _ <- Either.cond(
              api.routeTenants.subsetOf(graph.tenants.keySet) &&
                graph.tenants.values.forall(_.publication.nonEmpty),
              (),
              InvalidGraphConfig
            )
            vectors <- vectorConfig(environment)
            provider <- AnswerProvider
              .parse(environment.get("SCHOLARCHAIN_ANSWER_PROVIDER").filter(_.nonEmpty))
              .left
              .map(_ => UnknownAnswerProvider)
            id <- environment
              .get("SCHOLARCHAIN_ANSWER_MODEL")
              .filter(model =>
                provider match
                  case AnswerProvider.BedrockConverse => modelPattern.matches(model)
                  case AnswerProvider.BedrockMantle   => mantleModelPattern.matches(model)
              )
              .toRight(InvalidAnswerModelForProvider)
            mantle <- provider match
              case AnswerProvider.BedrockMantle   => mantleSettings(environment)
              case AnswerProvider.BedrockConverse => Right(MantleSettings.Default)
            version <- environment
              .get("SCHOLARCHAIN_ANSWER_MODEL_VERSION")
              .filter(value => identityPattern.matches(value) && id.length + value.length < 160)
              .toRight(InvalidModelConfig)
            maxTokens <- environment
              .getOrElse("SCHOLARCHAIN_LLM_MAX_TOKENS", "2048")
              .toIntOption
              .filter(n => n >= 256 && n <= 8192)
              .toRight(InvalidModelConfig)
            maxInFlight <- environment
              .getOrElse("SCHOLARCHAIN_LLM_MAX_INFLIGHT", "1")
              .toIntOption
              .filter(n => n >= 1 && n <= 4)
              .toRight(InvalidModelConfig)
          yield ServiceBinding.Query(
            api,
            graph,
            vectors,
            id,
            version,
            maxTokens,
            maxInFlight,
            provider,
            mantle
          )
        case "worker" =>
          for
            vectors <- vectorConfig(environment)
            queue <- environment
              .get("SCHOLARCHAIN_EMBEDDING_QUEUE")
              .filter(validQueue(_, region))
              .toRight(InvalidWorkerConfig)
            tables <- environment
              .get("SCHOLARCHAIN_DYNAMO_TABLES")
              .toRight(InvalidWorkerConfig)
              .flatMap(parse(_, InvalidWorkerConfig))
              .flatMap(document => validated(InvalidWorkerConfig)(decodeTables(document)))
            rpm <- embeddingRpm(environment)
            regions <- embeddingRegions(environment, region)
          yield ServiceBinding.Worker(queue, tables, vectors, rpm, regions)
        case _ => Left(InvalidComponent)
    yield ServiceConfig(
      region,
      environment
        .get("SCHOLARCHAIN_ENVIRONMENT")
        .filter(environmentPattern.matches)
        .getOrElse("local"),
      binding
    )

  /** Ordered Bedrock regions for worker embeds; the first is the primary. Absent or blank means the
    * data region alone. A malformed list is a startup error.
    */
  private def embeddingRegions(
      environment: Map[String, String],
      region: Region
  ): Either[StartupIssue, Vector[String]] =
    EmbeddingRegions
      .parse(environment.getOrElse("SCHOLARCHAIN_EMBEDDING_REGIONS", ""), region.id)
      .left
      .map(_ => InvalidWorkerConfig)
      .filterOrElse(_.head == region.id, InvalidWorkerConfig)

  /** Per-worker, per-region share of the 60 rpm Titan quota; 4 to 60, default 50. */
  private def embeddingRpm(environment: Map[String, String]): Either[StartupIssue, Int] =
    environment.get("SCHOLARCHAIN_EMBEDDING_RPM") match
      case None       => Right(50)
      case Some(text) =>
        // Floor 4: the pacing gap 60/rpm must stay under the 17 s worker embed deadline.
        text.toIntOption.filter(n => n >= 4 && n <= 60).toRight(InvalidWorkerConfig)

  private def mantleSettings(
      environment: Map[String, String]
  ): Either[StartupIssue, MantleSettings] =
    def value(key: String): Option[String] = environment.get(key).filter(_.nonEmpty)
    for
      _ <- Either.cond(
        value("SCHOLARCHAIN_MANTLE_AUTH").forall(_ == "sigv4"),
        (),
        UnsupportedMantleAuth
      )
      parameter <- value("SCHOLARCHAIN_MANTLE_TOKEN_PARAMETER") match
        case None       => Right(MantleTokenParameter.MaxCompletionTokens)
        case Some(text) =>
          MantleTokenParameter.values.find(_.wire == text).toRight(InvalidModelConfig)
      effort <- value("SCHOLARCHAIN_MANTLE_REASONING_EFFORT") match
        case None       => Right(None)
        case Some(text) =>
          Either.cond(
            MantleAnswerConfig.ReasoningEfforts.contains(text),
            Some(text),
            InvalidModelConfig
          )
    yield MantleSettings(parameter, effort)

  private def http(
      environment: Map[String, String],
      routes: Set[RouteAccess]
  ): Either[StartupIssue, HttpConfig] =
    for
      port <- environment
        .get("SCHOLARCHAIN_PORT")
        .flatMap(selected => selected.toIntOption.filter(number => selected == number.toString))
        .filter(port => port > 0 && port <= 65535)
        .toRight(InvalidPort)
      secret <- environment.get("SCHOLARCHAIN_API_CONFIG").toRight(InvalidApiConfig)
      document <- parse(secret, InvalidApiConfig)
      api <- validated(InvalidApiConfig)(decodeHttp(document, routes, port))
    yield api

  private def parse(value: String, issue: StartupIssue): Either[StartupIssue, ujson.Obj] =
    val maxBytes = 32 * 1024
    if value.length > maxBytes || !UTF_8.newEncoder().canEncode(value) then Left(issue)
    else
      val bytes = value.getBytes(UTF_8)
      if bytes.length > maxBytes then Left(issue)
      else HttpJson.read(bytes, 8).left.map(_ => issue)

  private def validated[A](issue: StartupIssue)(decode: => A): Either[StartupIssue, A] =
    try Right(decode)
    catch case NonFatal(_) => Left(issue)

  private[runtime] def decodeTables(value: ujson.Value): Map[Table, String] =
    val dynamo = value.obj
    require(dynamo.keySet == Table.values.map(_.toString).toSet)
    val tables = Table.values.map(table => table -> dynamo(table.toString).str).toMap
    require(tables.values.forall(tablePattern.matches) && tables.values.toSet.size == tables.size)
    tables

  private def decodeHttp(api: ujson.Obj, routes: Set[RouteAccess], port: Int): HttpConfig =
    require(
      api.obj.keySet.toSet - "graphCursorKey" == Set("version", "authorization", "dynamoTables")
    )
    require(api("version") == ujson.Num(1))
    val tables = decodeTables(api("dynamoTables"))
    val cursorKey = api.obj.get("graphCursorKey").map { value =>
      require(digestPattern.matches(value.str))
      HexFormat.of().parseHex(value.str)
    }
    val identities = api("authorization").arr
    require(identities.nonEmpty && identities.size <= 32)
    val grants = identities.toVector.map { row =>
      require(row.obj.keySet == Set("sha256", "subject", "tenant", "routes"))
      val digest = row("sha256").str
      val subject = row("subject").str
      val tenant = row("tenant").str
      require(digestPattern.matches(digest))
      require(identityPattern.matches(subject) && identityPattern.matches(tenant))
      val names = row("routes").arr.toVector.map(_.str)
      require(names.nonEmpty && names.size == names.distinct.size)
      digest -> Grant(
        HexFormat.of().parseHex(digest),
        Caller(subject, tenant),
        names.map(routeNames).toSet
      )
    }
    require(grants.map(_._1).distinct.size == grants.size)
    val routeTenants = grants.collect {
      case (_, grant) if grant.routes.exists(routes) => grant.caller.tenant
    }.toSet
    require(routeTenants.nonEmpty)
    HttpConfig(
      new InetSocketAddress(port),
      new BearerAuthorization(grants.map(_._2)),
      tables,
      routeTenants,
      cursorKey
    )

  /** SCHOLARCHAIN_GRAPH_REPLAY_SCOPE: `full` (default, also when absent or blank) or
    * `metrics-only`; anything else is refused.
    */
  private def replayScope(environment: Map[String, String]): Either[StartupIssue, ReplayScope] =
    environment.get("SCHOLARCHAIN_GRAPH_REPLAY_SCOPE").map(_.trim).filter(_.nonEmpty) match
      case None                 => Right(ReplayScope.Full)
      case Some("full")         => Right(ReplayScope.Full)
      case Some("metrics-only") => Right(ReplayScope.MetricsOnly)
      case Some(_)              => Left(InvalidGraphConfig)

  private def graphConfig(environment: Map[String, String]): Either[StartupIssue, GraphConfig] =
    def window(start: ujson.Value, end: ujson.Value): YearWindow =
      def year(value: ujson.Value): Int =
        val number = value.num
        require(number.isWhole && number >= 1000 && number <= 9999)
        number.toInt
      YearWindow(year(start), year(end))

    for
      rawEndpoint <- environment.get("SCHOLARCHAIN_NEPTUNE_ENDPOINT").toRight(InvalidGraphConfig)
      endpoint <- validated(InvalidGraphConfig) {
        val uri = URI.create(if rawEndpoint.contains("//") then rawEndpoint
        else s"https://$rawEndpoint:8182")
        require(serviceUri(uri) && (uri.getRawPath.isEmpty || uri.getRawPath == "/"))
        uri
      }
      raw <- environment.get("SCHOLARCHAIN_GRAPH_CONFIG").toRight(InvalidGraphConfig)
      graph <- parse(raw, InvalidGraphConfig)
      tenants <- validated(InvalidGraphConfig) {
        require(graph.obj.keySet == Set("version", "tenants") && graph("version") == ujson.Num(1))
        val entries = graph("tenants").obj
        require(entries.nonEmpty && entries.size <= 32)
        entries.iterator.map { (tenant, value) =>
          val fields = value.obj
          require(
            identityPattern.matches(tenant) && (fields.keySet.toSet -- Set(
              "additionalWindows",
              "manifestUri",
              "manifestSha256"
            )) ==
              Set("runId", "metricVersion", "yearFrom", "yearTo", "snapshotId")
          )
          val runId = fields("runId").str
          val metric = fields("metricVersion").str
          val snapshot = fields("snapshotId").str
          require(
            StableIds.isRunId(runId) && identityPattern.matches(metric) && StableIds.isSnapshotId(
              snapshot
            )
          )
          val publication = (fields.get("manifestUri"), fields.get("manifestSha256")) match
            case (None, None)                 => None
            case (Some(location), Some(hash)) => Some(decodePublication(location.str, hash.str))
            case _ => throw new IllegalArgumentException("incomplete graph publication")
          val base = GraphScope(runId, metric, window(fields("yearFrom"), fields("yearTo")))
          val additional = fields.get("additionalWindows").toVector.flatMap(_.arr).map { pair =>
            require(pair.arr.size == 2)
            base.copy(window = window(pair(0), pair(1)))
          }
          tenant -> TenantGraph(ApprovedGraphViews(base, additional), snapshot, publication)
        }.toMap
      }
      scope <- replayScope(environment)
    yield GraphConfig(endpoint, tenants, scope)

  private def decodePublication(location: String, hash: String): GraphPublication =
    val uri = URI.create(location)
    require(
      uri.getScheme == "s3" && uri.getHost != null && bucketPattern.matches(uri.getHost) &&
        uri.getRawUserInfo == null && uri.getRawQuery == null && uri.getRawFragment == null &&
        uri.getPort == -1 && validObjectPath(uri.getRawPath) &&
        uri.getRawPath.endsWith("/_load-manifests.ndjson") &&
        hash.startsWith("sha256:") && digestPattern.matches(hash.stripPrefix("sha256:"))
    )
    GraphPublication(uri.toString, hash)

  private def validObjectPath(path: String): Boolean =
    path != null && path.length <= 1024 && path
      .stripPrefix("/")
      .split("/", -1)
      .forall(part => part != "." && part != ".." && part.matches("[a-zA-Z0-9:=_.-]+"))

  private def vectorConfig(environment: Map[String, String]): Either[StartupIssue, VectorConfig] =
    for
      bucket <- environment
        .get("SCHOLARCHAIN_VECTOR_BUCKET")
        .filter(bucketPattern.matches)
        .toRight(InvalidVectorConfig)
      text <- environment
        .get("SCHOLARCHAIN_RAG_BUCKET")
        .filter(bucketPattern.matches)
        .toRight(InvalidVectorConfig)
      dimension <- environment
        .get("SCHOLARCHAIN_VECTOR_DIMENSION")
        .flatMap(_.toIntOption)
        .filter(Set(256, 512, 1024))
        .toRight(InvalidVectorConfig)
      model <- environment
        .get("SCHOLARCHAIN_EMBEDDING_MODEL")
        .filter(_ == "amazon.titan-embed-text-v2:0")
        .toRight(InvalidModelConfig)
    yield VectorConfig(bucket, text, model, dimension)

  private def validQueue(value: String, region: Region): Boolean =
    validated(InvalidWorkerConfig) {
      val uri = URI.create(value)
      serviceUri(uri) && uri.getRawPath.matches("/[0-9]{12}/[a-zA-Z0-9_-]{1,80}") &&
      (loopback(uri) || uri.getHost == s"sqs.${region.id()}.amazonaws.com")
    }.getOrElse(false)

  private def loopback(uri: URI): Boolean = Set("127.0.0.1", "[::1]").contains(uri.getHost)

  private def serviceUri(uri: URI): Boolean =
    uri.getHost != null && uri.getUserInfo == null && uri.getRawQuery == null &&
      uri.getRawFragment == null && (uri.getPort == -1 || uri.getPort > 0 && uri.getPort <= 65535) &&
      (uri.getScheme == "https" || uri.getScheme == "http" && loopback(uri))

  private final case class Grant(digest: Array[Byte], caller: Caller, routes: Set[RouteAccess])

  private final class BearerAuthorization(grants: Vector[Grant]) extends Authorization:
    override val challenge: String = "Bearer"

    override def authorize(credentials: String, route: RouteAccess): Either[ApiError, Caller] =
      credentials match
        case bearerPattern(token) =>
          val digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(US_ASCII))
          grants.filter(grant => MessageDigest.isEqual(grant.digest, digest)).headOption match
            case Some(grant) if grant.routes.contains(route) => Right(grant.caller)
            case Some(_)                                     => Left(ApiError.Forbidden)
            case None                                        => Left(ApiError.Unauthorized)
        case _ => Left(ApiError.Unauthorized)
