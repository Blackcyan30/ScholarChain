package scholarchain.spark

import java.text.Normalizer

import org.apache.spark.HashPartitioner
import org.apache.spark.rdd.RDD
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*

private[spark] final case class SemanticText(document: SemanticDocument, text: String)

private[spark] final case class InitialEvidence(
    membershipsById: RDD[(String, CommunityMembership)],
    sizes: RDD[CommunitySize],
    crossEdges: RDD[((String, String), CrossCommunityEdge)],
    paths: RDD[PathEvidence],
    pathSupport: RDD[CoauthorEdge],
    documents: RDD[SemanticText]
):
  def memberships: RDD[CommunityMembership] = membershipsById.values

  def unpersist(): Unit =
    membershipsById.unpersist()
    paths.unpersist()
    documents.unpersist()

private[spark] object InitialEvidence extends Serializable:
  import SparkRecords.{Policy, checked, provenance}

  val CommunityPolicy = "reciprocal-strongest-influence-v1"
  val PathPolicy = "one-hop-strongest-influence-v1"
  val SemanticPolicy = "source-backed-semantic-text-v1"

  private final case class Neighbor(id: String, pair: WeightedPair)

  def compute(
      graph: CanonicalGraph,
      temporal: TemporalGraph,
      window: GraphWindow,
      runId: String,
      baseUri: String,
      partitions: Int
  ): InitialEvidence =
    val hash = new HashPartitioner(partitions)
    val best = temporal.pairs.values
      .flatMap { row =>
        val e = row.edge
        Vector(
          e.researcherA -> Neighbor(e.researcherB, row),
          e.researcherB -> Neighbor(e.researcherA, row)
        )
      }
      .reduceByKey(hash, strongest)
    val reciprocal = best
      .map((owner, choice) => choice.id -> owner)
      .join(best, hash)
      .flatMap { case (neighbor, (owner, choice)) =>
        Option.when(choice.id == owner)(owner -> (if owner <= neighbor then owner else neighbor))
      }
    val membershipsById = temporal.metrics
      .leftOuterJoin(reciprocal, hash)
      .mapValues { (metrics, community) =>
        val id = metrics.researcherId
        val representative = community.getOrElse(id)
        checked(
          CommunityMembership(
            representative,
            id,
            window.startYear,
            window.endYear,
            provenance(runId, id, representative).copy(policyVersion = Some(CommunityPolicy))
          )
        )
      }
      .persist(StorageLevel.MEMORY_AND_DISK)
    val members = membershipsById.values
    val sizes = members
      .map(m => m.communityId -> 1L)
      .reduceByKey(hash, _ + _)
      .map { (id, count) =>
        checked(
          CommunitySize(
            id,
            count,
            window.startYear,
            window.endYear,
            provenance(runId, id).copy(policyVersion = Some(CommunityPolicy))
          )
        )
      }

    val crossEdges = temporal.pairs.values
      .map(row => row.edge.researcherA -> row.edge)
      .join(membershipsById, hash)
      .values
      .map { (edge, member) =>
        edge.researcherB -> (edge.edgeId, member.communityId)
      }
      .join(membershipsById, hash)
      .values
      .flatMap { case ((edgeId, a), b) =>
        Option.when(a != b.communityId)(
          StableIds.canonicalPair(a, b.communityId) -> Set(edgeId)
        )
      }
      .reduceByKey(hash, _ ++ _)
      .map { case ((a, b), ids) =>
        val support = ids.toVector.sorted
        (a, b) -> checked(
          CrossCommunityEdge(
            a,
            b,
            support,
            window.startYear,
            window.endYear,
            provenance(runId, support*).copy(policyVersion = Some(CommunityPolicy))
          )
        )
      }
    val pathSupport = best.values
      .map(n => n.pair.edge.edgeId -> n.pair.edge)
      .reduceByKey(hash, (a, _) => a)
      .values
    val paths = pathSupport
      .map { edge =>
        val researchers = Vector(edge.researcherA, edge.researcherB)
        val support = Vector(edge.edgeId)
        val uri = s"$baseUri/replay/coauthor-support/${LoadArtifacts.textFileName(edge.edgeId)}.txt"
        val p = provenance(runId, edge.edgeId).copy(policyVersion = Some(PathPolicy))
        val id = PathEvidence.stableId(
          researchers,
          support,
          uri,
          window.startYear,
          window.endYear,
          p.policyVersion,
          p.promptVersion
        )
        checked(PathEvidence(id, researchers, support, uri, window.startYear, window.endYear, p))
      }
      .persist(StorageLevel.MEMORY_AND_DISK)

    val labels = GraphRecords.researcherLabels(graph, hash).mapValues(_._1)
    val researchers = temporal.metrics.join(labels, hash).values.map { (m, mention) =>
      val description =
        s"${mention.rawName} (${m.researcherId}) has ${m.publicationCount} publications, " +
          s"${m.distinctCoauthorCount} distinct coauthors and ${m.totalCoauthorOccurrences} " +
          s"coauthor occurrences. Maximum coauthors on one publication: ${m.maximumCoauthorsOnOnePaper}."
      val pointers = Vector(m.researcherId, mention.mentionId) ++ m.maximumTeamWorkIds
      semantic(
        DocumentType.ResearcherProfile,
        m.researcherId,
        description,
        pointers,
        window,
        runId,
        baseUri
      )
    }
    val communities = sizes.map(s => s.communityId -> s).join(labels, hash).values.map { (s, m) =>
      val description =
        s"Collaboration community represented by ${m.rawName} (${s.communityId}) " +
          s"contains ${s.memberCount} researchers under $CommunityPolicy."
      semantic(
        DocumentType.CommunitySummary,
        s.communityId,
        description,
        Vector(s.communityId, m.mentionId),
        window,
        runId,
        baseUri
      )
    }
    val pathSummaries = paths
      .map(p => p.researcherIds.head -> p)
      .join(labels, hash)
      .values
      .map { (p, a) => p.researcherIds.last -> (p, a) }
      .join(labels, hash)
      .values
      .map { case ((p, a), b) =>
        val description =
          s"${a.rawName} (${p.researcherIds.head}) and ${b.rawName} " +
            s"(${p.researcherIds.last}) are connected by one coauthorship edge " +
            s"(${p.coauthorEdgeIds.head})."
        semantic(
          DocumentType.CollaborationPath,
          p.evidenceId,
          description,
          Vector(p.evidenceId, p.coauthorEdgeIds.head),
          window,
          runId,
          baseUri
        )
      }
    val topicWorks = graph.metadata
      .flatMap { (work, metadata) =>
        metadata.topicIds.map(t => (t, work) -> ())
      }
      .reduceByKey(hash, (_, _) => ())
      .keys
      .map((t, _) => t -> 1L)
      .reduceByKey(hash, _ + _)
    val topics = topicWorks.join(graph.topics, hash).values.map { (count, topic) =>
      semantic(
        DocumentType.TopicInstitutionSummary,
        topic.topicId,
        s"${topic.label} (${topic.topicId}) is assigned to $count works in the source data.",
        Vector(topic.topicId),
        window,
        runId,
        baseUri
      )
    }
    val abstracts = graph.metadata
      .flatMap { (canonical, m) =>
        m.abstractText.map(text => canonical -> (m.workId, m.provenance.runId, text))
      }
      .reduceByKey(hash, (a, b) => if Ordering[(String, String, String)].lteq(a, b) then a else b)
      .join(graph.works, hash)
      .values
      .map { case ((sourceWork, sourceRun, abstractText), work) =>
        semantic(
          DocumentType.PaperAbstract,
          work.workId,
          s"${work.title}\n$abstractText",
          Vector(work.workId, sourceWork, sourceRun),
          window,
          runId,
          baseUri
        )
      }
    val documents = graph.works.sparkContext
      .union(
        Seq(researchers, communities, pathSummaries, topics, abstracts)
      )
      .map(row => row.document.documentId -> row)
      .reduceByKey(
        hash,
        (a, b) => {
          require(a == b, "conflicting text for the same semantic document ID")
          a
        }
      )
      .values
      .persist(StorageLevel.MEMORY_AND_DISK)
    InitialEvidence(membershipsById, sizes, crossEdges, paths, pathSupport, documents)

  private def strongest(a: Neighbor, b: Neighbor): Neighbor =
    if a.pair.influenceWeight > b.pair.influenceWeight ||
      a.pair.influenceWeight == b.pair.influenceWeight && a.id <= b.id
    then a
    else b

  private def semantic(
      kind: DocumentType,
      entityId: String,
      content: String,
      sources: Vector[String],
      window: GraphWindow,
      runId: String,
      baseUri: String
  ): SemanticText =
    val text = Normalizer.normalize(
      s"Inclusive publication window ${window.startYear} to ${window.endYear}. $content",
      Normalizer.Form.NFC
    )
    val hash = IdHash.textHash(text)
    val version = s"$Policy:${window.startYear}-${window.endYear}"
    val id = SemanticDocument.stableId(entityId, version, kind, None, hash)
    val p = provenance(runId, sources*).copy(policyVersion = Some(SemanticPolicy))
    val doc = checked(
      SemanticDocument(
        id,
        kind,
        entityId,
        version,
        None,
        window.startYear,
        window.endYear,
        hash,
        s"$baseUri/texts/${LoadArtifacts.textFileName(id)}.txt",
        p.sourceRecordIds,
        p
      )
    )
    SemanticText(doc, text)
