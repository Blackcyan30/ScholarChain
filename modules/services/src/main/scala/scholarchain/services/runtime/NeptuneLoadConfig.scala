package scholarchain.services.runtime

import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import scala.util.Try
import scholarchain.services.http.HttpJson
import scholarchain.storage.dynamodb.Table
import scholarchain.storage.neptune.{LoaderConfig, SparkNeptuneLoadApproval}
import software.amazon.awssdk.regions.Region

private[runtime] final case class NeptuneLoadConfig(
    accountId: String,
    clusterResourceId: String,
    writerEndpoint: URI,
    bulkRole: LoaderConfig,
    tables: Map[Table, String],
    approval: SparkNeptuneLoadApproval,
    fixtureEndpoint: Option[URI]
):
  def ledgerPrefix: String =
    s"neptune:$accountId:${NeptuneLoadConfig.region.id()}:$clusterResourceId:"

private[runtime] object NeptuneLoadConfig:
  val region: Region = Region.US_EAST_2
  private val fields = Set(
    "version",
    "accountId",
    "clusterResourceId",
    "writerEndpoint",
    "bulkRoleArn",
    "dynamoTables",
    "runId",
    "exportUri",
    "publicationIndexHash",
    "loadManifestsHash"
  )

  def read(environment: Map[String, String]): Option[NeptuneLoadConfig] = Try {
    require(environment.get("AWS_REGION").contains(region.id()))
    val raw = environment("SCHOLARCHAIN_NEPTUNE_LOAD_CONFIG")
    require(raw.length <= 8192 && UTF_8.newEncoder().canEncode(raw))
    val bytes = raw.getBytes(UTF_8)
    require(bytes.length <= 8192)
    val document = HttpJson.read(bytes, 4).toOption.get
    require(document.obj.keySet == fields && document("version") == ujson.Num(1))

    val account = document("accountId").str
    require(account.matches("[0-9]{12}"))
    val cluster = document("clusterResourceId").str
    require(cluster.matches("cluster-[A-Z0-9]{10,64}"))
    val writer = document("writerEndpoint").str
    require(
      writer.length <= 253 &&
        writer.matches("[a-z0-9-]+[.]cluster-[a-z0-9]+[.]us-east-2[.]neptune[.]amazonaws[.]com")
    )
    val endpoint = URI.create(s"https://$writer:8182")
    require(endpoint.getHost == writer)
    val role = document("bulkRoleArn").str
    require(role.matches(s"arn:aws:iam::$account:role/[A-Za-z0-9+=,.@_/-]{1,512}"))
    val approval = SparkNeptuneLoadApproval(
      document("runId").str,
      document("exportUri").str,
      document("publicationIndexHash").str,
      document("loadManifestsHash").str
    )
    require(exportForRun(URI.create(approval.exportUri), approval.runId))
    val tableArnPrefix = s"arn:aws:dynamodb:${region.id()}:$account:table/"
    val tables = ServiceConfig.decodeTables(document("dynamoTables"))
    val scopedTables =
      tables.updated(Table.ArtifactRegistry, tableArnPrefix + tables(Table.ArtifactRegistry))
    NeptuneLoadConfig(
      account,
      cluster,
      endpoint,
      LoaderConfig(role, region.id()),
      scopedTables,
      approval,
      readFixtureEndpoint(environment)
    )
  }.toOption

  private def exportForRun(location: URI, runId: String): Boolean =
    val bucket = Option(location.getHost).getOrElse("")
    val path = Option(location.getRawPath).getOrElse("")
    val parts = path.stripPrefix("/").split("/", -1).toVector
    val runSegment = s"run_id=${runId.stripPrefix("run:")}"
    location.getScheme == "s3" && bucket.matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]") &&
    location.getRawAuthority == bucket && location.getRawQuery == null &&
    location.getRawFragment == null && path.length <= 1024 && parts.size >= 2 &&
    parts.forall(part => part != "." && part != ".." && part.matches("[A-Za-z0-9:=_.-]+")) &&
    parts.init.last == runSegment && parts.last.matches("window=[0-9]{4}-[0-9]{4}")

  private def readFixtureEndpoint(environment: Map[String, String]): Option[URI] =
    environment.get("SCHOLARCHAIN_NEPTUNE_LOAD_FIXTURE_ENDPOINT").map { value =>
      require(!environment.keysIterator.exists(_.startsWith("AWS_CONTAINER_CREDENTIALS_")))
      val endpoint = URI.create(value)
      require(endpoint == URI.create(s"http://127.0.0.1:${endpoint.getPort}"))
      require(endpoint.getPort > 0 && endpoint.getPort <= 65535)
      endpoint
    }
