package scholarchain.spark

import org.apache.spark.HashPartitioner
import org.apache.spark.rdd.RDD
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{CoauthorEdge, Provenance}

private[spark] final case class WeightedPair(edge: CoauthorEdge, influenceWeight: BigDecimal)

private[spark] final case class CollaborationStats(
    researcherId: String,
    publicationCount: Long,
    distinctCoauthorCount: Long,
    totalCoauthorOccurrences: Long,
    averageCoauthorsPerPaper: Double,
    maximumCoauthorsOnOnePaper: Long,
    maximumTeamWorkIds: Vector[String],
    weightedDegree: Long,
    windowStartYear: Int,
    windowEndYear: Int,
    provenance: Provenance
)

private[spark] final case class TemporalGraph(
    pairs: RDD[((String, String), WeightedPair)],
    metrics: RDD[(String, CollaborationStats)]
):
  def unpersist(): Unit =
    pairs.unpersist()
    metrics.unpersist()

private[spark] object TemporalGraph extends Serializable:
  import SparkRecords.{Policy, checked, provenance}

  val InfluenceScale = 18
  private val UnitsPerPaper = BigInt(10).pow(InfluenceScale)

  /** Per-paper influence is rounded once to 18 decimal places and summed as integer units. */
  private def influenceUnits(teamSize: Int): BigInt =
    val denominator = BigInt(teamSize - 1)
    val (units, remainder) = UnitsPerPaper /% denominator
    val twice = remainder * 2
    if twice > denominator || twice == denominator && units.testBit(0) then units + 1
    else units

  private final case class Team(year: Int, authors: Vector[String])

  private final case class PairTotals(first: Int, last: Int, works: Set[String], influence: BigInt):
    def add(other: PairTotals): PairTotals =
      PairTotals(
        first.min(other.first),
        last.max(other.last),
        works ++ other.works,
        influence + other.influence
      )

  private final case class TeamTotals(
      papers: Long,
      occurrences: Long,
      maximum: Long,
      largest: Set[String]
  ):
    def add(other: TeamTotals): TeamTotals =
      val works =
        if maximum > other.maximum then largest
        else if maximum < other.maximum then other.largest
        else largest ++ other.largest
      TeamTotals(
        papers + other.papers,
        occurrences + other.occurrences,
        maximum.max(other.maximum),
        works
      )

  def compute(
      graph: CanonicalGraph,
      window: GraphWindow,
      runId: String,
      partitions: Int
  ): TemporalGraph =
    val hash = new HashPartitioner(partitions)
    val teams = graph.authorship
      .map { case ((w, researcher), _) => w -> researcher }
      .groupByKey(hash)
      .join(graph.works, hash)
      .mapValues { (authors, work) =>
        Team(work.year.get, authors.toVector.sorted)
      }

    // Cover canonical teams absent from Hadoop v3, including merged works and enhanced sources.
    // The logical key deduplicates both re-expansion and any duplicated Hadoop support.
    val expandedPairs = teams.flatMap { (work, team) =>
      team.authors.indices.iterator.flatMap { a =>
        (a + 1 until team.authors.size).iterator.map { b =>
          work -> (team.authors(a), team.authors(b))
        }
      }
    }
    val distinctPairs = expandedPairs
      .union(graph.mappedPairs)
      .map { case (w, (a, b)) => (w, a, b) -> () }
      .reduceByKey(hash, (_, _) => ())
      .keys
      .map { (w, a, b) => w -> (a, b) }
    val pairs = distinctPairs
      .join(teams, hash)
      .map { case (work, ((a, b), team)) =>
        (a, b) -> PairTotals(team.year, team.year, Set(work), influenceUnits(team.authors.size))
      }
      .reduceByKey(hash, _.add(_))
      .map { case ((a, b), totals) =>
        val works = totals.works.toVector.sorted
        val id = StableIds.coauthorEdgeId(a, b, window.startYear, window.endYear, Policy)
        val edge = checked(
          CoauthorEdge(
            id,
            a,
            b,
            works.size.toLong,
            totals.first,
            totals.last,
            works,
            window.startYear,
            window.endYear,
            provenance(runId, works*)
          )
        )
        (a, b) -> WeightedPair(edge, BigDecimal(totals.influence, InfluenceScale))
      }
      .partitionBy(hash)
      .persist(StorageLevel.MEMORY_AND_DISK)

    val teamMetrics = teams
      .flatMap { (work, team) =>
        val count = team.authors.size.toLong - 1L
        team.authors.iterator.map(_ -> TeamTotals(1L, count, count, Set(work)))
      }
      .reduceByKey(hash, _.add(_))
    val degree = pairs.values
      .flatMap { pair =>
        val e = pair.edge
        val count = (1L, e.jointPublicationCount)
        Vector(e.researcherA -> count, e.researcherB -> count)
      }
      .reduceByKey(hash, (a, b) => (a._1 + b._1, a._2 + b._2))
    val metrics = teamMetrics
      .leftOuterJoin(degree, hash)
      .map { case (id, (totals, neighbors)) =>
        val (distinct, weighted) = neighbors.getOrElse((0L, 0L))
        require(weighted == totals.occurrences, s"pair support and team counts disagree for $id")
        id -> CollaborationStats(
          id,
          totals.papers,
          distinct,
          totals.occurrences,
          totals.occurrences.toDouble / totals.papers,
          totals.maximum,
          totals.largest.toVector.sorted,
          weighted,
          window.startYear,
          window.endYear,
          provenance(runId, id)
        )
      }
      .partitionBy(hash)
      .persist(StorageLevel.MEMORY_AND_DISK)
    TemporalGraph(pairs, metrics)
