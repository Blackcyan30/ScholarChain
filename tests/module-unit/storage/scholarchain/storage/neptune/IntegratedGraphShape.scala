package scholarchain.storage.neptune

import scholarchain.core.ids.{Normalization, StableIds}
import scholarchain.core.model.{
  AuthorMention,
  CoauthorEdge,
  EdgeClass,
  GraphEdge,
  GraphNode,
  NodeClass,
  Provenance,
  SourceType,
  WorkRecord
}

/** Synthetic Spark-shaped typed graph rows for the Phase 15 integrated publication scale.
  *
  * Each work has `AuthorsPerWork` authors, each a distinct researcher (no identity merge, the upper
  * bound of researchers per work), one shared venue, one AUTHORED edge per author, one PUBLISHED_IN
  * edge and one COAUTHORED_WITH edge plus CoauthorEdge support per author pair. With three authors
  * this is 7 vertices, 7 edges, 3 coauthor supports and 1 work record per work: 18 typed rows per
  * work, close to the 465 / 24 = 19.4 measured on the sealed Spark v4 sample.
  */
private[neptune] object IntegratedGraphShape:
  val AuthorsPerWork = 3
  val VerticesPerWork: Long = 1L + 2L * AuthorsPerWork
  val PairsPerWork: Long = AuthorsPerWork.toLong * (AuthorsPerWork - 1) / 2
  val EdgesPerWork: Long = AuthorsPerWork.toLong + 1L + PairsPerWork
  val TypedRowsPerWork: Long = VerticesPerWork + EdgesPerWork + PairsPerWork + 1L

  private val Policy = "temporal-coauthorship-v1"
  private val WindowStart = 1989
  private val WindowEnd = 2026

  def works(fromVertices: Long): Int = (fromVertices / VerticesPerWork + 1L).toInt

  def batch(workCount: Int, runId: String): GraphBatch =
    val nodes = Vector.newBuilder[GraphNode]
    val edges = Vector.newBuilder[GraphEdge]
    val coauthors = Vector.newBuilder[CoauthorEdge]
    val records = Vector.newBuilder[WorkRecord]
    def provenance(sources: Vector[String]) =
      Provenance(SourceType.ScholarChain, sources, None, runId, Some(Policy), None)
    def edge(
        kind: EdgeClass,
        from: String,
        to: String,
        props: Map[String, String],
        src: Vector[String]
    ) =
      val (f, t) = StableIds.canonicalEndpoints(kind, from, to)
      GraphEdge(StableIds.graphEdgeId(kind, f, t, Policy, src), f, kind, t, props, provenance(src))
    val venue = StableIds.venueIdFromDblpRecordKey("conf/scale/W0").toOption.flatten.get
    nodes += GraphNode(
      venue,
      NodeClass.Venue,
      "dblp:conf/scale",
      Map("graphRunId" -> runId),
      provenance(Vector("work:dblp:conf/scale/W0"))
    )
    (0 until workCount).foreach { i =>
      val key = s"conf/scale/W$i"
      val work = StableIds.workId(SourceType.Dblp, key).toOption.get
      val year = WindowStart + i % (WindowEnd - WindowStart + 1)
      val title = s"Bounded integrated scale work number $i on collaboration graphs."
      nodes += GraphNode(
        work,
        NodeClass.Work,
        title,
        Map("year" -> year.toString, "graphRunId" -> runId),
        provenance(Vector(work))
      )
      edges += edge(EdgeClass.PublishedIn, work, venue, Map.empty, Vector(work))
      val authors = (0 until AuthorsPerWork).map { position =>
        val mention = StableIds.mentionId(SourceType.Dblp, key, position)
        val researcher = StableIds.scholarChainResearcherId(mention).toOption.get
        val name = s"Scale Author $i-$position"
        nodes += GraphNode(
          researcher,
          NodeClass.Researcher,
          name,
          Map("identityStatus" -> "UNRESOLVED", "graphRunId" -> runId),
          provenance(Vector(mention))
        )
        nodes += GraphNode(
          mention,
          NodeClass.AuthorMention,
          name,
          Map("graphRunId" -> runId),
          provenance(Vector(mention, work))
        )
        edges += edge(
          EdgeClass.Authored,
          researcher,
          work,
          Map("mentionId" -> mention, "position" -> position.toString, "matchConfidence" -> "0.0"),
          Vector(mention, work)
        )
        AuthorMention(
          mention,
          work,
          position,
          name,
          Normalization.name(name),
          None,
          None,
          None,
          Vector.empty,
          Provenance(
            SourceType.Dblp,
            Vector(key),
            Some("snapshot:dblp:sample"),
            runId,
            Some("dblp-extract-v2"),
            None
          )
        )
      }.toVector
      for a <- authors.indices; b <- a + 1 until authors.size do
        val x = StableIds.scholarChainResearcherId(authors(a).mentionId).toOption.get
        val y = StableIds.scholarChainResearcherId(authors(b).mentionId).toOption.get
        val (first, second) = StableIds.canonicalPair(x, y)
        val support = StableIds.coauthorEdgeId(first, second, WindowStart, WindowEnd, Policy)
        coauthors += CoauthorEdge(
          support,
          first,
          second,
          1L,
          year,
          year,
          Vector(work),
          WindowStart,
          WindowEnd,
          provenance(Vector(work))
        )
        edges += edge(
          EdgeClass.CoauthoredWith,
          first,
          second,
          Map(
            "coauthorEdgeId" -> support,
            "jointPublicationCount" -> "1",
            "firstCollaborationYear" -> year.toString,
            "lastCollaborationYear" -> year.toString,
            "windowStartYear" -> WindowStart.toString,
            "windowEndYear" -> WindowEnd.toString,
            "influenceWeight" -> "0.5"
          ),
          Vector(support)
        )
      records += WorkRecord(
        work,
        SourceType.Dblp,
        key,
        title,
        Normalization.title(title),
        Some(year),
        Some(venue),
        None,
        None,
        authors,
        None,
        Provenance(
          SourceType.Dblp,
          Vector(key),
          Some("snapshot:dblp:sample"),
          runId,
          Some("dblp-extract-v2"),
          None
        )
      )
    }
    GraphBatch(nodes.result(), edges.result(), coauthors.result(), records.result())
