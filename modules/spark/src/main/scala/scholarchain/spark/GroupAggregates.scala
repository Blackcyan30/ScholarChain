package scholarchain.spark

import scala.reflect.ClassTag

import org.apache.spark.HashPartitioner
import org.apache.spark.rdd.RDD

private[spark] object GroupAggregates extends Serializable:
  /** Join summaries back to members without routing every member of a large group to one task. */
  def attach[G: ClassTag, M: ClassTag, A: ClassTag](
      members: RDD[(G, (String, M))],
      summaries: RDD[(G, A)],
      hash: HashPartitioner
  ): RDD[(G, ((String, M), A))] =
    val sharded = members
      .map { case (group, member) =>
        (group, hash.getPartition(member._1)) -> member
      }
      .partitionBy(hash)
    val occupied = sharded.mapValues(_ => ()).reduceByKey(hash, (_, _) => ()).keys
    val replicated = occupied.join(summaries, hash).map { case (group, (shard, summary)) =>
      (group, shard) -> summary
    }
    sharded.join(replicated, hash).map { case ((group, _), row) => group -> row }
