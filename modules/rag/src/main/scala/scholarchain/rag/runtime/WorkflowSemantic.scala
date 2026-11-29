package scholarchain.rag.runtime

import java.text.Normalizer
import scala.util.control.NonFatal

import scholarchain.core.ids.StableIds
import scholarchain.rag.semantic.{EmbeddingModelVersion, YearWindow}
import scholarchain.storage.embeddings.Embedder
import scholarchain.storage.vectors.VectorIndex

/** A descriptive stage receives only a preplanned query and results from typed exact reads. */
trait WorkflowSemantic:
  def retrieve(
      plan: PlannedQuery,
      windows: Vector[YearWindow],
      researcherIds: Vector[String],
      metrics: Vector[MetricsResult],
      paths: Vector[PathsResult],
      communities: Vector[CommunityResult]
  ): Either[QueryIssue, Vector[SemanticContextResult]]

  private[runtime] def retrieveOnly(
      plan: PlannedQuery,
      windows: Vector[YearWindow]
  ): Either[QueryIssue, Vector[SemanticContextResult]] =
    retrieve(plan, windows, Vector.empty, Vector.empty, Vector.empty, Vector.empty)

trait SemanticFilterLookup:
  /** Resolve each requested label to an exact published vector metadata selector. */
  def resolve(filters: QueryFilters): Either[QueryIssue, Map[String, String]]

object SemanticFilterLookup:
  val unfilteredOnly: SemanticFilterLookup = new SemanticFilterLookup:
    def resolve(filters: QueryFilters): Either[QueryIssue, Map[String, String]] =
      Either.cond(
        filters == QueryFilters(),
        Map.empty,
        QueryIssue.Unsupported("semantic filter labels have no exact selector")
      )

/** Embed the question once and split a fixed vector-result budget across allowlisted targets. */
final class IndexedWorkflowSemantic(
    stage: SemanticContextAgent,
    embedder: Embedder,
    model: EmbeddingModelVersion,
    indexes: Set[VectorIndex],
    filterLookup: SemanticFilterLookup = SemanticFilterLookup.unfilteredOnly,
    approvedRunId: Option[String] = None
) extends WorkflowSemantic:
  require(indexes.nonEmpty && embedder.modelVersion == model.wire)
  require(approvedRunId.forall(StableIds.isRunId), "invalid approved semantic run ID")

  private val runFilter = approvedRunId.map("runId" -> _).toMap

  private final case class Target(index: VectorIndex, selectors: Map[String, String])

  override def retrieve(
      plan: PlannedQuery,
      windows: Vector[YearWindow],
      researcherIds: Vector[String],
      metrics: Vector[MetricsResult],
      paths: Vector[PathsResult],
      communities: Vector[CommunityResult]
  ): Either[QueryIssue, Vector[SemanticContextResult]] =
    retrieveWith(plan, windows, targets(researcherIds, metrics, paths, communities))

  override private[runtime] def retrieveOnly(
      plan: PlannedQuery,
      windows: Vector[YearWindow]
  ): Either[QueryIssue, Vector[SemanticContextResult]] =
    import VectorIndex.*
    val available = Vector(TopicInstitution, Paper, Researcher, Community, Path)
      .filter(indexes.contains)
      .map(Target(_, Map.empty))
    retrieveWith(plan, windows, available)

  private def retrieveWith(
      plan: PlannedQuery,
      windows: Vector[YearWindow],
      searches: Vector[Target]
  ): Either[QueryIssue, Vector[SemanticContextResult]] =
    val cap = plan.retrieval.vectorLimit
    val filters = plan.constraints.filters
    if windows.isEmpty || windows.size > 2 || cap < 1 || cap > QueryBounds.MaxVectorLimit then
      return Left(QueryIssue.InvalidRequest("invalid semantic query bounds"))
    for
      selectors <- filterLookup.resolve(filters)
      _ <- validateFilterFields(filters, selectors)
      results <- retrieveSelected(
        plan.plan.question,
        windows,
        searches,
        selectors,
        cap
      )
    yield results

  private def validateFilterFields(
      filters: QueryFilters,
      selectors: Map[String, String]
  ): Either[QueryIssue, Unit] =
    val defined = Vector(
      "topicId" -> filters.topics,
      "institutionId" -> filters.institutions,
      "venueId" -> filters.venues
    )
    val expected = defined.collect { case (key, labels) if labels.nonEmpty => key }.toSet
    Either.cond(
      defined.forall(_._2.size <= 1) && selectors.keySet == expected,
      (),
      QueryIssue.Unsupported("semantic filters are unavailable as exact selectors")
    )

  private def retrieveSelected(
      question: String,
      windows: Vector[YearWindow],
      targets: Vector[Target],
      filters: Map[String, String],
      cap: Int
  ): Either[QueryIssue, Vector[SemanticContextResult]] =
    val searches = targets
      .flatMap(target => windows.map(window => (target, window)))
      .take(math.min(cap, 12))
    if searches.isEmpty then return Right(Vector.empty)
    val embedding =
      try Right(embedder.embed(Normalizer.normalize(question, Normalizer.Form.NFC)))
      catch case NonFatal(_) => Left(QueryIssue.Unavailable("semantic query embedding failed"))
    embedding.flatMap { vector =>
      val perSearch = cap / searches.size
      val extra = cap % searches.size
      searches.zipWithIndex.foldLeft[Either[QueryIssue, Vector[SemanticContextResult]]](
        Right(Vector.empty)
      ) { case (acc, ((target, window), ordinal)) =>
        acc.flatMap { results =>
          val limit = perSearch + (if ordinal < extra then 1 else 0)
          stage
            .retrieve(
              SemanticSelection(
                target.index,
                vector,
                model,
                limit,
                Some(window),
                filters ++ target.selectors ++ runFilter
              )
            )
            .map(results :+ _)
        }
      }
    }

  private def targets(
      researcherIds: Vector[String],
      metrics: Vector[MetricsResult],
      paths: Vector[PathsResult],
      communities: Vector[CommunityResult]
  ): Vector[Target] =
    import VectorIndex.*
    val ranked = metrics.flatMap(_.records.take(2).map(_.researcherId))
    val members = communities.flatMap(_.records.memberships.map(_.communityId))
    val works = paths.flatMap(
      _.paths.take(2).flatMap(_.hops.flatMap(hop => hop.publications.take(2).map(_.work.workId)))
    ) ++ metrics.flatMap(_.records.take(2).flatMap(_.maximumTeamWorkIds.take(2)))
    val pathsSearch = paths.flatMap { result =>
      result.selection.toId.map(to =>
        Target(
          Path,
          Map(
            "startResearcherId" -> result.selection.fromId,
            "endResearcherId" -> to
          )
        )
      )
    }
    val researchers = (researcherIds ++ ranked).distinct
      .take(3)
      .map(id => Target(Researcher, Map("researcherId" -> id)))
    val community = members.distinct.take(3).map(id => Target(Community, Map("communityId" -> id)))
    val papers = works.distinct.take(3).map(id => Target(Paper, Map("workId" -> id)))
    val overview = Vector(Target(TopicInstitution, Map.empty))
    (pathsSearch ++ researchers ++ community ++ papers ++ overview)
      .filter(target => indexes.contains(target.index))
      .distinct
