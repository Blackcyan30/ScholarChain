package scholarchain.hadoop.common

import org.apache.hadoop.io.Text
import org.apache.hadoop.mapreduce.Partitioner
import scala.util.hashing.MurmurHash3

/** The explicit partition strategy of the byte-keyed jobs: MurmurHash3 over the key's UTF-8 bytes
  * modulo the reducer count. `String.hashCode` and `Text.hashCode` are not used so the mapping is a
  * documented, JVM-independent function of the key alone; equal keys always meet in one reducer,
  * and the output does not depend on split layout.
  */
final class HashKeyPartitioner[V] extends Partitioner[Text, V]:
  override def getPartition(key: Text, value: V, numPartitions: Int): Int =
    HashKeyPartitioner.partitionOf(key.copyBytes(), numPartitions)

object HashKeyPartitioner:
  def partitionOf(keyBytes: Array[Byte], numPartitions: Int): Int =
    require(numPartitions >= 1, "numPartitions must be >= 1")
    (MurmurHash3.bytesHash(keyBytes) & Int.MaxValue) % numPartitions
