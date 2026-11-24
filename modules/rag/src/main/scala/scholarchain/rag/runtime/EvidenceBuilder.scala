package scholarchain.rag.runtime

import java.nio.charset.StandardCharsets.UTF_8
import scala.util.control.NonFatal

import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.Validator
import scholarchain.core.wire.StrictJson.{ReadWriter, macroRW, write}
import scholarchain.rag.semantic.{ScoredSemanticPassage, YearWindow}

private object EvidenceCodecs:
  given ReadWriter[YearWindow] = macroRW
  given ReadWriter[GraphScope] = macroRW

import EvidenceCodecs.given

final case class IdentityFact(
    researcher: CanonicalResearcher,
    confidence: Option[Double],
    acceptedAliases: Vector[String],
    coauthorHints: Vector[String]
) derives ReadWriter

final case class PathFact(
    scope: GraphScope,
    researcherIds: Vector[String],
    hopEvidenceIds: Vector[String],
    shortestWithinDepth: Option[Int]
) derives ReadWriter

/** The edge retains exact graph values and the representative work IDs included in the bundle. */
final case class HopFact(
    scope: GraphScope,
    fromId: String,
    toId: String,
    relationshipId: String,
    edge: CoauthorEdge,
    publicationEvidenceIds: Vector[String]
) derives ReadWriter

final case class PublicationFact(
    workId: String,
    title: String,
    year: Int,
    sourceUri: String,
    provenance: Provenance
) derives ReadWriter

final case class MetricFact(record: ResearcherMetrics, sourceUri: String) derives ReadWriter

enum DeterministicFact derives ReadWriter:
  case Identity(value: IdentityFact)
  case Metric(value: MetricFact)
  case Membership(value: CommunityMembership)
  case CommunitySize(value: scholarchain.core.model.CommunitySize)
  case CrossCommunity(value: CrossCommunityEdge)
  case Path(value: PathFact)
  case Hop(value: HopFact)
  case Publication(value: PublicationFact)

final case class DeterministicEvidence(itemId: String, fact: DeterministicFact) derives ReadWriter

/** A query-time observation. Selection ordinal indexes the bundle inputs' semantic selections. */
final case class SemanticObservation(
    selectionOrdinal: Int,
    index: String,
    embeddingModel: String,
    vectorKey: String,
    distance: Option[Float]
) derives ReadWriter

/** The first accepted view plus scored observations for the same immutable chunk. The excerpt is
  * untrusted data. Distances from different selections have separate meanings.
  */
final case class DescriptiveEvidence(
    itemId: String,
    index: String,
    embeddingModel: String,
    passage: ScoredSemanticPassage,
    observations: Vector[SemanticObservation] = Vector.empty
) derives ReadWriter

final case class RuntimeEvidenceBundle private[runtime] (
    bundle: EvidenceBundle,
    deterministic: Vector[DeterministicEvidence],
    descriptive: Vector[DescriptiveEvidence],
    truncated: Boolean
) derives ReadWriter:
  def toJson: String = write(this)

  def deterministicById: Map[String, DeterministicFact] =
    deterministic.map(entry => entry.itemId -> entry.fact).toMap

  def descriptiveById: Map[String, DescriptiveEvidence] =
    descriptive.map(entry => entry.itemId -> entry).toMap

final case class EvidenceInputs(
    identity: Option[IdentityResolution] = None,
    metrics: Vector[MetricsResult] = Vector.empty,
    communities: Vector[CommunityResult] = Vector.empty,
    paths: Vector[PathsResult] = Vector.empty,
    semantic: Vector[SemanticContextResult] = Vector.empty
)

final case class EvidenceLimits(maxItems: Int, maxBytes: Int, maxMillis: Int):
  require(maxItems > 0 && maxBytes > 0 && maxMillis > 0, "invalid evidence limits")

final class EvidenceBuilder(limits: EvidenceLimits, nanoTime: () => Long = () => System.nanoTime()):
  import EvidenceBuilder.*

  def build(
      queryId: String,
      provenance: Provenance,
      inputs: EvidenceInputs
  ): Either[QueryIssue, RuntimeEvidenceBundle] =
    val started = nanoTime()
    def expired: Boolean = nanoTime() - started >= limits.maxMillis.toLong * 1000000L
    def materialize(entries: Vector[Candidate], truncated: Boolean): RuntimeEvidenceBundle =
      val items = entries.map(_.item)
      val id = StableIds.evidenceBundleId(queryId, items.map(_.evidenceId))
      RuntimeEvidenceBundle(
        EvidenceBundle(id, queryId, items, provenance),
        entries.flatMap(entry =>
          entry.detail.left.toOption.map(DeterministicEvidence(entry.id, _))
        ),
        entries.flatMap(_.detail.toOption),
        truncated
      )

    if !StableIds.isQueryId(queryId) || Validator.provenance.validate(provenance).nonEmpty then
      Left(QueryIssue.InvalidRequest("invalid evidence bundle identity or provenance"))
    else
      try
        var accepted = Vector.empty[String]
        var byId = Map.empty[String, Candidate]
        var truncated = false
        val groups = candidates(inputs)
        if byteSize(materialize(Vector.empty, truncated = false)) > limits.maxBytes then
          return Left(QueryIssue.InvalidRequest("evidence byte limit cannot fit the envelope"))
        while groups.hasNext && !expired do
          val group = groups.next().distinct
          val reconciled = group.map(candidate =>
            byId.get(candidate.id).fold(Option(candidate))(previous => previous.merge(candidate))
          )
          if group.map(_.id).distinct.size != group.size ||
            reconciled.exists(_.isEmpty) ||
            group.exists(candidate => Validator.evidenceItem.validate(candidate.item).nonEmpty)
          then return Left(QueryIssue.InvalidData("invalid or conflicting evidence item"))

          val updates =
            reconciled.flatten.filterNot(candidate => byId.get(candidate.id).contains(candidate))
          val newIds = updates.map(_.id).filterNot(byId.contains)
          if newIds.size > limits.maxItems - accepted.size then truncated = true
          else if updates.nonEmpty then
            val nextById = byId ++ updates.map(entry => entry.id -> entry)
            val next = accepted ++ newIds
            if !expired && byteSize(
                materialize(next.map(nextById), truncated = false)
              ) <= limits.maxBytes &&
              !expired
            then
              accepted = next
              byId = nextById
            else truncated = true

        Right(materialize(accepted.map(byId), truncated || groups.hasNext))
      catch case NonFatal(_) => Left(QueryIssue.InvalidData("evidence cannot be encoded"))

object EvidenceBuilder:
  private final case class Candidate(
      item: EvidenceItem,
      detail: Either[DeterministicFact, DescriptiveEvidence]
  ):
    def id: String = item.evidenceId

    def merge(other: Candidate): Option[Candidate] =
      if this == other then Some(this)
      else
        (detail, other.detail) match
          case (Right(first), Right(next))
              if item.copy(text = other.item.text) == other.item &&
                first.passage.passage.compatibleChunk(next.passage.passage) =>
            val observations = (first.observations ++ next.observations).distinct
            Some(copy(detail = Right(first.copy(observations = observations))))
          case _ => None

  private def byteSize(bundle: RuntimeEvidenceBundle): Int = bundle.toJson.getBytes(UTF_8).length

  private def candidates(inputs: EvidenceInputs): Iterator[Vector[Candidate]] =
    val identities = inputs.identity.iterator.flatMap(_.seeds.iterator).collect {
      case SeedIdentity(_, _, IdentityStatus.Resolved, Vector(candidate)) =>
        val row = candidate.researcher
        val uri = s"urn:scholarchain:identity:${row.provenance.runId}:${row.researcherId}"
        val fact = IdentityFact(
          row,
          candidate.confidence,
          candidate.acceptedAliases,
          candidate.coauthorHints
        )
        Vector(
          deterministic(
            EvidenceType.MatchDecision,
            Vector(row.researcherId),
            uri,
            row.provenance,
            DeterministicFact.Identity(fact)
          )
        )
    }
    val paths = inputs.paths.iterator.flatMap { result =>
      result.paths.iterator.map(pathGroup(result, _))
    }
    val metrics = inputs.metrics.iterator.flatMap(result =>
      result.records.iterator.map(row =>
        Vector(metric(result.scope, row, result.sourceUris.get(row.researcherId)))
      )
    )
    val communities = inputs.communities.iterator.flatMap(communityGroups)
    val semantic = inputs.semantic.iterator.zipWithIndex.flatMap { (result, ordinal) =>
      result.passages.iterator.map { scored =>
        val passage = scored.passage
        // Phase 8 records the source dataset and pointers, without a trusted snapshot field.
        // Cite the derived chunk here and keep its dataset and embedding revision in the detail.
        val chunkProvenance = Provenance(
          SourceType.ScholarChain,
          Vector(passage.documentId),
          None,
          passage.runId,
          passage.policyVersion,
          passage.promptVersion
        )
        val item = itemFor(
          EvidenceType.TextChunk,
          Vector(passage.entityId),
          passage.textS3Uri,
          chunkProvenance,
          chunkId = Some(passage.documentId),
          text = Some(passage.excerpt)
        )
        val observation = SemanticObservation(
          ordinal,
          result.index,
          result.embeddingModel,
          passage.vectorKey,
          scored.distance
        )
        Vector(
          Candidate(
            item,
            Right(
              DescriptiveEvidence(
                item.evidenceId,
                result.index,
                result.embeddingModel,
                scored,
                Vector(observation)
              )
            )
          )
        )
      }
    }
    identities ++ paths ++ metrics ++ communities ++ semantic

  private def metric(
      scope: GraphScope,
      row: ResearcherMetrics,
      shard: Option[String] = None
  ): Candidate =
    val uri = shard match
      case Some(source) => s"urn:scholarchain:researcher-metric:$source:${row.researcherId}"
      case None         => s"${scopeUri(scope)}:researcher-metric:${row.researcherId}"
    deterministic(
      EvidenceType.Metric,
      Vector(row.researcherId),
      uri,
      row.provenance,
      DeterministicFact.Metric(MetricFact(row, uri))
    )

  private def communityGroups(result: CommunityResult): Iterator[Vector[Candidate]] =
    val scope = result.scope
    val records = result.records
    val uri = scopeUri(scope)
    val memberships = records.memberships.iterator.map { row =>
      deterministic(
        EvidenceType.Metric,
        Vector(row.researcherId, row.communityId).distinct,
        s"$uri:community-member:${row.communityId}:${row.researcherId}",
        row.provenance,
        DeterministicFact.Membership(row)
      )
    }
    val sizes = records.sizes.iterator.map { row =>
      deterministic(
        EvidenceType.Metric,
        Vector(row.communityId),
        s"$uri:community-size:${row.communityId}",
        row.provenance,
        DeterministicFact.CommunitySize(row)
      )
    }
    val crossEdges = records.crossEdges.iterator.map { row =>
      deterministic(
        EvidenceType.Metric,
        Vector(row.communityA, row.communityB),
        s"$uri:cross-community:${row.communityA}:${row.communityB}",
        row.provenance,
        DeterministicFact.CrossCommunity(row)
      )
    }
    val metrics = records.bridgeMetrics.iterator.map(row => metric(scope, row))
    (memberships ++ sizes ++ crossEdges ++ metrics).map(Vector(_))

  private def pathGroup(result: PathsResult, path: CollaborationPath): Vector[Candidate] =
    val scope = result.scope
    val uri = scopeUri(scope)
    val hopGroups = path.hops.map { hop =>
      val nodes = Vector(hop.fromId, hop.toId)
      val works = hop.publications
        .map { publication =>
          val work = publication.work
          deterministic(
            EvidenceType.Publication,
            Vector(work.workId),
            publication.sourceUri,
            work.provenance,
            DeterministicFact.Publication(
              PublicationFact(
                work.workId,
                work.title,
                work.year.get,
                publication.sourceUri,
                work.provenance
              )
            ),
            workId = Some(work.workId)
          )
        }
        .sortBy(_.id)
      val supportedWorkIds = hop.publications.map(_.work.workId).sorted
      val edge = hop.edge.copy(representativeWorkIds = supportedWorkIds)
      val fact = HopFact(scope, hop.fromId, hop.toId, hop.relationshipId, edge, works.map(_.id))
      val hopItem = deterministic(
        EvidenceType.CoauthorEdge,
        nodes,
        s"$uri:relationship:${hop.relationshipId}",
        hop.relationshipProvenance,
        DeterministicFact.Hop(fact),
        graphPath = Some(nodes)
      )
      hopItem -> works
    }
    val shortest = result.selection.toId.map(_ => result.selection.maxDepth)
    val kind = shortest.map(depth => s"shortest:$depth").getOrElse("direct")
    val fact = PathFact(
      scope,
      path.researcherIds,
      hopGroups.map(_._1.id),
      shortest
    )
    val provenance = Provenance(
      SourceType.ScholarChain,
      path.hops.map(_.relationshipId),
      None,
      scope.runId,
      Some(scope.metricVersion),
      None
    )
    val pathItem = deterministic(
      EvidenceType.GraphPath,
      path.researcherIds,
      s"$uri:path:$kind",
      provenance,
      DeterministicFact.Path(fact),
      graphPath = Some(path.researcherIds)
    )
    pathItem +: hopGroups.flatMap((hop, works) => hop +: works)

  private def deterministic(
      evidenceType: EvidenceType,
      subjects: Vector[String],
      uri: String,
      provenance: Provenance,
      fact: DeterministicFact,
      workId: Option[String] = None,
      graphPath: Option[Vector[String]] = None
  ): Candidate =
    Candidate(itemFor(evidenceType, subjects, uri, provenance, workId, graphPath), Left(fact))

  private def itemFor(
      evidenceType: EvidenceType,
      subjects: Vector[String],
      uri: String,
      provenance: Provenance,
      workId: Option[String] = None,
      graphPath: Option[Vector[String]] = None,
      chunkId: Option[String] = None,
      text: Option[String] = None
  ): EvidenceItem =
    val id = StableIds.evidenceId(evidenceType, workId, uri, chunkId, graphPath)
    EvidenceItem(id, evidenceType, workId, subjects, uri, chunkId, graphPath, 0.0, text, provenance)

  private def scopeUri(scope: GraphScope): String =
    val version = IdHash.digest("scholarchain/evidence-metric-version/v1", Seq(scope.metricVersion))
    s"urn:scholarchain:graph:${scope.runId}:$version:${scope.window.start}:${scope.window.end}"
