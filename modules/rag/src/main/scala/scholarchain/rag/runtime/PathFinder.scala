package scholarchain.rag.runtime

import java.net.URI
import scala.util.Try

import scholarchain.core.ids.{ExportHashFields, StableIds}
import scholarchain.core.model.{CoauthorEdge, EdgeClass, Provenance, WorkRecord}
import scholarchain.core.validation.Validator
import scholarchain.core.wire.StrictJson.ReadWriter

/** None requests direct collaborators. A distinct target requests the minimum hop count. */
final case class PathSelection(
    scope: GraphScope,
    fromId: String,
    toId: Option[String],
    maxDepth: Int,
    limit: Int,
    timeoutMillis: Int,
    filters: QueryFilters = QueryFilters()
)

final case class PathPublication(work: WorkRecord, sourceUri: String) derives ReadWriter

final case class CoauthorHop(
    fromId: String,
    toId: String,
    relationshipId: String,
    relationshipProvenance: Provenance,
    edge: CoauthorEdge,
    publications: Vector[PathPublication]
)

final case class CollaborationPath(researcherIds: Vector[String], hops: Vector[CoauthorHop])

final case class PathsResult private[runtime] (
    selection: PathSelection,
    paths: Vector[CollaborationPath]
):
  def scope: GraphScope = selection.scope

  /** A successful empty search is scoped to this view and its requested depth. */
  def noMatchWithinBound: Boolean = paths.isEmpty

  /** A full page may have additional ties or neighbors. */
  def resultLimitReached: Boolean = paths.size == selection.limit

trait PathReader:
  /** Read one exact view and return only the shortest ties, or direct collaborators. An empty
    * vector means the bounded search completed successfully. Keep exact edge values and attach the
    * first MaxPublicationsPerHop representative works ordered by canonical work ID. Return an issue
    * on timeout.
    */
  def read(selection: PathSelection): Either[QueryIssue, Vector[CollaborationPath]]

final class PathFinder(reader: PathReader):
  def retrieve(selection: PathSelection): Either[QueryIssue, PathsResult] =
    for
      _ <- PathFinder.validateSelection(selection)
      paths <- reader.read(selection)
      result <- PathFinder.validateResult(selection, paths)
    yield result

object PathFinder:
  val MaxTimeoutMillis = 5000
  val MaxPublicationsPerHop = 100

  private[runtime] def retainedPublicationIds(edge: CoauthorEdge): Vector[String] =
    edge.representativeWorkIds.sorted.take(MaxPublicationsPerHop)

  private[runtime] def validateSelection(selection: PathSelection): Either[QueryIssue, Unit] =
    if !selection.scope.valid || !StableIds.isResearcherId(selection.fromId) ||
      selection.toId.exists(id => id == selection.fromId || !StableIds.isResearcherId(id)) ||
      selection.maxDepth < 1 || selection.maxDepth > QueryBounds.MaxPathDepth ||
      selection.limit < 1 || selection.limit > QueryBounds.MaxGraphLimit ||
      selection.timeoutMillis < 1 || selection.timeoutMillis > MaxTimeoutMillis ||
      !QueryBounds.filters(selection.filters)
    then Left(QueryIssue.InvalidRequest("invalid path selection"))
    else if selection.filters != QueryFilters() then
      Left(QueryIssue.Unsupported("the exact graph view does not serve path attribute filters"))
    else Right(())

  private[runtime] def validateResult(
      selection: PathSelection,
      paths: Vector[CollaborationPath]
  ): Either[QueryIssue, PathsResult] =
    val nodeSequences = paths.map(_.researcherIds)
    if paths.size > selection.limit || nodeSequences.distinct.size != paths.size ||
      paths.map(_.hops.size).distinct.size > 1 || !paths.forall(path => validPath(selection, path))
    then Left(QueryIssue.InvalidData("graph path rows do not match the selected view or support"))
    else Right(PathsResult(selection, paths.sortBy(_.researcherIds.mkString("|"))))

  private def validPath(selection: PathSelection, path: CollaborationPath): Boolean =
    val ids = path.researcherIds
    path.hops.nonEmpty && path.hops.size <= selection.maxDepth &&
    ids.size == path.hops.size + 1 && ids.distinct == ids && ids.forall(StableIds.isResearcherId) &&
    ids.head == selection.fromId &&
    selection.toId.fold(path.hops.size == 1)(_ == ids.last) &&
    path.hops.zip(ids.zip(ids.tail)).forall { case (hop, (from, to)) =>
      hop.fromId == from && hop.toId == to && validHop(selection.scope, hop)
    }

  private def validHop(scope: GraphScope, hop: CoauthorHop): Boolean =
    val edge = hop.edge
    val publicationIds = hop.publications.map(_.work.workId)
    val years = hop.publications.flatMap(_.work.year)
    val remaining = edge.jointPublicationCount - publicationIds.size.toLong
    val missingYears = Set(edge.firstCollaborationYear, edge.lastCollaborationYear) -- years
    Vector(edge.researcherA, edge.researcherB) == Vector(hop.fromId, hop.toId).sorted &&
    scope.matches(edge.provenance, edge.windowStartYear, edge.windowEndYear) &&
    scope.matches(hop.relationshipProvenance, edge.windowStartYear, edge.windowEndYear) &&
    Validator.coauthorEdge.validate(edge).isEmpty &&
    Validator.provenance.validate(hop.relationshipProvenance).isEmpty &&
    hop.relationshipId == StableIds.graphEdgeId(
      EdgeClass.CoauthoredWith,
      edge.researcherA,
      edge.researcherB,
      scope.metricVersion,
      hop.relationshipProvenance.sourceRecordIds
    ) && publicationIds.sorted == retainedPublicationIds(edge) && missingYears.size <= remaining &&
    years.size == publicationIds.size && years.forall(year =>
      year >= edge.firstCollaborationYear && year <= edge.lastCollaborationYear
    ) && hop.publications.forall(publication =>
      Validator.workRecord.validate(publication.work).isEmpty && sourceUri(publication.sourceUri)
    )

  private[runtime] def sourceUri(value: String): Boolean =
    value != null && value.length <= 2048 && ExportHashFields.valid(value) &&
      Try(URI.create(value)).toOption.exists(_.isAbsolute)
