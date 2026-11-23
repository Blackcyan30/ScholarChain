package scholarchain.hadoop.common

import org.apache.hadoop.conf.Configuration

/** What every task of a job needs to stamp provenance: the run, the dataset snapshot, the policy
  * version and the stage name. Travels from the driver to the tasks inside the job
  * [[Configuration]]; tasks never share mutable state.
  */
final case class RunContext(
    runId: String,
    snapshotId: String,
    policyVersion: String,
    stage: String
):
  def toConf(conf: Configuration): Unit =
    conf.set(RunContext.RunIdKey, runId)
    conf.set(RunContext.SnapshotIdKey, snapshotId)
    conf.set(RunContext.PolicyVersionKey, policyVersion)
    conf.set(RunContext.StageKey, stage)

object RunContext:
  val RunIdKey = "scholarchain.run.id"
  val SnapshotIdKey = "scholarchain.snapshot.id"
  val PolicyVersionKey = "scholarchain.policy.version"
  val StageKey = "scholarchain.stage"

  def fromConf(conf: Configuration): RunContext =
    def req(k: String): String =
      Option(conf.get(k))
        .filter(_.nonEmpty)
        .getOrElse(
          throw new IllegalStateException(s"job configuration key $k is not set")
        )
    RunContext(req(RunIdKey), req(SnapshotIdKey), req(PolicyVersionKey), req(StageKey))
