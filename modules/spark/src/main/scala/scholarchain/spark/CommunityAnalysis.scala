package scholarchain.spark

import org.apache.spark.HashPartitioner
import org.apache.spark.rdd.RDD
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*

private[spark] final case class CommunityAnalysis(
    strongest: RDD[(String, CommunityAnalysis.Neighbor)],
    memberships: RDD[(String, CommunityMembership)],
    sizes: RDD[(String, CommunitySize)],
    crossPairs: RDD[CommunityAnalysis.CrossPair]
):
  import CommunityAnalysis.Policy
  import SparkRecords.{checked, provenance}

  def crossEdges(
      hash: HashPartitioner,
      window: GraphWindow,
      runId: String
  ): RDD[((String, String), CrossCommunityEdge)] =
    crossPairs
      .map(row => StableIds.canonicalPair(row.communityA, row.communityB) -> Set(row.edgeId))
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
            provenance(runId, support*).copy(policyVersion = Some(Policy))
          )
        )
      }

  def unpersist(): Unit =
    strongest.unpersist()
    memberships.unpersist()
    sizes.unpersist()
    crossPairs.unpersist()

private[spark] object CommunityAnalysis extends Serializable:
  import SparkRecords.{checked, provenance}

  val Policy = "reciprocal-strongest-influence-v1"

  final case class Neighbor(id: String, pair: WeightedPair)
  final case class CrossPair(
      researcherA: String,
      researcherB: String,
      communityA: String,
      communityB: String,
      edgeId: String,
      weightUnits: BigInt
  )

  def compute(
      temporal: TemporalGraph,
      window: GraphWindow,
      runId: String,
      hash: HashPartitioner
  ): CommunityAnalysis =
    val best = temporal.pairs.values
      .flatMap { row =>
        val e = row.edge
        Iterator(
          e.researcherA -> Neighbor(e.researcherB, row),
          e.researcherB -> Neighbor(e.researcherA, row)
        )
      }
      .reduceByKey(hash, strongest)
      .persist(StorageLevel.MEMORY_AND_DISK)
    val reciprocal = best
      .map((owner, choice) => choice.id -> owner)
      .join(best, hash)
      .flatMap { case (neighbor, (owner, choice)) =>
        Option.when(choice.id == owner)(owner -> (if owner <= neighbor then owner else neighbor))
      }
    val memberships = temporal.metrics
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
            provenance(runId, id, representative).copy(policyVersion = Some(Policy))
          )
        )
      }
      .persist(StorageLevel.MEMORY_AND_DISK)
    val sizes = memberships.values
      .map(m => m.communityId -> 1L)
      .reduceByKey(hash, _ + _)
      .map { (id, count) =>
        require(count == 1L || count == 2L, "reciprocal community must have one or two members")
        id -> checked(
          CommunitySize(
            id,
            count,
            window.startYear,
            window.endYear,
            provenance(runId, id).copy(policyVersion = Some(Policy))
          )
        )
      }
      .partitionBy(hash)
      .persist(StorageLevel.MEMORY_AND_DISK)
    val crossPairs = temporal.pairs.values
      .map(row => row.edge.researcherA -> row)
      .join(memberships, hash)
      .values
      .map { (row, member) =>
        row.edge.researcherB -> (row, member.communityId)
      }
      .join(memberships, hash)
      .values
      .flatMap { case ((row, a), b) =>
        val edge = row.edge
        Option.when(a != b.communityId)(
          CrossPair(
            edge.researcherA,
            edge.researcherB,
            a,
            b.communityId,
            edge.edgeId,
            BigInt(row.influenceWeight.bigDecimal.unscaledValue())
          )
        )
      }
      .persist(StorageLevel.MEMORY_AND_DISK)
    CommunityAnalysis(best, memberships, sizes, crossPairs)

  private def strongest(a: Neighbor, b: Neighbor): Neighbor =
    if a.pair.influenceWeight > b.pair.influenceWeight ||
      a.pair.influenceWeight == b.pair.influenceWeight && a.id <= b.id
    then a
    else b
