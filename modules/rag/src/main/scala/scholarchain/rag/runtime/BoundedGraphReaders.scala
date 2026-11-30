package scholarchain.rag.runtime

import scala.util.control.NonFatal

import scholarchain.core.ids.{IdHash, Normalization, StableIds}
import scholarchain.core.model.*
import scholarchain.storage.neptune.GraphBatch
import software.amazon.awssdk.core.exception.SdkException
import software.amazon.awssdk.services.s3.S3Client

/** Which parts of the pinned export one load replays into memory. */
enum ReplayScope:
  /** Metrics, identity, community and graph path support. */
  case Full

  /** Metrics and identity only. Community and graph path support are not replayed, and their
    * readers answer Unsupported with a "not replayed" reason, never an empty success.
    */
  case MetricsOnly

/** Production ports backed by one immutable Spark export selected by deployment configuration. This
  * deliberately does not offer a full-corpus in-memory serving mode.
  */
final class BoundedGraphReaders private (
    val identity: IdentityReader,
    val metrics: MetricReader,
    val communities: CommunityReader,
    val pathSupport: PathSupportReader,
    pathScope: Option[GraphScope],
    val replayScope: ReplayScope = ReplayScope.Full
):
  def supportsPaths(scope: GraphScope): Boolean = pathScope.contains(scope)

object BoundedGraphReaders:
  import BoundedGraphExport.*

  def load(
      client: S3Client,
      scope: GraphScope,
      manifestUri: String,
      manifestSha256: String,
      expectedSnapshotId: Option[String] = None,
      replayScope: ReplayScope = ReplayScope.Full
  ): Either[QueryIssue, BoundedGraphReaders] =
    if client == null || scope == null || replayScope == null || !scope.valid ||
      manifestUri == null || manifestSha256 == null || !IdHash.TextHashPattern.matches(
        manifestSha256
      ) ||
      expectedSnapshotId == null || expectedSnapshotId.exists(id =>
        id == null || !StableIds.isSnapshotId(id)
      )
    then Left(QueryIssue.InvalidRequest("invalid approved graph export configuration"))
    else
      try
        val replay = new BoundedGraphExport(client, scope, manifestUri, manifestSha256)
        expectedSnapshotId.foreach(replay.verifySnapshot)
        Right(build(replay, scope, replayScope))
      catch
        case error: InvalidExport                  => Left(QueryIssue.InvalidData(error.getMessage))
        case _: (SdkException | ExportUnavailable) =>
          Left(QueryIssue.Unavailable("approved graph export could not be read"))
        case NonFatal(_) => Left(QueryIssue.InvalidData("invalid approved graph export"))

  private def build(
      replay: BoundedGraphExport,
      scope: GraphScope,
      replayScope: ReplayScope
  ): BoundedGraphReaders =
    // Scoped so the row vector is garbage once the lookup map exists; the later replays are large.
    val byResearcher =
      val verified = replay
        .records("replay/runtime-metrics", "S3") { (row, uri) =>
          val metric = decode[ResearcherMetrics](row)
          check(
            CollaborationMetrics.inScope(scope, metric),
            "researcher metrics differ from the approved graph view"
          )
          metric -> uri
        }
        .getOrElse(throw new InvalidExport("researcher metrics replay is missing"))
      val rows = verified.map((row, uri) => row.researcherId -> (row, uri)).toMap
      check(rows.size == verified.size, "duplicate researcher metrics in graph replay")
      rows

    val identities = replay.records("replay/runtime-researchers", "S3") { (row, _) =>
      decode[CanonicalResearcher](row)
    }
    identities.foreach { rows =>
      check(
        rows.map(_.researcherId).distinct.size == rows.size,
        "duplicate canonical researcher in graph replay"
      )
      check(
        rows.map(r => r.provenance.runId -> r.provenance.policyVersion).distinct.size <= 1,
        "canonical researchers come from inconsistent identity runs"
      )
    }

    val metricsOnly = replayScope == ReplayScope.MetricsOnly
    // Filtered straight into the eligible records so the raw community rows are not kept alive
    // while the graph shards load.
    val eligibleCommunities =
      if metricsOnly then None
      else
        replay
          .records("replay/dynamodb", "DYNAMODB") { (row, _) => communityRecord(row) }
          .flatMap(rows => communityRows(rows, scope))
    val path =
      if metricsOnly then None
      else
        replay
          .records("replay/graph", "S3") { (row, uri) => graphRecord(row, uri) }
          .flatMap(rows => pathReader(rows, scope))
    new BoundedGraphReaders(
      new ReplayIdentity(identities),
      new ReplayMetrics(scope, byResearcher),
      new ReplayCommunities(
        scope,
        eligibleCommunities,
        byResearcher.view.mapValues(_._1).toMap,
        if metricsOnly then CommunitiesNotReplayed else CommunitiesUnavailable
      ),
      path.getOrElse(if metricsOnly then PathsNotReplayed else UnavailablePaths),
      Option.when(path.nonEmpty)(scope),
      replayScope
    )

  private final class ReplayMetrics(
      scope: GraphScope,
      rows: Map[String, (ResearcherMetrics, String)]
  ) extends MetricReader:
    override private[runtime] def sourceUri(
        view: GraphScope,
        researcherId: String
    ): Option[String] =
      Option.when(view == scope)(rows.get(researcherId).map(_._2)).flatten

    def read(selection: MetricSelection): Either[QueryIssue, MetricRows] =
      if selection.scope != scope || selection.filters != QueryFilters() then
        Left(
          QueryIssue.Unsupported("researcher metrics are unavailable for this graph view or filter")
        )
      else if selection.researcherIds.nonEmpty then
        Right(MetricRows.Complete(selection.researcherIds.flatMap(rows.get).map(_._1)))
      else
        selection.rankingMetric match
          case None         => Left(QueryIssue.InvalidRequest("a ranking metric is required"))
          case Some(metric) =>
            val ranked = rows.valuesIterator
              .flatMap((row, _) => CollaborationMetrics.score(row, metric).map(row -> _))
              .toVector
              .sortBy((row, score) => (-score, row.researcherId))
            Right(
              MetricRows.TopRanked(
                ranked.take(selection.limit).map(_._1),
                Some(rows.size.toLong - ranked.size)
              )
            )

  private final class ReplayIdentity(rows: Option[Vector[CanonicalResearcher]])
      extends IdentityReader:
    def find(lookup: IdentityLookup, limit: Int): Either[QueryIssue, IdentityMatches] =
      rows.toRight(QueryIssue.Unsupported("canonical researcher replay is unavailable")).map {
        source =>
          val matching = source.iterator
            .filter { row =>
              lookup match
                case IdentityLookup.CanonicalId(id)      => row.researcherId == id
                case IdentityLookup.Orcid(id)            => row.orcid.contains(id)
                case IdentityLookup.OpenAlexAuthorId(id) => row.openAlexAuthorIds.contains(id)
                case IdentityLookup.DblpPersonKey(id)    => row.dblpPersonKeys.contains(id)
                case IdentityLookup.ExactName(name)      =>
                  row.normalizedName == name || Normalization.name(row.displayName) == name
            }
            .take(limit + 1)
            .toVector
          IdentityMatches(matching.take(limit).map(IdentityCandidate(_)), matching.size <= limit)
      }

  private type CommunityRow = CommunityMembership | CommunitySize | CrossCommunityEdge |
    PathEvidence

  private def communityRecord(row: ujson.Value): CommunityRow = row("recordType").str match
    case "CommunityMembership" => decode[CommunityMembership](row)
    case "CommunitySize"       => decode[CommunitySize](row)
    case "CrossCommunityEdge"  => decode[CrossCommunityEdge](row)
    case "PathEvidence"        => decode[PathEvidence](row)
    case _                     => throw new InvalidExport("unsupported graph replay record type")

  private def communityRows(
      rows: Vector[CommunityRow],
      scope: GraphScope
  ): Option[CommunityRecords] =
    val memberships = rows.collect { case row: CommunityMembership => row }
    val sizes = rows.collect { case row: CommunitySize => row }
    val edges = rows.collect { case row: CrossCommunityEdge => row }
    check(
      memberships.map(_.researcherId).distinct.size == memberships.size &&
        sizes.map(_.communityId).distinct.size == sizes.size &&
        edges.map(r => r.communityA -> r.communityB).distinct.size == edges.size,
      "duplicate community records in graph replay"
    )
    Option.when(
      (memberships.nonEmpty || sizes.nonEmpty) &&
        memberships.forall(r => scope.matches(r.provenance, r.windowStartYear, r.windowEndYear)) &&
        sizes.forall(r => scope.matches(r.provenance, r.windowStartYear, r.windowEndYear)) &&
        edges.forall(r => scope.matches(r.provenance, r.windowStartYear, r.windowEndYear))
    )(CommunityRecords(memberships, sizes, edges, Vector.empty))

  private final class ReplayCommunities(
      scope: GraphScope,
      rows: Option[CommunityRecords],
      metrics: Map[String, ResearcherMetrics],
      missing: String
  ) extends CommunityReader:
    def read(selection: CommunitySelection): Either[QueryIssue, CommunityRecords] =
      Option
        .when(selection.scope == scope && selection.filters == QueryFilters())(rows)
        .flatten
        .toRight(QueryIssue.Unsupported(missing))
        .map { source =>
          val memberships = source.memberships
            .filter(row =>
              selection.researcherIds.contains(row.researcherId) || selection.communityIds
                .contains(row.communityId)
            )
            .sortBy(_.researcherId)
            .take(selection.limit)
          val primary = selection.communityIds.toSet ++ memberships.map(_.communityId)
          val edges = source.crossEdges
            .filter(row => primary(row.communityA) || primary(row.communityB))
            .sortBy(row => row.communityA -> row.communityB)
            .take(selection.limit)
          val visible = primary ++ edges.flatMap(row => Vector(row.communityA, row.communityB))
          val sizes = source.sizes
            .filter(row => visible(row.communityId))
            .sortBy(_.communityId)
            .take(selection.limit)
          val bridges = memberships.flatMap { row =>
            metrics.get(row.researcherId).filter(_.communityId.contains(row.communityId))
          }
          CommunityRecords(memberships, sizes, edges, bridges)
        }

  private final case class SourcedWork(work: WorkRecord, uri: String)
  private type GraphRow = GraphNode | GraphEdge | CoauthorEdge | SourcedWork

  private def graphRecord(row: ujson.Value, uri: String): GraphRow = row("recordType").str match
    case "GraphNode"    => decode[GraphNode](row)
    case "GraphEdge"    => decode[GraphEdge](row)
    case "CoauthorEdge" => decode[CoauthorEdge](row)
    case "WorkRecord"   => SourcedWork(decode[WorkRecord](row), uri)
    case _              => throw new InvalidExport("unsupported graph replay record type")

  private def pathReader(rows: Vector[GraphRow], scope: GraphScope): Option[PathSupportReader] =
    val coauthors = rows.collect { case row: CoauthorEdge => row }
    val edges = rows.collect { case row: GraphEdge => row }
    val nodes = rows.collect { case row: GraphNode => row }
    check(
      nodes.forall(_.properties.get("graphRunId").contains(scope.runId)),
      "graph vertices have foreign graph membership"
    )
    val works = rows.collect { case row: SourcedWork => row }
    val compatible = coauthors.nonEmpty &&
      coauthors.forall(r => scope.matches(r.provenance, r.windowStartYear, r.windowEndYear)) &&
      edges.forall(r =>
        r.edgeType != EdgeClass.CoauthoredWith ||
          r.provenance.runId == scope.runId && r.provenance.policyVersion.contains(
            scope.metricVersion
          )
      )
    Option.when(compatible) {
      val graph = GraphBatch(nodes, edges, coauthors, works.map(_.work))
      val workSources = works.map(row => row.work.workId -> row.uri).toMap
      new IndexedGraphPathSupportReader(scope.runId, graph, workSources.apply)
    }

  private val CommunitiesUnavailable =
    "community replay is unavailable for this graph view or filter"
  private val CommunitiesNotReplayed =
    "community replay was not loaded (metrics-only replay scope)"

  private final class UnsupportedPaths(reason: String) extends PathSupportReader:
    def read(
        scope: GraphScope,
        edgeIds: Vector[String],
        timeoutMillis: Int
    ): Either[QueryIssue, Vector[PathEdgeSupport]] =
      Left(QueryIssue.Unsupported(reason))

  private val UnavailablePaths = UnsupportedPaths("path support is unavailable for this graph view")
  private val PathsNotReplayed =
    UnsupportedPaths("path support was not loaded (metrics-only replay scope)")
