package scholarchain.services.runtime

import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets.{US_ASCII, UTF_8}
import java.security.MessageDigest
import java.util.HexFormat
import scala.util.control.NonFatal
import scholarchain.services.http.{ApiError, Authorization, Caller, HttpJson, RouteAccess}
import scholarchain.storage.dynamodb.Table
import software.amazon.awssdk.regions.Region

private[runtime] enum StartupIssue(val message: String):
  case InvalidComponent extends StartupIssue("Invalid SCHOLARCHAIN_COMPONENT.")
  case QueryUnavailable extends StartupIssue("The query component has no production binding.")
  case GraphUnavailable extends StartupIssue("The graph component has no production binding.")
  case WorkerUnavailable extends StartupIssue("The embedding worker is unavailable in this image.")
  case InvalidRegion extends StartupIssue("Invalid AWS_REGION.")
  case InvalidPort extends StartupIssue("Invalid SCHOLARCHAIN_PORT.")
  case InvalidApiConfig extends StartupIssue("Invalid SCHOLARCHAIN_API_CONFIG.")
  case StartupFailed extends StartupIssue("The service could not start.")

private[runtime] final case class ServiceConfig(
    bind: InetSocketAddress,
    region: Region,
    authorization: Authorization,
    dynamoTables: Map[Table, String]
)

private[runtime] object ServiceConfig:
  import StartupIssue.*

  private val regionPattern = "[a-z]{2}(?:-[a-z0-9]+)+-[0-9]+".r
  private val tablePattern = "[a-zA-Z0-9_.-]{3,255}".r
  private val identityPattern = "[a-zA-Z0-9][a-zA-Z0-9._@:-]{0,127}".r
  private val digestPattern = "[0-9a-f]{64}".r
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
      _ <- environment.get("SCHOLARCHAIN_COMPONENT") match
        case Some("evidence") => Right(())
        case Some("query")    => Left(QueryUnavailable)
        case Some("graph")    => Left(GraphUnavailable)
        case Some("worker")   => Left(WorkerUnavailable)
        case _                => Left(InvalidComponent)
      region <- environment
        .get("AWS_REGION")
        .filter(value => value.length <= 48 && regionPattern.matches(value))
        .map(Region.of)
        .toRight(InvalidRegion)
      port <- environment
        .get("SCHOLARCHAIN_PORT")
        .flatMap(selected => selected.toIntOption.filter(number => selected == number.toString))
        .filter(port => port > 0 && port <= 65535)
        .toRight(InvalidPort)
      secret <- environment.get("SCHOLARCHAIN_API_CONFIG").toRight(InvalidApiConfig)
      api <- parse(secret)
    yield ServiceConfig(new InetSocketAddress(port), region, api._1, api._2)

  private def parse(value: String): Either[StartupIssue, (Authorization, Map[Table, String])] =
    val maxBytes = 32 * 1024
    if value.length > maxBytes || !UTF_8.newEncoder().canEncode(value) then Left(InvalidApiConfig)
    else
      val bytes = value.getBytes(UTF_8)
      if bytes.length > maxBytes then Left(InvalidApiConfig)
      else HttpJson.read(bytes, 6).left.map(_ => InvalidApiConfig).flatMap(decode)

  private def decode(api: ujson.Obj): Either[StartupIssue, (Authorization, Map[Table, String])] =
    try
      require(api.obj.keySet == Set("version", "authorization", "dynamoTables"))
      require(api("version") == ujson.Num(1))
      val dynamo = api("dynamoTables").obj
      require(dynamo.keySet == Table.values.map(_.toString).toSet)
      val tables = Table.values.map(table => table -> dynamo(table.toString).str).toMap
      require(tables.values.forall(tablePattern.matches) && tables.values.toSet.size == tables.size)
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
        (
          digest,
          Grant(
            HexFormat.of().parseHex(digest),
            Caller(subject, tenant),
            names.map(routeNames).toSet
          )
        )
      }
      require(grants.map(_._1).distinct.size == grants.size)
      require(
        grants.exists(
          _._2.routes.exists(
            Set(RouteAccess.Evidence, RouteAccess.QueryEvidence, RouteAccess.Explain)
          )
        )
      )
      Right((new BearerAuthorization(grants.map(_._2)), tables))
    catch case NonFatal(_) => Left(InvalidApiConfig)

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
