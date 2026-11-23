package scholarchain.spark

import org.apache.spark.HashPartitioner
import org.apache.spark.rdd.RDD

import scholarchain.core.ids.IdHash
import scholarchain.core.model.{PathEvidence, Provenance}

private[spark] final case class PathQuery(
    researcherA: String,
    researcherB: String,
    status: String,
    hopCount: Option[Int],
    evidenceId: Option[String],
    windowStartYear: Int,
    windowEndYear: Int,
    provenance: Provenance
)

private[spark] final case class SelectedPaths(
    queries: Vector[PathQuery],
    evidence: Vector[PathEvidence]
)

private[spark] object SelectedPaths extends Serializable:
  import SparkRecords.{checked, provenance}

  val Policy = "selected-unweighted-bfs-v1"

  final case class Route(researchers: Vector[String], edges: Vector[String])

  def compute(
      topology: CoauthorTopology,
      requests: Vector[(String, String)],
      maxHops: Int,
      maxVisited: Long,
      window: GraphWindow,
      runId: String,
      baseUri: String,
      hash: HashPartitioner
  ): SelectedPaths =
    val answers = requests.map { (a, b) =>
      def label(id: String): String = topology.labels
        .lookup(id)
        .headOption
        .getOrElse(
          throw IllegalArgumentException(s"path endpoint is absent from selected window: $id")
        )
      val route = Option.when(label(a) == label(b))(
        shortest(topology.links, a, b, maxHops, maxVisited, hash)
      )
      val evidence = route.map(toEvidence(_, window, runId, baseUri))
      val query = PathQuery(
        a,
        b,
        if evidence.isDefined then "FOUND" else "DISCONNECTED",
        route.map(_.edges.size),
        evidence.map(_.evidenceId),
        window.startYear,
        window.endYear,
        provenance(runId, (Vector(a, b) ++ evidence.toVector.map(_.evidenceId))*)
          .copy(policyVersion = Some(Policy))
      )
      query -> evidence
    }
    SelectedPaths(
      answers.map(_._1),
      answers.flatMap(_._2)
    )

  private def shortest(
      links: RDD[(String, CoauthorLink)],
      from: String,
      to: String,
      maxHops: Int,
      maxVisited: Long,
      hash: HashPartitioner
  ): Route =
    var frontier = links.sparkContext
      .parallelize(Seq(from -> Route(Vector(from), Vector.empty)), 1)
      .partitionBy(hash)
    var visited = frontier.mapValues(_ => ())
    var seen = 1L
    var depth = 0
    var route = Option.empty[Route]
    try
      while route.isEmpty && depth < maxHops do
        val previousFrontier = frontier
        frontier = previousFrontier
          .join(links, hash)
          .values
          .map { (prefix, edge) =>
            edge.neighbor -> Route(prefix.researchers :+ edge.neighbor, prefix.edges :+ edge.edgeId)
          }
          .reduceByKey(hash, earlier)
          .subtractByKey(visited, hash)
        frontier.localCheckpoint()
        val added = try frontier.count()
        finally previousFrontier.unpersist()
        require(added > 0L, s"component disagrees with path reachability from $from to $to")
        require(
          added <= maxVisited - seen,
          s"path visited limit $maxVisited exceeded from $from to $to"
        )
        seen += added
        depth += 1
        route = frontier.lookup(to).headOption
        if route.isEmpty && depth < maxHops then
          val previousVisited = visited
          visited = previousVisited.union(frontier.mapValues(_ => ()))
          visited.localCheckpoint()
          try require(visited.count() == seen, "path search visited count disagrees with frontier")
          finally previousVisited.unpersist()
      route.getOrElse(
        throw IllegalArgumentException(s"path hop limit $maxHops exceeded from $from to $to")
      )
    finally
      frontier.unpersist()
      visited.unpersist()

  private def earlier(a: Route, b: Route): Route =
    a.researchers.iterator
      .zip(b.researchers.iterator)
      .find((left, right) => left != right)
      .fold(a)((left, right) => if left < right then a else b)

  def edgeUri(baseUri: String, edgeId: String): String =
    s"$baseUri/replay/coauthor-support/${LoadArtifacts.textFileName(edgeId)}.txt"

  def supportId(edges: Vector[String]): String =
    "path:" + IdHash.digest("scholarchain/selected-path-support/v1", edges)

  private def toEvidence(
      route: Route,
      window: GraphWindow,
      runId: String,
      baseUri: String
  ): PathEvidence =
    val uri =
      if route.edges.size == 1 then edgeUri(baseUri, route.edges.head)
      else
        val name = LoadArtifacts.textFileName(supportId(route.edges))
        s"$baseUri/replay/path-support/$name.txt"
    evidenceFor(route, uri, window, runId)

  def evidenceFor(
      route: Route,
      uri: String,
      window: GraphWindow,
      runId: String
  ): PathEvidence =
    val p = provenance(runId, route.edges*).copy(policyVersion = Some(InitialEvidence.PathPolicy))
    val id = PathEvidence.stableId(
      route.researchers,
      route.edges,
      uri,
      window.startYear,
      window.endYear,
      p.policyVersion,
      p.promptVersion
    )
    checked(
      PathEvidence(id, route.researchers, route.edges, uri, window.startYear, window.endYear, p)
    )
