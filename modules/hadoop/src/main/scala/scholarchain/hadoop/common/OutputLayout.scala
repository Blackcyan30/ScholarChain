package scholarchain.hadoop.common

import org.apache.hadoop.fs.Path
import scholarchain.core.ids.StableIds

/** Output path layout shared by every job:
  * `<base>/snapshot=<dataset>.<label>/run_id=<32 hex>/<job>/`.
  *
  * The `:` of the core IDs is not legal in a Hadoop path, so the snapshot ID
  * `snapshot:dblp:2026-11-01` becomes `snapshot=dblp.2026-11-01` (a dataset ID never holds a `.`,
  * so the first `.` splits it) and the run ID `run:<hex>` becomes `run_id=<hex>`. The job name is
  * the last segment; named outputs sit one level below it.
  */
final case class OutputLayout(base: Path, snapshotId: String, runId: String):
  require(StableIds.isSnapshotId(snapshotId), s"not a snapshot ID: $snapshotId")
  require(StableIds.isRunId(runId), s"not a run ID: $runId")

  def snapshotSegment: String =
    "snapshot=" + snapshotId.stripPrefix("snapshot:").replaceFirst(":", ".")
  def runSegment: String = "run_id=" + runId.stripPrefix("run:")
  def runDir: Path = new Path(new Path(base, snapshotSegment), runSegment)
  def jobDir(job: String): Path = new Path(runDir, job)
