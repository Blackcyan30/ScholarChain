package scholarchain.spark

import org.apache.spark.HashPartitioner
import org.apache.spark.rdd.RDD
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.{ExternalIds, StableIds}
import scholarchain.core.model.*

private[spark] final case class LinkEvidence(confidence: Double, sourceRuns: Set[String]):
  def merge(other: LinkEvidence): LinkEvidence =
    LinkEvidence(confidence.min(other.confidence), sourceRuns ++ other.sourceRuns)

private[spark] final case class AcceptedIdentity(
    workAliases: RDD[(String, (WorkRecord, LinkEvidence))],
    authors: RDD[(String, (String, LinkEvidence))],
    researcherSources: RDD[(String, Set[String])],
    checkpointedLabels: RDD[(String, String)]
)

private[spark] object AcceptedIdentity extends Serializable:
  val Policy = "accepted-pair-components-v2"
  val MaxRounds = 64

  def resolve(
      input: SparkInputs,
      works: RDD[(String, WorkRecord)],
      mentions: RDD[(String, AuthorMention)],
      hash: HashPartitioner
  ): Option[AcceptedIdentity] =
    val accepted = input.decisions.filter(d =>
      d.decision == MatchOutcome.Accepted && compatible(d.sourceId, d.targetId)
    )
    if accepted.isEmpty() then None
    else
      val explicit = accepted.map { decision =>
        require(
          !decision.features.exists((key, value) =>
            key.startsWith("identifierConflict.") && value > 0.0
          ),
          "an accepted decision carries authoritative conflict evidence"
        )
        decision.sourceId -> decision.targetId
      }
      val researcherVertices = explicit
        .flatMap((a, b) => Vector(a, b))
        .filter(StableIds.isResearcherId)
        .map(_ -> ())
        .reduceByKey(hash, (_, _) => ())
      // A provisional identity only participates when an accepted decision names it.
      val implied = mentions.values
        .flatMap { m =>
          Set(provisionalId(m), unresolvedId(m.mentionId)).iterator.map(_ -> m.mentionId)
        }
        .join(researcherVertices, hash)
        .map { case (id, (mention, _)) => id -> mention }
      val labels = components(explicit.union(implied), hash)
      try
        val workLabels = labels.filter((id, _) => StableIds.isWorkId(id))
        val authorLabels = labels.filter((id, _) => !StableIds.isWorkId(id))
        val workMembers = workLabels.leftOuterJoin(works, hash).mapValues { (group, w) =>
          group -> w.getOrElse(throw IllegalArgumentException("accepted link has a missing work"))
        }
        val authorMembers =
          authorLabels.leftOuterJoin(mentions, hash).map { case (id, (group, mention)) =>
            require(
              !StableIds.isMentionId(id) || mention.nonEmpty,
              s"accepted link has a missing author mention $id"
            )
            id -> (group, mention)
          }

        val evidence = accepted
          .map(d =>
            d.sourceId ->
              LinkEvidence(d.confidence, Set(d.provenance.runId))
          )
          .join(labels, hash)
          .values
          .map((e, group) => group -> e)
          .reduceByKey(hash, _.merge(_))
        val workCanonical = workMembers.values
          .reduceByKey(
            hash,
            (a, b) =>
              if Ordering[(Boolean, Boolean, String)].lteq(workOrder(a), workOrder(b)) then a else b
          )
          .join(evidence, hash)
        val workAliases = workLabels
          .map((source, group) => group -> source)
          .join(workCanonical, hash)
          .values
        val authorCanonical = authorMembers
          .map { case (id, (group, mention)) => group -> anchor(id, mention) }
          .reduceByKey(hash, (a, b) => if Ordering[(Int, String, String)].lteq(a, b) then a else b)
          .mapValues(_._3)
          .join(evidence, hash)
        val authorEndpoints = authorLabels
          .map((id, group) => group -> id)
          .join(authorCanonical, hash)
          .values

        val workIds = workAliases.mapValues(_._1.workId)
        val authorIds = authorEndpoints.mapValues(_._1)
        val workFacts = workMembers.values.flatMap((group, w) =>
          workIdentifiers(w).map((family, value) => (group, family) -> value)
        )
        val metadataFacts = input.metadata
          .map(m => m.workId -> m)
          .join(workLabels, hash)
          .values
          .flatMap { (m, group) =>
            m.identifiers.flatMap(i => normalizedWorkId(i).map((f, value) => (group, f) -> value))
          }
        val authorFacts =
          authorMembers.join(authorIds, hash).flatMap { case (id, ((_, mention), canonical)) =>
            authorIdentifiers(id, mention).map((family, value) => (canonical, family) -> value)
          }
        workFacts
          .union(metadataFacts)
          .union(authorFacts)
          .reduceByKey(
            hash,
            (a, b) => {
              require(a == b, "contradictory authoritative identifiers in an accepted component")
              a
            }
          )
          .count()
        validateRejectedPairs(input.decisions, workIds.union(authorIds), hash)

        val authors = authorEndpoints.filter((id, _) => StableIds.isMentionId(id))
        val mentionSources = authors.map { case (id, (canonical, _)) => canonical -> Set(id) }
        val decisionSources = accepted
          .map { d =>
            // Native record keys remain in the input decision bound by its producer run.
            val stableEvidence = d.provenance.sourceRecordIds.iterator.filter(StableIds.isStableId)
            d.sourceId -> (stableEvidence.toSet + d.sourceId + d.targetId + d.provenance.runId)
          }
          .join(authorIds, hash)
          .values
          .map((sources, canonical) => canonical -> sources)
        val researcherSources = mentionSources.union(decisionSources).reduceByKey(hash, _ ++ _)
        Some(AcceptedIdentity(workAliases, authors, researcherSources, labels))
      catch
        case e: Exception =>
          labels.unpersist()
          throw e

  private def compatible(a: String, b: String): Boolean =
    def author(id: String) = StableIds.isMentionId(id) || StableIds.isResearcherId(id)
    StableIds.isWorkId(a) && StableIds.isWorkId(b) || author(a) && author(b)

  private def validateRejectedPairs(
      decisions: RDD[MatchDecision],
      canonicalIds: RDD[(String, String)],
      hash: HashPartitioner
  ): Unit =
    def fallback(id: String): String = if StableIds.isMentionId(id) then unresolvedId(id) else id
    val contradictions = decisions
      .filter(d => d.decision == MatchOutcome.Conflict || d.decision == MatchOutcome.Rejected)
      .filter(d => compatible(d.sourceId, d.targetId))
      .map(d => d.sourceId -> d.targetId)
      .leftOuterJoin(canonicalIds, hash)
      .map { case (source, (target, canonical)) => target -> (source, canonical) }
      .leftOuterJoin(canonicalIds, hash)
      .filter { case (target, ((source, a), b)) =>
        (a.nonEmpty || b.nonEmpty) && a.getOrElse(fallback(source)) == b.getOrElse(fallback(target))
      }
      .count()
    require(contradictions == 0L, "accepted identities contain conflicting or rejected pairs")

  private def components(
      edges: RDD[(String, String)],
      hash: HashPartitioner
  ): RDD[(String, String)] =
    val adjacency = edges
      .flatMap((a, b) => Iterator(a -> b, b -> a))
      .distinct(hash.numPartitions)
      .partitionBy(hash)
      .persist(StorageLevel.MEMORY_AND_DISK)
    var labels = adjacency.keys
      .map(id => id -> id)
      .reduceByKey(hash, minimum)
      .persist(StorageLevel.MEMORY_AND_DISK)
    try
      var rounds = 0
      var changed = true
      while changed && rounds < MaxRounds do
        val previous = labels
        labels = adjacency
          .join(previous, hash)
          .values
          .map((neighbor, label) => neighbor -> label)
          .union(previous)
          .reduceByKey(hash, minimum)
          .persist(StorageLevel.MEMORY_AND_DISK)
        labels.localCheckpoint()
        try changed = previous.join(labels, hash).values.filter((a, b) => a != b).count() != 0L
        finally previous.unpersist()
        rounds += 1
      require(!changed, s"accepted identity links did not converge in $MaxRounds rounds")
      labels
    catch
      case e: Exception =>
        labels.unpersist()
        throw e
    finally adjacency.unpersist()

  private def minimum(a: String, b: String): String = if a <= b then a else b

  private def workOrder(w: WorkRecord): (Boolean, Boolean, String) =
    (w.year.isEmpty, w.source != SourceType.Crossref, w.workId)

  private def authorIdentifiers(
      id: String,
      mention: Option[AuthorMention]
  ): Vector[(String, String)] =
    val orcid = Option.when(id.startsWith("researcher:orcid:"))(
      "ORCID" -> id.stripPrefix("researcher:orcid:")
    )
    val observed = mention.toVector.flatMap(m =>
      Vector(
        m.orcid.map("ORCID" -> _),
        m.dblpPersonKey.map("DBLP_PERSON" -> _),
        m.openAlexAuthorId.map("OPENALEX_AUTHOR" -> _)
      ).flatten
    )
    observed ++ orcid

  private def workIdentifiers(w: WorkRecord): Vector[(String, String)] =
    val native = w.source match
      case SourceType.Crossref        => Some("DOI" -> w.sourceRecordId)
      case SourceType.Arxiv           => Some("ARXIV" -> w.sourceRecordId)
      case SourceType.OpenAlex        => Some("OPENALEX_WORK" -> w.sourceRecordId)
      case SourceType.SemanticScholar => Some("S2_PAPER" -> w.sourceRecordId)
      case _                          => None
    Vector(native, w.doi.map("DOI" -> _), w.arxivId.map("ARXIV" -> _)).flatten

  private def normalizedWorkId(identifier: SourceIdentifier): Option[(String, String)] =
    val family = identifier.kind.trim.toUpperCase(java.util.Locale.ROOT)
    val normalized = family match
      case "DOI"           => ExternalIds.normalizeDoi(identifier.value).toOption
      case "ARXIV"         => ExternalIds.normalizeArxiv(identifier.value).toOption
      case "OPENALEX_WORK" => ExternalIds.normalizeOpenAlex(identifier.value, Set('W')).toOption
      case "S2_PAPER"      => ExternalIds.normalizeS2PaperId(identifier.value).toOption
      case _               => None
    normalized.map(family -> _)

  private def provisionalId(mention: AuthorMention): String =
    val external = mention.orcid.flatMap(StableIds.researcherIdFromOrcid(_).toOption)
    val anchor = mention.dblpPersonKey
      .flatMap(StableIds.Anchor.dblpPerson(_).toOption)
      .orElse(mention.openAlexAuthorId.flatMap(StableIds.Anchor.openAlexAuthor(_).toOption))
      .getOrElse(mention.mentionId)
    external.getOrElse(StableIds.scholarChainResearcherId(anchor).toOption.get)

  def unresolvedId(mentionId: String): String =
    StableIds.scholarChainResearcherId(mentionId).toOption.get

  private def anchor(id: String, mention: Option[AuthorMention]): (Int, String, String) =
    val orcid = if id.startsWith("researcher:orcid:") then Some(id)
    else mention.flatMap(_.orcid).flatMap(StableIds.researcherIdFromOrcid(_).toOption)
    orcid match
      case Some(researcher)                     => (0, researcher, researcher)
      case None if StableIds.isResearcherId(id) => (1, id, id)
      case None                                 =>
        val researcher = provisionalId(mention.get)
        val priority =
          if mention.exists(m =>
              m.dblpPersonKey.nonEmpty ||
                m.openAlexAuthorId.nonEmpty
            )
          then 2
          else 3
        (priority, id, researcher)
