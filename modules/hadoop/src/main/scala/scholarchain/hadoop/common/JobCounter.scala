package scholarchain.hadoop.common

import org.apache.hadoop.mapreduce.{Counters, TaskAttemptContext}

/** Counter names shared by every job (group [[JobCounter.Group]]). A job uses the subset that
  * applies to it and documents that subset in its contract. Names are the wire form seen in the job
  * history and in `_counters.json`.
  */
enum JobCounter(val label: String):
  // Spec list: input, accepted, rejected, duplicate, conflict, oversize block, oversize team,
  // emitted pair, missing key, schema failure.
  case InputRecords extends JobCounter("INPUT_RECORDS")
  case AcceptedRecords extends JobCounter("ACCEPTED_RECORDS")
  case RejectedRecords extends JobCounter("REJECTED_RECORDS")
  case DuplicateRecords extends JobCounter("DUPLICATE_RECORDS")
  case ConflictRecords extends JobCounter("CONFLICT_RECORDS")
  case OversizeBlocks extends JobCounter("OVERSIZE_BLOCKS")
  case OversizeAuthorTeams extends JobCounter("OVERSIZE_AUTHOR_TEAMS")
  case EmittedPairs extends JobCounter("EMITTED_PAIRS")
  case MissingKeyRecords extends JobCounter("MISSING_KEY_RECORDS")
  case SchemaFailureRecords extends JobCounter("SCHEMA_FAILURE_RECORDS")
  // Reject reasons that have no spec counter of their own.
  case MalformedRecords extends JobCounter("MALFORMED_RECORDS")
  case UnsupportedRecords extends JobCounter("UNSUPPORTED_RECORDS")
  case InvalidIdentifierRecords extends JobCounter("INVALID_IDENTIFIER_RECORDS")
  case MissingFieldRecords extends JobCounter("MISSING_FIELD_RECORDS")
  // A field was dropped but the record was kept; the drop is written to the reject output.
  case FieldDrops extends JobCounter("FIELD_DROPS")
  // Lines written to the named outputs of the reducer, for reconciliation against the above.
  case RejectsWritten extends JobCounter("REJECTS_WRITTEN")
  // J01 specific.
  case WorksWritten extends JobCounter("WORKS_WRITTEN")
  case MentionsWritten extends JobCounter("MENTIONS_WRITTEN")
  case DetailsWritten extends JobCounter("DETAILS_WRITTEN")
  case WorksWithoutAuthors extends JobCounter("WORKS_WITHOUT_AUTHORS")
  case RepeatedAuthors extends JobCounter("REPEATED_AUTHORS")
  case EditorsSkipped extends JobCounter("EDITORS_SKIPPED")
  // J07 and J08 specific.
  case AuthorshipWritten extends JobCounter("AUTHORSHIP_WRITTEN")
  case TeamsWritten extends JobCounter("TEAMS_WRITTEN")
  case CollapsedAuthors extends JobCounter("COLLAPSED_AUTHORS")
  case TeamsWithoutPairs extends JobCounter("TEAMS_WITHOUT_PAIRS")
  case PairsSkippedOversize extends JobCounter("PAIRS_SKIPPED_OVERSIZE")
  case OversizeTeamsWritten extends JobCounter("OVERSIZE_TEAMS_WRITTEN")

  def inc(ctx: TaskAttemptContext, n: Long = 1L): Unit =
    ctx.getCounter(JobCounter.Group, label).increment(n)

  def read(counters: Counters): Long = counters.findCounter(JobCounter.Group, label).getValue

object JobCounter:
  val Group = "ScholarChain"

  /** Per record element counters (group `ScholarChain.RecordTypes`), the evidence for which record
    * types a snapshot held and how each was handled.
    */
  val TypeGroup = "ScholarChain.RecordTypes"

  /** Team size histogram (group `ScholarChain.TeamSizes`): one counter per power-of-two bucket. */
  val TeamSizeGroup = "ScholarChain.TeamSizes"

  /** Bucket label of a team size: `le_0001`, `le_0002`, `le_0004` ... `le_1024`, then `gt_1024`. */
  def teamSizeBucket(n: Int): String =
    if n > 1024 then "gt_1024"
    else
      val cap = Iterator.iterate(1)(_ * 2).dropWhile(_ < n).next()
      f"le_$cap%04d"

  def incTeamSize(ctx: TaskAttemptContext, n: Int): Unit =
    ctx.getCounter(TeamSizeGroup, teamSizeBucket(n)).increment(1L)

  def incType(ctx: TaskAttemptContext, element: String): Unit =
    ctx.getCounter(TypeGroup, element).increment(1L)

  /** All ScholarChain counters of a finished job as label to value, sorted by label. */
  def snapshot(counters: Counters): Vector[(String, Long)] =
    val groups = Vector(Group, TypeGroup, TeamSizeGroup)
    groups
      .flatMap { g =>
        val it = counters.getGroup(g).iterator()
        val b = Vector.newBuilder[(String, Long)]
        while it.hasNext do
          val c = it.next()
          b += ((if g == Group then c.getName else s"$g.${c.getName}", c.getValue))
        b.result()
      }
      .sortBy(_._1)
