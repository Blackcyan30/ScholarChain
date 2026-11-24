package scholarchain.rag.runtime

import scholarchain.core.model.{
  CommunityMembership,
  CommunitySize,
  CrossCommunityEdge,
  ResearcherMetrics
}
import scholarchain.core.validation.ExportValidators

final case class CommunitySelection(
    scope: GraphScope,
    filters: QueryFilters = QueryFilters(),
    researcherIds: Vector[String] = Vector.empty,
    communityIds: Vector[String] = Vector.empty,
    limit: Int = 100
)

final case class CommunityRecords(
    memberships: Vector[CommunityMembership],
    sizes: Vector[CommunitySize],
    crossEdges: Vector[CrossCommunityEdge],
    bridgeMetrics: Vector[ResearcherMetrics]
)

trait CommunityReader:
  /** Use one exact graph view and apply all filters before returning at most selection.limit rows
    * per collection. Membership and metric rows describe requested researchers or explicitly
    * selected communities. Sizes may also describe neighbor communities supported by crossEdges.
    * Return Unsupported if the backing store cannot serve the requested scope and filters.
    */
  def read(selection: CommunitySelection): Either[QueryIssue, CommunityRecords]

final case class CommunityResult(
    selection: CommunitySelection,
    records: CommunityRecords,
    neighborCommunityIds: Vector[String]
):
  def scope: GraphScope = selection.scope

final class CommunityAnalyst(reader: CommunityReader):
  def retrieve(selection: CommunitySelection): Either[QueryIssue, CommunityResult] =
    if !selection.scope.valid || !QueryBounds.filters(selection.filters) ||
      !QueryBounds.researcherIds(selection.researcherIds, QueryBounds.MaxGraphLimit) ||
      !QueryBounds.researcherIds(selection.communityIds) ||
      (selection.researcherIds.isEmpty && selection.communityIds.isEmpty) ||
      selection.limit < 1 || selection.limit > QueryBounds.MaxGraphLimit
    then Left(QueryIssue.InvalidRequest("invalid community selection"))
    else reader.read(selection).flatMap(rows => validate(selection, rows))

  private def validate(
      selection: CommunitySelection,
      rows: CommunityRecords
  ): Either[QueryIssue, CommunityResult] =
    val scope = selection.scope
    val members = rows.memberships.map(row => row.researcherId -> row.communityId).toMap
    val primary = selection.communityIds.toSet ++ members.values
    val neighbors = rows.crossEdges.iterator
      .flatMap(edge => Iterator(edge.communityA, edge.communityB))
      .filterNot(primary.contains)
      .toSet
    val validSizes =
      rows.sizes.size <= selection.limit &&
        rows.sizes.map(_.communityId).distinct.size == rows.sizes.size &&
        rows.sizes.forall(row =>
          (primary.contains(row.communityId) || neighbors.contains(row.communityId)) &&
            scope.matches(row.provenance, row.windowStartYear, row.windowEndYear) &&
            ExportValidators.communitySize.validate(row).isEmpty
        )
    val validMembership =
      rows.memberships.size <= selection.limit && members.size == rows.memberships.size &&
        rows.memberships.forall(row =>
          (selection.researcherIds.contains(row.researcherId) || selection.communityIds
            .contains(row.communityId)) &&
            scope.matches(row.provenance, row.windowStartYear, row.windowEndYear) &&
            ExportValidators.communityMembership.validate(row).isEmpty
        ) && rows.sizes.forall(row =>
          members.values.count(_ == row.communityId).toLong <= row.memberCount
        )
    val validEdges =
      rows.crossEdges.size <= selection.limit &&
        rows.crossEdges
          .map(row => (row.communityA, row.communityB))
          .distinct
          .size == rows.crossEdges.size &&
        rows.crossEdges.forall(row =>
          (primary.contains(row.communityA) || primary.contains(row.communityB)) &&
            scope.matches(row.provenance, row.windowStartYear, row.windowEndYear) &&
            ExportValidators.crossCommunityEdge.validate(row).isEmpty
        )
    val validMetrics =
      rows.bridgeMetrics.size <= selection.limit &&
        rows.bridgeMetrics.map(_.researcherId).distinct.size == rows.bridgeMetrics.size &&
        rows.bridgeMetrics.forall(row =>
          members.get(row.researcherId).exists(row.communityId.contains) &&
            CollaborationMetrics.inScope(scope, row)
        )
    if validSizes && validMembership && validEdges && validMetrics then
      Right(CommunityResult(selection, rows, neighbors.toVector.sorted))
    else
      Left(
        QueryIssue.InvalidData("community records do not match the selected scope or membership")
      )
