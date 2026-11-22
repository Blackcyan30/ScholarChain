package scholarchain.hadoop.common

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{Provenance, RejectReason, RejectRecord, SourceType}

/** Builds the versioned reject records of one job. Every rejected or malformed input goes through
  * here into the job's reject output (never only a log), with a stable reject ID.
  *
  * @param source
  *   dataset the rejected record came from
  */
final class RejectFactory(run: RunContext, source: SourceType):

  /** @param inputLocation
    *   split-independent location, for example `dblp.xml@123456` (file name and byte offset)
    * @param nativeKey
    *   the record's own key when it is known; provenance falls back to the input location
    */
  def reject(
      reason: RejectReason,
      detail: String,
      inputLocation: String,
      nativeKey: Option[String],
      raw: Option[String]
  ): RejectRecord =
    RejectRecord(
      rejectId = StableIds.rejectId(run.stage, source, inputLocation, reason, run.runId),
      stage = run.stage,
      inputLocation = inputLocation,
      reason = reason,
      detail = if detail.isBlank then reason.wire else detail,
      rawExcerpt = raw.map(RejectFactory.excerpt),
      provenance = Provenance(
        sourceType = source,
        sourceRecordIds = Vector(nativeKey.getOrElse(inputLocation)),
        snapshotId = Some(run.snapshotId),
        runId = run.runId,
        policyVersion = Some(run.policyVersion),
        promptVersion = None
      )
    )

object RejectFactory:
  val MaxExcerpt = 1000

  /** At most 1000 UTF-16 units, never cutting a surrogate pair. */
  def excerpt(s: String): String =
    if s.length <= MaxExcerpt then s
    else
      val cut =
        if Character.isHighSurrogate(s.charAt(MaxExcerpt - 1)) then MaxExcerpt - 1 else MaxExcerpt
      s.substring(0, cut)
