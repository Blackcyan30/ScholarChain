package scholarchain.spark

import java.text.Normalizer

import org.apache.spark.HashPartitioner
import org.apache.spark.rdd.RDD
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*
import scholarchain.core.wire.Wire

private[spark] final case class SemanticText(document: SemanticDocument, text: String)

private[spark] final case class InitialEvidence(
    membershipsById: RDD[(String, CommunityMembership)],
    sizes: RDD[CommunitySize],
    crossEdges: RDD[((String, String), CrossCommunityEdge)],
    paths: RDD[PathEvidence],
    pathSupport: RDD[CoauthorEdge],
    multiHopSupport: Option[RDD[(String, String)]],
    documents: RDD[SemanticText]
):
  def memberships: RDD[CommunityMembership] = membershipsById.values

  def unpersist(): Unit =
    paths.unpersist()
    documents.unpersist()

private[spark] object InitialEvidence extends Serializable:
  import SparkRecords.{checked, provenance}

  val PathPolicy = "coauthorship-path-evidence-v2"
  val DirectPathSelectionPolicy = "one-hop-strongest-influence-v1"
  val SemanticPolicy = "source-backed-semantic-text-v2"

  def compute(
      graph: CanonicalGraph,
      temporal: TemporalGraph,
      community: CommunityAnalysis,
      analytics: ResearcherAnalytics,
      selected: SelectedPaths,
      window: GraphWindow,
      runId: String,
      baseUri: String,
      hash: HashPartitioner
  ): InitialEvidence =
    val context = graph.works.sparkContext
    val directSupport = community.strongest.values
      .map(n => n.pair.edge.edgeId -> n.pair.edge)
      .reduceByKey(hash, (a, _) => a)
    val directPaths = directSupport.values.map { edge =>
      val route =
        SelectedPaths.Route(Vector(edge.researcherA, edge.researcherB), Vector(edge.edgeId))
      SelectedPaths.evidenceFor(
        route,
        SelectedPaths.edgeUri(baseUri, edge.edgeId),
        window,
        runId
      )
    }
    val (allPaths, pathSupport, multiHopSupport) =
      if selected.evidence.isEmpty then (directPaths, directSupport.values, None)
      else
        val edgeRecords = temporal.pairs.values
          .map(row => row.edge.edgeId -> row.edge)
          .partitionBy(hash)
        val directIds =
          selected.evidence.filter(_.coauthorEdgeIds.size == 1).map(_.coauthorEdgeIds.head)
        val selectedIds = context
          .parallelize(directIds, 1)
          .map(_ -> ())
        val selectedEdges = edgeRecords
          .join(selectedIds, hash)
          .mapValues(_._1)
        val support = directSupport.union(selectedEdges).reduceByKey(hash, (a, _) => a).values
        val instructions = selected.evidence.filter(_.coauthorEdgeIds.size > 1).flatMap { path =>
          val edges = path.coauthorEdgeIds
          val name = SelectedPaths.supportId(edges)
          edges.zipWithIndex.map((id, i) => id -> (name, i, edges.size))
        }
        val multi = Option.when(instructions.nonEmpty) {
          context
            .parallelize(instructions, 1)
            .join(edgeRecords, hash)
            .values
            .map { case ((name, index, size), edge) => name -> (index, size, Wire.write(edge)) }
            .groupByKey(hash)
            .mapValues { records =>
              val order = records.toVector.sortBy(_._1)
              require(
                order.indices.forall(i => order(i)._1 == i && order(i)._2 == order.size),
                "incomplete multi-hop coauthor support"
              )
              order.map(_._3).mkString("", "\n", "\n")
            }
        }
        val evidence = directPaths
          .union(context.parallelize(selected.evidence, 1))
          .map(p => p.evidenceId -> p)
          .reduceByKey(
            hash,
            (a, b) => {
              require(a == b, "conflicting paths with the same evidence ID")
              a
            }
          )
          .values
        (evidence, support, multi)
    val paths = allPaths.persist(StorageLevel.MEMORY_AND_DISK)

    val labels = GraphRecords.researcherLabels(graph, hash).mapValues(_._1)
    val researchers = analytics.states.join(labels, hash).values.map { (state, mention) =>
      val m = state.metrics
      val description =
        s"${mention.rawName} (${m.researcherId}) has ${m.publicationCount} publications, " +
          s"${m.distinctCoauthorCount} distinct coauthors and ${m.totalCoauthorOccurrences} " +
          s"coauthor occurrences. Average coauthors per publication: ${m.averageCoauthorsPerPaper}. " +
          s"Maximum coauthors on one publication: ${m.maximumCoauthorsOnOnePaper}. " +
          s"Weighted degree: ${m.totalCoauthorOccurrences}. " +
          s"Component ${m.componentId} has ${m.componentSize} researchers. " +
          s"Community ${m.communityId.get} has ${state.communitySize} researchers. " +
          s"Fractional cross-community degree: ${state.bridge.fractionalCrossCommunityDegree}. " +
          s"Directly reached external communities: ${state.bridge.externalCommunityCount}. " +
          s"Coreness: ${state.core.coreness}."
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
    val communities = community.sizes.join(labels, hash).values.map { (s, m) =>
      val description =
        s"Collaboration community represented by ${m.rawName} (${s.communityId}) " +
          s"contains ${s.memberCount} researchers under ${CommunityAnalysis.Policy}."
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
        val hops = p.coauthorEdgeIds.size
        val description =
          s"${a.rawName} (${p.researcherIds.head}) and ${b.rawName} " +
            s"(${p.researcherIds.last}) are connected by $hops " +
            s"coauthorship ${if hops == 1 then "edge" else "edges"} along " +
            s"${p.researcherIds.mkString(" to ")}."
        semantic(
          DocumentType.CollaborationPath,
          p.evidenceId,
          description,
          p.evidenceId +: p.coauthorEdgeIds,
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
    val documents = context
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
    InitialEvidence(
      community.memberships,
      community.sizes.values,
      community.crossEdges(hash, window, runId),
      paths,
      pathSupport,
      multiHopSupport,
      documents
    )

  private[spark] def semantic(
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
    val version = s"$SemanticPolicy:${window.startYear}-${window.endYear}"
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
