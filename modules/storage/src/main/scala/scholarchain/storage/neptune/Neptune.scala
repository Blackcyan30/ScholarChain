package scholarchain.storage.neptune

import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*
import scala.util.control.NonFatal

import scholarchain.core.ids.{ExportHashFields, StableIds}
import scholarchain.core.model.{
  CoauthorEdge,
  EdgeClass,
  GraphEdge,
  GraphNode,
  LoadManifest,
  WorkRecord
}
import scholarchain.core.validation.Validation
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.{
  ExecuteOpenCypherQueryRequest,
  Mode,
  StartLoaderJobRequest
}
import software.amazon.awssdk.services.s3.S3Client

final class ReadQuery private[neptune] (
    val statement: String,
    val parameters: Map[String, String]
)

object ReadQueries:
  def researcher(id: String): ReadQuery =
    require(StableIds.isResearcherId(id), "invalid researcher ID")
    new ReadQuery("MATCH (r:Researcher) WHERE id(r) = $id RETURN r", Map("id" -> id))

final case class BulkRelationship(
    id: String,
    from: String,
    relationship: String,
    to: String,
    properties: Map[String, String]
):
  require(EdgeClass.values.exists(_.wire == relationship), "unsupported relationship")

final case class GraphBatch(
    nodes: Vector[GraphNode],
    edges: Vector[GraphEdge],
    coauthors: Vector[CoauthorEdge],
    works: Vector[WorkRecord]
):
  nodes.foreach(n => require(Validation.errors(n).isEmpty, "invalid graph node"))
  edges.foreach(e => require(Validation.errors(e).isEmpty, "invalid graph edge"))
  coauthors.foreach(e => require(Validation.errors(e).isEmpty, "invalid coauthor edge"))
  works.foreach(w => require(Validation.errors(w).isEmpty, "invalid work record"))
  require(nodes.map(_.nodeId).distinct.size == nodes.size, "duplicate node ID")
  require(edges.map(_.edgeId).distinct.size == edges.size, "duplicate graph edge ID")
  require(coauthors.map(_.edgeId).distinct.size == coauthors.size, "duplicate coauthor edge ID")
  require(works.map(_.workId).distinct.size == works.size, "duplicate work ID")
  private val nodeIds = nodes.map(_.nodeId).toSet
  private val byId = coauthors.map(e => e.edgeId -> e).toMap
  private val worksById = works.map(work => work.workId -> work).toMap
  private val authorships = edges.collect {
    case edge if edge.edgeType == EdgeClass.Authored => edge.fromId -> edge.toId
  }.toSet
  private val coauthorReferences = edges.collect {
    case edge if edge.edgeType == EdgeClass.CoauthoredWith => edge.properties("coauthorEdgeId")
  }
  require(
    coauthorReferences.distinct.size == coauthorReferences.size,
    "duplicate coauthor support reference"
  )
  edges.foreach { edge =>
    require(nodeIds.contains(edge.fromId) && nodeIds.contains(edge.toId), "missing endpoint")
    if edge.edgeType == EdgeClass.CoauthoredWith then
      val support = byId.getOrElse(
        edge.properties("coauthorEdgeId"),
        throw IllegalArgumentException("missing coauthor evidence")
      )
      require(
        edge.fromId == support.researcherA && edge.toId == support.researcherB,
        "coauthor endpoints disagree"
      )
      require(
        edge.properties("jointPublicationCount") == support.jointPublicationCount.toString &&
          edge.properties("firstCollaborationYear") == support.firstCollaborationYear.toString &&
          edge.properties("lastCollaborationYear") == support.lastCollaborationYear.toString &&
          edge.properties.get("windowStartYear").contains(support.windowStartYear.toString) &&
          edge.properties.get("windowEndYear").contains(support.windowEndYear.toString),
        "coauthor evidence properties disagree"
      )
      require(support.representativeWorkIds.nonEmpty, "missing supporting work evidence")
      val years = support.representativeWorkIds.map { workId =>
        val work =
          worksById.getOrElse(workId, throw IllegalArgumentException("missing referenced work"))
        require(
          work.year.exists(year =>
            year >= support.windowStartYear &&
              year <= support.windowEndYear && year >= support.firstCollaborationYear &&
              year <= support.lastCollaborationYear
          ),
          "work year outside collaboration window"
        )
        require(nodeIds.contains(workId), "missing work node")
        require(
          authorships.contains(edge.fromId -> workId) && authorships.contains(edge.toId -> workId),
          "missing authored evidence"
        )
        work.year.get
      }
      val missingBounds =
        Set(support.firstCollaborationYear, support.lastCollaborationYear) -- years
      val remaining = support.jointPublicationCount - support.representativeWorkIds.size.toLong
      require(missingBounds.size.toLong <= remaining, "insufficient works for collaboration bounds")
  }

final case class LoaderConfig(roleArn: String, region: String):
  require(roleArn != null && roleArn.trim.nonEmpty, "loader role is required")
  require(region != null && region.trim.nonEmpty, "region is required")

/** An injected client controls the credential and endpoint configuration. */
final class NeptuneAdapter(client: NeptunedataClient):
  def query(query: ReadQuery): software.amazon.awssdk.core.document.Document =
    val parameters =
      ujson.write(ujson.Obj.from(query.parameters.map((key, value) => key -> ujson.Str(value))))
    val request = ExecuteOpenCypherQueryRequest
      .builder()
      .openCypherQuery(query.statement)
      .parameters(parameters)
      .build()
    client.executeOpenCypherQuery(request).results()

  private[neptune] def submitVerified(
      manifest: LoadManifest,
      config: LoaderConfig,
      mode: Mode
  ): java.util.Map[String, String] =
    require(
      Validation.errors(manifest).isEmpty && manifest.destination == "NEPTUNE",
      "invalid Neptune load manifest"
    )
    val request = StartLoaderJobRequest
      .builder()
      .source(manifest.artifactUri)
      .format("csv")
      .s3BucketRegion(config.region)
      .iamRoleArn(config.roleArn)
      .mode(mode)
      .failOnError(true)
      .userProvidedEdgeIds(true)
      .build()
    client.startLoaderJob(request).payload()

/** Implementations must atomically preserve each claim and unknown outcome across restarts. */
enum Claim:
  case Acquired, InProgress, Submitted, Unknown, Conflict

private[neptune] trait SubmissionAttempt:
  def submitted(response: Map[String, String]): Unit
  def unknown(): Unit
  def releaseUnsent(): Unit

trait SubmissionLedger:
  def claim(manifest: LoadManifest): Claim
  def submitted(manifest: LoadManifest, response: Map[String, String]): Unit
  def unknown(manifest: LoadManifest): Unit

  private[neptune] def reserve(manifest: LoadManifest): Either[Claim, SubmissionAttempt] =
    claim(manifest) match
      case Claim.Acquired =>
        Right(new SubmissionAttempt:
          def submitted(response: Map[String, String]): Unit =
            SubmissionLedger.this.submitted(manifest, response)
          def unknown(): Unit = SubmissionLedger.this.unknown(manifest)
          def releaseUnsent(): Unit = unknown())
      case unavailable => Left(unavailable)

/** This port must bind decoded graph records to the immutable bytes at the supplied URI. */
final case class VerifiedArtifact(
    uri: String,
    contentHash: String,
    recordCount: Long,
    graph: GraphBatch,
    private[neptune] val source: Option[VerifiedNeptuneSource] = None
)
trait ArtifactVerifier:
  def verify(manifest: LoadManifest): VerifiedArtifact

enum SubmitOutcome:
  case Submitted, InProgress, AlreadySubmitted, Unknown, Conflict

object LoadCoordinator:
  /** Production Spark loads use the pinned publication and its dedicated CSV prefix. */
  def forSparkExport(
      neptune: NeptunedataClient,
      s3: S3Client,
      exportUri: String,
      publicationIndexHash: String,
      ledger: SubmissionLedger
  ): LoadCoordinator =
    LoadCoordinator(
      sparkLoader(neptune),
      S3NeptuneArtifactVerifier(s3, exportUri, publicationIndexHash),
      ledger
    )

  private[neptune] def sparkLoader(neptune: NeptunedataClient): NeptuneAdapter =
    require(neptune != null, "missing Neptune client")
    val configuration = neptune.serviceClientConfiguration().overrideConfiguration()
    require(
      configuration.retryStrategy().toScala.exists(_.maxAttempts() == 1),
      "Neptune loader client must be configured for exactly one SDK attempt"
    )
    NeptuneAdapter(neptune)

/** Explicit verifier injection is also available for isolated fixture loaders. */
final class LoadCoordinator(
    adapter: NeptuneAdapter,
    verifier: ArtifactVerifier,
    ledger: SubmissionLedger
):
  def submit(manifest: LoadManifest, expected: GraphBatch, config: LoaderConfig): SubmitOutcome =
    require(
      Validation.errors(manifest).isEmpty && manifest.destination == "NEPTUNE",
      "invalid manifest"
    )
    val actual = verifier.verify(manifest)
    require(
      actual.graph == expected,
      "artifact does not match manifest and graph"
    )
    submitVerified(manifest, actual, config)

  private[neptune] def submitVerified(
      manifest: LoadManifest,
      actual: VerifiedArtifact,
      config: LoaderConfig,
      mode: Mode = Mode.AUTO
  ): SubmitOutcome =
    require(
      actual.uri == manifest.artifactUri && actual.contentHash == manifest.contentHash &&
        actual.recordCount == manifest.recordCount &&
        actual.recordCount == actual.graph.nodes.size.toLong + actual.graph.edges.size.toLong,
      "artifact does not match manifest and graph"
    )
    val source = actual.source
    require(
      !actual.uri.stripSuffix("/").endsWith("/replay/neptune") ||
        source.exists(s => s.uri == actual.uri && s.contentHash == actual.contentHash),
      "Spark export requires exact Neptune prefix verification"
    )
    ledger.reserve(manifest) match
      case Left(Claim.InProgress) => SubmitOutcome.InProgress
      case Left(Claim.Submitted)  => SubmitOutcome.AlreadySubmitted
      case Left(Claim.Unknown)    => SubmitOutcome.Unknown
      case Left(Claim.Conflict)   => SubmitOutcome.Conflict
      case Left(Claim.Acquired)   => throw IllegalStateException("claim is missing its receipt")
      case Right(attempt)         =>
        try source.foreach(_.confirmCurrent())
        catch
          case NonFatal(failure) =>
            // An inventory failure occurs before the SDK call, so this claim can be released.
            try attempt.releaseUnsent()
            catch case NonFatal(release) if release ne failure => failure.addSuppressed(release)
            throw failure
        try
          val result = adapter.submitVerified(manifest, config, mode).asScala.toMap
          val validId = result
            .get("loadId")
            .exists(id =>
              id != null && id.nonEmpty &&
                ExportHashFields.valid(id) && !id
                  .exists(c => c.isWhitespace || Character.isISOControl(c))
            )
          if validId then
            attempt.submitted(result)
            SubmitOutcome.Submitted
          else
            attempt.unknown()
            SubmitOutcome.Unknown
        catch
          case NonFatal(_) =>
            attempt.unknown()
            SubmitOutcome.Unknown
