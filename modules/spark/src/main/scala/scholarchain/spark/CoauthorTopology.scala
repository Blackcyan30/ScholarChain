package scholarchain.spark

import org.apache.spark.HashPartitioner
import org.apache.spark.rdd.RDD
import org.apache.spark.storage.StorageLevel

private[spark] final case class CoauthorLink(neighbor: String, edgeId: String)

private[spark] final case class CoauthorTopology(
    links: RDD[(String, CoauthorLink)],
    labels: RDD[(String, String)],
    cores: RDD[(String, CoauthorTopology.CoreState)],
    componentRounds: Int,
    coreRounds: Int
):
  def unpersist(): Unit =
    links.unpersist()
    labels.unpersist()
    cores.unpersist()

private[spark] object CoauthorTopology extends Serializable:
  val ComponentPolicy = "minimum-researcher-label-v1"
  val CorePolicy = "minimum-degree-parallel-peeling-v1"

  final case class CoreState(degree: Long, coreness: Option[Int])

  def compute(
      temporal: TemporalGraph,
      hash: HashPartitioner,
      componentMaxRounds: Int,
      coreMaxRounds: Int
  ): CoauthorTopology =
    val links = temporal.pairs.values
      .flatMap { row =>
        val e = row.edge
        Iterator(
          e.researcherA -> CoauthorLink(e.researcherB, e.edgeId),
          e.researcherB -> CoauthorLink(e.researcherA, e.edgeId)
        )
      }
      .partitionBy(hash)
      .persist(StorageLevel.MEMORY_AND_DISK)
    try
      val initial = temporal.metrics.map { (id, _) => id -> id }.partitionBy(hash)
      val (labels, componentRounds) = components(initial, links, hash, componentMaxRounds)
      try
        val degrees = temporal.metrics.mapValues(m =>
          CoreState(Math.toIntExact(m.distinctCoauthorCount).toLong, None)
        )
        val (cores, coreRounds) = kcore(degrees, links, hash, coreMaxRounds)
        CoauthorTopology(links, labels, cores, componentRounds, coreRounds)
      catch
        case error: Throwable =>
          labels.unpersist()
          throw error
    catch
      case error: Throwable =>
        links.unpersist()
        throw error

  private def components(
      initial: RDD[(String, String)],
      links: RDD[(String, CoauthorLink)],
      hash: HashPartitioner,
      maxRounds: Int
  ): (RDD[(String, String)], Int) =
    var labels = initial.persist(StorageLevel.MEMORY_AND_DISK)
    var rounds = 0
    var changed = true
    try
      while changed && rounds < maxRounds do
        val previous = labels
        val messages = links
          .join(previous, hash)
          .map { case (_, (link, label)) => link.neighbor -> label }
          .reduceByKey(hash, minimum)
        labels = previous
          .leftOuterJoin(messages, hash)
          .mapValues((own, received) => received.fold(own)(minimum(own, _)))
        labels.localCheckpoint()
        try changed = previous.join(labels, hash).values.filter((a, b) => a != b).count() > 0L
        finally previous.unpersist()
        rounds += 1
      require(!changed, s"connected components did not converge within $maxRounds rounds")
      labels -> rounds
    catch
      case error: Throwable =>
        labels.unpersist()
        throw error

  private def kcore(
      initial: RDD[(String, CoreState)],
      links: RDD[(String, CoauthorLink)],
      hash: HashPartitioner,
      maxRounds: Int
  ): (RDD[(String, CoreState)], Int) =
    def minActive(state: RDD[(String, CoreState)]): Long =
      state.values.filter(_.coreness.isEmpty).map(_.degree).fold(Long.MaxValue)(_.min(_))

    var state = initial.persist(StorageLevel.MEMORY_AND_DISK)
    var rounds = 0
    var level = 0L
    try
      var minimumDegree = minActive(state)
      while minimumDegree != Long.MaxValue && rounds < maxRounds do
        level = level.max(minimumDegree)
        val threshold = level
        val previous = state
        val decrements = previous
          .filter { case (_, vertex) => vertex.coreness.isEmpty && vertex.degree <= threshold }
          .join(links, hash)
          .values
          .map { case (_, link) => link.neighbor -> 1L }
          .reduceByKey(hash, _ + _)
        state = previous.leftOuterJoin(decrements, hash).mapValues { (vertex, removedNeighbors) =>
          if vertex.coreness.nonEmpty then vertex
          else if vertex.degree <= threshold then CoreState(0L, Some(threshold.toInt))
          else
            val remaining = vertex.degree - removedNeighbors.getOrElse(0L)
            require(remaining >= 0L, "k-core degree became negative")
            CoreState(remaining, None)
        }
        state.localCheckpoint()
        try minimumDegree = minActive(state)
        finally previous.unpersist()
        rounds += 1
      require(minimumDegree == Long.MaxValue, s"k-core did not converge within $maxRounds rounds")
      state -> rounds
    catch
      case error: Throwable =>
        state.unpersist()
        throw error

  private def minimum(left: String, right: String): String =
    if left <= right then left else right
