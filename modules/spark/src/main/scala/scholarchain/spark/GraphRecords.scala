package scholarchain.spark

import org.apache.spark.HashPartitioner
import org.apache.spark.rdd.RDD
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*

private[spark] final case class GraphRecords(
    nodes: RDD[(String, GraphNode)],
    edges: RDD[(String, GraphEdge)]
):
  def unpersist(): Unit =
    nodes.unpersist()
    edges.unpersist()

private[spark] object GraphRecords extends Serializable:
  import SparkRecords.{Policy, checked, provenance}

  val GraphRunIdProperty = "graphRunId"

  def researcherLabels(
      graph: CanonicalGraph,
      hash: HashPartitioner
  ): RDD[(String, (AuthorMention, Boolean))] =
    graph.mentions
      .map(r => r.researcherId -> (r.mention, r.evidence.nonEmpty))
      .reduceByKey(
        hash,
        (a, b) => {
          val label = if a._1.mentionId <= b._1.mentionId then a._1 else b._1
          (label, a._2 || b._2)
        }
      )

  def compute(
      graph: CanonicalGraph,
      temporal: TemporalGraph,
      runId: String,
      partitions: Int
  ): GraphRecords =
    val hash = new HashPartitioner(partitions)
    val researcherNodes = researcherLabels(graph, hash)
      .leftOuterJoin(graph.researcherSources, hash)
      .map { case (id, ((mention, resolved), sources)) =>
        GraphNode(
          id,
          NodeClass.Researcher,
          mention.rawName,
          Map("identityStatus" -> (if resolved then "ACCEPTED" else "UNRESOLVED")),
          provenance(runId, (sources.getOrElse(Set.empty[String]) + mention.mentionId).toVector*)
        )
      }
    val workNodes = graph.works.join(graph.workSources, hash).values.map { (w, sources) =>
      GraphNode(
        w.workId,
        NodeClass.Work,
        w.title,
        w.year.map(y => "year" -> y.toString).toMap,
        provenance(runId, sources.toVector*)
      )
    }
    val mentions = graph.mentions.map { row =>
      val m = row.mention
      GraphNode(
        m.mentionId,
        NodeClass.AuthorMention,
        m.rawName,
        Map.empty,
        provenance(runId, m.mentionId, m.workId)
      )
    }
    val topics = graph.topics.values.map(t =>
      GraphNode(t.topicId, NodeClass.Topic, t.label, Map.empty, t.provenance)
    )
    val institutions = graph.institutions.values.map(i =>
      GraphNode(i.institutionId, NodeClass.Institution, i.name, Map.empty, i.provenance)
    )
    val venues = graph.works.values
      .flatMap(w => w.venueId.map(_ -> w.workId))
      .reduceByKey(hash, (a, b) => if a <= b then a else b)
      .map { (id, work) =>
        GraphNode(id, NodeClass.Venue, id.stripPrefix("venue:"), Map.empty, provenance(runId, work))
      }
    val context = graph.works.sparkContext
    val nodes = context
      .union(Seq(researcherNodes, workNodes, mentions, topics, institutions, venues))
      .map { node =>
        val exported = node.copy(properties = node.properties.updated(GraphRunIdProperty, runId))
        exported.nodeId -> checked(exported)
      }
      .partitionBy(hash)
      .persist(StorageLevel.MEMORY_AND_DISK)

    val authors = graph.authorship.values.map { a =>
      edge(
        a.researcherId,
        EdgeClass.Authored,
        a.workId,
        Map(
          "mentionId" -> a.mentionId,
          "position" -> a.position.toString,
          "matchConfidence" -> a.matchConfidence.toString
        ),
        a.provenance
      )
    }
    val resolutions = graph.mentions.flatMap { row =>
      row.evidence.map(evidence =>
        edge(
          row.mention.mentionId,
          EdgeClass.ResolvesTo,
          row.researcherId,
          Map.empty,
          provenance(
            runId,
            (Vector(row.mention.mentionId, row.researcherId) ++ evidence.sourceRuns)*
          )
        )
      )
    }
    val collaborators = temporal.pairs.values.map { row =>
      val e = row.edge
      edge(
        e.researcherA,
        EdgeClass.CoauthoredWith,
        e.researcherB,
        Map(
          "coauthorEdgeId" -> e.edgeId,
          "jointPublicationCount" -> e.jointPublicationCount.toString,
          "firstCollaborationYear" -> e.firstCollaborationYear.toString,
          "lastCollaborationYear" -> e.lastCollaborationYear.toString,
          "windowStartYear" -> e.windowStartYear.toString,
          "windowEndYear" -> e.windowEndYear.toString,
          "influenceWeight" -> row.influenceWeight.bigDecimal.toPlainString
        ),
        provenance(runId, e.edgeId)
      )
    }
    val published = graph.works.values.flatMap(w =>
      w.venueId.map(v =>
        edge(w.workId, EdgeClass.PublishedIn, v, Map.empty, provenance(runId, w.workId))
      )
    )
    val affiliations = graph.mentions.flatMap { r =>
      r.mention.institutionIds.distinct.map(i =>
        edge(
          r.mention.mentionId,
          EdgeClass.AffiliatedWith,
          i,
          Map.empty,
          provenance(runId, r.mention.mentionId, i)
        )
      )
    }
    val topical = graph.metadata
      .flatMap { (work, meta) =>
        meta.topicIds.map(topic => (work, topic) -> meta.workId)
      }
      .reduceByKey(hash, (a, b) => if a <= b then a else b)
      .map { case ((work, topic), evidence) =>
        edge(work, EdgeClass.HasTopic, topic, Map.empty, provenance(runId, evidence, topic))
      }
    val edges = context
      .union(Seq(authors, resolutions, collaborators, published, affiliations, topical))
      .map(row => row.edgeId -> row)
      .partitionBy(hash)
      .persist(StorageLevel.MEMORY_AND_DISK)
    val missing = edges.values
      .flatMap(e => Vector(e.fromId -> (), e.toId -> ()))
      .subtractByKey(nodes, hash)
      .count()
    require(missing == 0L, s"$missing graph edge endpoints are missing")
    GraphRecords(nodes, edges)

  private def edge(
      from: String,
      kind: EdgeClass,
      to: String,
      properties: Map[String, String],
      p: Provenance
  ): GraphEdge =
    val id = StableIds.graphEdgeId(kind, from, to, Policy, p.sourceRecordIds)
    checked(GraphEdge(id, from, kind, to, properties, p))
