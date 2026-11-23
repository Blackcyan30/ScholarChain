package scholarchain.spark

import org.apache.spark.HashPartitioner
import org.apache.spark.rdd.RDD

import scholarchain.core.model.{Provenance, ResearcherMetrics}

private[spark] final case class TemporalComparison(
    researcherId: String,
    baseline: Option[ResearcherMetrics],
    comparison: Option[ResearcherMetrics],
    baselineWindowStartYear: Int,
    baselineWindowEndYear: Int,
    comparisonWindowStartYear: Int,
    comparisonWindowEndYear: Int,
    distinctCoauthorChange: Option[Long],
    averageCoauthorsChange: Option[Double],
    maximumCoauthorsChange: Option[Long],
    componentChanged: Option[Boolean],
    componentSizeChange: Option[Long],
    communityChanged: Option[Boolean],
    bridgeScoreChange: Option[Double],
    externalCommunityCountChange: Option[Long],
    provenance: Provenance
)

private[spark] object TemporalComparison extends Serializable:
  import ResearcherAnalytics.State
  import SparkRecords.provenance

  val Policy = "stable-researcher-window-comparison-v1"

  def compute(
      first: ResearcherAnalytics,
      second: ResearcherAnalytics,
      baselineWindow: GraphWindow,
      comparisonWindow: GraphWindow,
      runId: String,
      hash: HashPartitioner
  ): RDD[TemporalComparison] =
    val shared = first.states.join(second.states, hash)
    val components =
      changedMembership(shared, hash, s => (s.metrics.componentId, s.metrics.componentSize))
    val communities =
      changedMembership(shared, hash, s => (s.metrics.communityId.get, s.communitySize))
    first.states
      .fullOuterJoin(second.states, hash)
      .leftOuterJoin(components, hash)
      .leftOuterJoin(communities, hash)
      .map { case (id, (((left, right), componentChanged), communityChanged)) =>
        val pair = left.zip(right)
        require(
          componentChanged.isDefined == pair.isDefined && communityChanged.isDefined == pair.isDefined,
          s"missing shared membership comparison for $id"
        )
        val baseline = left.map(_.metrics)
        val comparison = right.map(_.metrics)
        val metrics = baseline.zip(comparison)
        TemporalComparison(
          id,
          baseline,
          comparison,
          baselineWindow.startYear,
          baselineWindow.endYear,
          comparisonWindow.startYear,
          comparisonWindow.endYear,
          metrics.map((a, b) => b.distinctCoauthorCount - a.distinctCoauthorCount),
          metrics.map((a, b) => b.averageCoauthorsPerPaper - a.averageCoauthorsPerPaper),
          metrics.map((a, b) => b.maximumCoauthorsOnOnePaper - a.maximumCoauthorsOnOnePaper),
          componentChanged,
          metrics.map((a, b) => b.componentSize - a.componentSize),
          communityChanged,
          pair.map((a, b) =>
            b.bridge.fractionalCrossCommunityDegree - a.bridge.fractionalCrossCommunityDegree
          ),
          pair.map((a, b) => b.bridge.externalCommunityCount - a.bridge.externalCommunityCount),
          provenance(
            runId,
            (Vector(id) ++ baseline.toVector.flatMap(_.provenance.sourceRecordIds) ++
              comparison.toVector.flatMap(_.provenance.sourceRecordIds))*
          ).copy(policyVersion = Some(Policy))
        )
      }

  private def changedMembership(
      rows: RDD[(String, (State, State))],
      hash: HashPartitioner,
      group: State => (String, Long)
  ): RDD[(String, Boolean)] =
    val groups = rows.map { case (id, (left, right)) =>
      val (a, leftSize) = group(left)
      val (b, rightSize) = group(right)
      (a, b) -> (id, (leftSize, rightSize))
    }
    val overlap = groups.mapValues(_ => 1L).reduceByKey(hash, _ + _)
    GroupAggregates.attach(groups, overlap, hash).values.map { case ((id, (left, right)), common) =>
      require(common <= left && common <= right, s"invalid membership overlap for $id")
      id -> (common != left || common != right)
    }
