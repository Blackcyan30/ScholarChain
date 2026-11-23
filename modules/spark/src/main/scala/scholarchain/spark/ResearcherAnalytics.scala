package scholarchain.spark

import org.apache.spark.HashPartitioner
import org.apache.spark.rdd.RDD
import org.apache.spark.storage.StorageLevel

import scholarchain.core.model.{Provenance, ResearcherMetrics}

private[spark] final case class ComponentMember(
    researcherId: String,
    componentId: String,
    componentSize: Long,
    windowStartYear: Int,
    windowEndYear: Int,
    provenance: Provenance
)

private[spark] final case class ComponentSize(
    componentId: String,
    memberCount: Long,
    windowStartYear: Int,
    windowEndYear: Int,
    provenance: Provenance
)

private[spark] final case class BridgeMeasures(
    researcherId: String,
    externalCommunityCount: Long,
    crossCommunityCoauthorCount: Long,
    fractionalCrossCommunityDegree: Double,
    windowStartYear: Int,
    windowEndYear: Int,
    provenance: Provenance
)

private[spark] final case class ResearcherCore(
    researcherId: String,
    coreness: Int,
    windowStartYear: Int,
    windowEndYear: Int,
    provenance: Provenance
)

private[spark] final case class ResearcherAnalytics(
    states: RDD[(String, ResearcherAnalytics.State)],
    componentSizes: RDD[(String, ComponentSize)]
):
  def unpersist(): Unit =
    states.unpersist()
    componentSizes.unpersist()

private[spark] object ResearcherAnalytics extends Serializable:
  import SparkRecords.{checked, provenance}

  val Policy = "researcher-graph-analytics-v1"
  val BridgePolicy = "fractional-cross-community-degree-v1"

  final case class State(
      metrics: ResearcherMetrics,
      component: ComponentMember,
      bridge: BridgeMeasures,
      core: ResearcherCore,
      communitySize: Long
  )

  private final case class CrossDegree(communities: Long, neighbors: Long, units: BigInt):
    def add(other: CrossDegree): CrossDegree =
      CrossDegree(communities + other.communities, neighbors + other.neighbors, units + other.units)

  private val NoCrossDegree = CrossDegree(0L, 0L, BigInt(0))

  def compute(
      temporal: TemporalGraph,
      topology: CoauthorTopology,
      community: CommunityAnalysis,
      window: GraphWindow,
      runId: String,
      hash: HashPartitioner
  ): ResearcherAnalytics =
    val start = window.startYear
    val end = window.endYear
    val componentSizes = topology.labels.values
      .map(_ -> 1L)
      .reduceByKey(hash, _ + _)
      .map { (id, count) =>
        id -> ComponentSize(
          id,
          count,
          start,
          end,
          provenance(runId, id).copy(policyVersion = Some(CoauthorTopology.ComponentPolicy))
        )
      }
      .partitionBy(hash)
      .persist(StorageLevel.MEMORY_AND_DISK)
    val componentMembers = topology.labels.map((id, label) => label -> (id, ()))
    val components = GroupAggregates
      .attach(componentMembers, componentSizes, hash)
      .values
      .map { case ((id, _), size) =>
        id -> ComponentMember(
          id,
          size.componentId,
          size.memberCount,
          start,
          end,
          provenance(runId, id, size.componentId)
            .copy(policyVersion = Some(CoauthorTopology.ComponentPolicy))
        )
      }
    val communities = community.memberships
      .map((id, membership) => membership.communityId -> id)
      .join(community.sizes, hash)
      .values
      .map((id, size) => id -> size)
    val crossDegrees = community.crossPairs
      .flatMap { row =>
        val support = CrossDegree(0L, 1L, row.weightUnits)
        Iterator(
          (row.researcherA, row.communityB) -> support,
          (row.researcherB, row.communityA) -> support
        )
      }
      .reduceByKey(hash, _.add(_))
      .map { case ((id, _), degree) => id -> degree.copy(communities = 1L) }
      .reduceByKey(hash, _.add(_))
    val states = temporal.metrics
      .join(components, hash)
      .join(topology.cores, hash)
      .join(communities, hash)
      .leftOuterJoin(crossDegrees, hash)
      .mapValues { case ((((stats, component), peeled), group), crossDegree) =>
        val id = stats.researcherId
        val core =
          peeled.coreness.getOrElse(throw IllegalStateException(s"missing coreness for $id"))
        val cross = crossDegree.getOrElse(NoCrossDegree)
        val weight = BigDecimal(cross.units, TemporalGraph.InfluenceScale).toDouble
        require(core.toLong <= stats.distinctCoauthorCount, s"coreness exceeds degree for $id")
        require(
          cross.communities <= cross.neighbors && cross.neighbors <= stats.distinctCoauthorCount &&
            weight >= 0.0 && weight <= stats.weightedDegree.toDouble,
          s"invalid bridge measures for $id"
        )
        val metric = checked(
          ResearcherMetrics(
            id,
            stats.publicationCount,
            stats.distinctCoauthorCount,
            stats.totalCoauthorOccurrences,
            stats.averageCoauthorsPerPaper,
            stats.maximumCoauthorsOnOnePaper,
            stats.maximumTeamWorkIds,
            stats.weightedDegree.toDouble,
            component.componentId,
            component.componentSize,
            Some(group.communityId),
            Some(weight),
            Some(core),
            start,
            end,
            provenance(
              runId,
              (Vector(id, component.componentId, group.communityId) ++
                stats.maximumTeamWorkIds)*
            ).copy(policyVersion = Some(Policy))
          )
        )
        val bridge = BridgeMeasures(
          id,
          cross.communities,
          cross.neighbors,
          weight,
          start,
          end,
          provenance(runId, id, group.communityId).copy(policyVersion = Some(BridgePolicy))
        )
        val researcherCore = ResearcherCore(
          id,
          core,
          start,
          end,
          provenance(runId, id).copy(policyVersion = Some(CoauthorTopology.CorePolicy))
        )
        State(metric, component, bridge, researcherCore, group.memberCount)
      }
      .persist(StorageLevel.MEMORY_AND_DISK)
    ResearcherAnalytics(states, componentSizes)
