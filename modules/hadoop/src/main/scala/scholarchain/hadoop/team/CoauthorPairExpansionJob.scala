package scholarchain.hadoop.team

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.{Job, Mapper}
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, FileSplit, TextInputFormat}
import org.apache.hadoop.mapreduce.lib.output.{
  FileOutputFormat,
  LazyOutputFormat,
  MultipleOutputs,
  TextOutputFormat
}
import scholarchain.core.ids.StableIds
import scholarchain.core.model.{
  CoauthorPairCandidateV3,
  Provenance,
  PublicationTeam,
  RejectReason,
  RunManifest,
  SourceType
}
import scholarchain.core.wire.{Wire, WireError}
import scholarchain.hadoop.common.*

/** J08 CoauthorPairExpansionJob: J07 `teams/` to unordered coauthor pair candidates. A map-only
  * job: a team expands to n * (n - 1) / 2 pairs inside one map call, streamed, so no reducer group
  * and no memory grows with a team. The contract is `modules/hadoop/JOBS.md`.
  */
object CoauthorPairExpansionJob:
  private def validMembership(team: PublicationTeam): Boolean =
    val prefix = "work:dblp:"
    team.workId.startsWith(prefix) && team.provenance.sourceType == SourceType.Dblp &&
    team.provenance.sourceRecordIds == Vector(team.workId) &&
    team.mentionIds.zip(team.positions).forall { (id, position) =>
      id == StableIds.mentionId(SourceType.Dblp, team.workId.stripPrefix(prefix), position)
    }

  val JobName = "J08-coauthor-pair-expansion"
  val PolicyVersion = "coauthor-pair-expansion-v3"
  val PairOutput = "pairs"

  /** Named output (Hadoop forbids `-` in the name); its files sit under `oversize-teams/`. */
  val OversizeOutput = "oversize"
  val OversizeDir = "oversize-teams"
  val RejectOutput = "rejects"

  /** Oversize threshold key: teams above this size are additionally reported. */
  val MaxTeamSizeKey = "scholarchain.pairs.max.team.size"
  val DefaultMaxTeamSize = 500

  final case class Spec(
      input: Path,
      outputBase: Path,
      datasetId: String,
      snapshotLabel: String,
      codeVersion: String,
      configVersion: Int,
      configDigest: String,
      inputRunIds: Vector[String] = Vector.empty,
      attempt: Int = 1,
      maxTeamSize: Int = DefaultMaxTeamSize
  ):
    def snapshotId: String =
      StableIds
        .snapshotId(datasetId, snapshotLabel)
        .fold(e => throw new IllegalArgumentException(e.message), identity)
    def parameters: Map[String, String] =
      Map("maxTeamSize" -> maxTeamSize.toString, "policyVersion" -> PolicyVersion)
    def runId: String =
      StableIds.runId(
        JobName,
        codeVersion,
        configVersion,
        configDigest,
        attempt,
        Seq(snapshotId),
        inputRunIds,
        parameters
      )

  final case class Result(
      runId: String,
      jobDir: Path,
      skipped: Boolean,
      counters: Vector[(String, Long)]
  )

  def run(spec: Spec, baseConf: Configuration = new Configuration()): Result =
    require(spec.maxTeamSize >= 2, "maxTeamSize must be >= 2")
    val runId = spec.runId
    val jobDir = OutputLayout(spec.outputBase, spec.snapshotId, runId).jobDir(JobName)
    val fs = jobDir.getFileSystem(baseConf)
    if !JobSupport.prepareOutput(fs, jobDir, baseConf) then
      Result(runId, jobDir, true, Vector.empty)
    else
      val conf = new Configuration(baseConf)
      JobSupport.configureCompression(conf)
      RunContext(runId, spec.snapshotId, PolicyVersion, JobName).toConf(conf)
      conf.setInt(MaxTeamSizeKey, spec.maxTeamSize)
      val job = Job.getInstance(conf, s"$JobName $runId")
      job.setJarByClass(classOf[PairMapper])
      job.setInputFormatClass(classOf[TextInputFormat])
      FileInputFormat.setInputPaths(job, spec.input)
      job.setMapperClass(classOf[PairMapper])
      job.setNumReduceTasks(0)
      job.setOutputKeyClass(classOf[NullWritable])
      job.setOutputValueClass(classOf[Text])
      LazyOutputFormat.setOutputFormatClass(job, classOf[TextOutputFormat[NullWritable, Text]])
      Seq(PairOutput, OversizeOutput, RejectOutput).foreach { n =>
        MultipleOutputs.addNamedOutput(
          job,
          n,
          classOf[TextOutputFormat[NullWritable, Text]],
          classOf[NullWritable],
          classOf[Text]
        )
      }
      FileOutputFormat.setOutputPath(job, jobDir)
      if !job.waitForCompletion(false) then
        throw new IllegalStateException(s"$JobName failed for run $runId; see the job log")
      val counters = job.getCounters
      JobSupport.reconcile(counters)
      JobSupport.writeCounters(fs, jobDir, counters)
      JobSupport.writeManifest(
        fs,
        jobDir,
        RunManifest(
          runId,
          JobName,
          spec.codeVersion,
          spec.configVersion,
          spec.configDigest,
          spec.attempt,
          Vector(spec.snapshotId),
          spec.inputRunIds,
          spec.parameters
        )
      )
      Result(runId, jobDir, false, JobCounter.snapshot(counters))

  /** `--input --output-base --snapshot-label --code-version --config-version --config-digest`
    * required; `--dataset-id --attempt --max-team-size --input-run-id` optional.
    */
  def main(args: Array[String]): Unit =
    val kv = JobArgs.parse(args)
    def req(k: String) = kv.getOrElse(k, throw new IllegalArgumentException(s"missing --$k"))
    val spec = Spec(
      input = new Path(req("input")),
      outputBase = new Path(req("output-base")),
      datasetId = kv.getOrElse("dataset-id", "dblp"),
      snapshotLabel = req("snapshot-label"),
      codeVersion = req("code-version"),
      configVersion = req("config-version").toInt,
      configDigest = req("config-digest"),
      inputRunIds = kv.get("input-run-id").fold(Vector.empty[String])(_.split(',').toVector),
      attempt = kv.get("attempt").fold(1)(_.toInt),
      maxTeamSize = kv.get("max-team-size").fold(DefaultMaxTeamSize)(_.toInt)
    )
    val r = run(spec)
    println(
      s"$JobName run ${r.runId} ${if r.skipped then "already complete" else "done"}: ${r.jobDir}"
    )
    r.counters.foreach((k, v) => println(s"  $k=$v"))

  /** Pure expansion: pairs i < j in team order; endpoints in the core canonical order, with each
    * mention ID and position following its researcher (never the author order). Provenance holds
    * the work ID as source record.
    */
  def expand(team: PublicationTeam, run: RunContext): Iterator[CoauthorPairCandidateV3] =
    val prov = Provenance(
      sourceType = SourceType.Dblp,
      sourceRecordIds = Vector(team.workId),
      snapshotId = Some(run.snapshotId),
      runId = run.runId,
      policyVersion = Some(run.policyVersion),
      promptVersion = None
    )
    val n = team.teamSize
    for
      i <- Iterator.range(0, n)
      j <- Iterator.range(i + 1, n)
    yield
      val (a, b) = StableIds.canonicalPair(team.researcherIds(i), team.researcherIds(j))
      val (x, y) = if a == team.researcherIds(i) then (i, j) else (j, i)
      CoauthorPairCandidateV3(
        researcherA = a,
        researcherB = b,
        workId = team.workId,
        year = team.year,
        mentionIdA = team.mentionIds(x),
        positionA = team.positions(x),
        mentionIdB = team.mentionIds(y),
        positionB = team.positions(y),
        teamSize = team.teamSize,
        provenance = prov
      )

  /** Input: (offset, one PublicationTeam JSON line). Output (named outputs, gzip text): `pairs/`
    * CoauthorPairCandidate v3; `oversize-teams/` the PublicationTeam above the threshold;
    * `rejects/` RejectRecord. Counters: INPUT_RECORDS, ACCEPTED_RECORDS, REJECTED_RECORDS,
    * MALFORMED_RECORDS, SCHEMA_FAILURE_RECORDS, OVERSIZE_AUTHOR_TEAMS, OVERSIZE_TEAMS_WRITTEN,
    * EMITTED_PAIRS, TEAMS_WITHOUT_PAIRS, REJECTS_WRITTEN and the team size histogram.
    */
  final class PairMapper extends Mapper[LongWritable, Text, NullWritable, Text]:
    private type Ctx = Mapper[LongWritable, Text, NullWritable, Text]#Context
    private var mos: MultipleOutputs[NullWritable, Text] = null
    private var run: RunContext = null
    private var rejects: RejectFactory = null
    private var maxTeam = DefaultMaxTeamSize
    private var fileName = ""
    private val line = new Text

    override def setup(ctx: Ctx): Unit =
      val conf = ctx.getConfiguration
      run = RunContext.fromConf(conf)
      maxTeam = conf.getInt(MaxTeamSizeKey, DefaultMaxTeamSize)
      mos = new MultipleOutputs[NullWritable, Text](ctx)
      rejects = new RejectFactory(run, SourceType.Dblp)
      fileName = ctx.getInputSplit match
        case s: FileSplit => s.getPath.getName
        case _            => "input"

    override def cleanup(ctx: Ctx): Unit = mos.close()

    private def write(name: String, json: String): Unit =
      line.set(json)
      val dir = if name == OversizeOutput then OversizeDir else name
      mos.write(name, NullWritable.get(), line, s"$dir/part")

    private def reject(
        ctx: Ctx,
        reason: RejectReason,
        counter: JobCounter,
        detail: String,
        loc: String,
        key: Option[String],
        raw: String
    ): Unit =
      JobCounter.RejectedRecords.inc(ctx)
      counter.inc(ctx)
      write(RejectOutput, Wire.write(rejects.reject(reason, detail, loc, key, Some(raw))))
      JobCounter.RejectsWritten.inc(ctx)

    override def map(offset: LongWritable, value: Text, ctx: Ctx): Unit =
      JobCounter.InputRecords.inc(ctx)
      val text = value.toString
      val loc = s"$fileName@${offset.get}"
      Wire.readValidated[PublicationTeam](text) match
        case Left(err) =>
          val (reason, counter) = err match
            case _: WireError.MalformedJson =>
              (RejectReason.MalformedRecord, JobCounter.MalformedRecords)
            case _ => (RejectReason.ContractViolation, JobCounter.SchemaFailureRecords)
          reject(ctx, reason, counter, err.message, loc, None, text)
        case Right(team) if !validMembership(team) =>
          reject(
            ctx,
            RejectReason.ContractViolation,
            JobCounter.SchemaFailureRecords,
            "mention IDs do not match work and positions",
            loc,
            Some(team.workId),
            text
          )
        case Right(team) =>
          JobCounter.AcceptedRecords.inc(ctx)
          JobCounter.incTeamSize(ctx, team.teamSize)
          if team.teamSize > maxTeam then
            JobCounter.OversizeAuthorTeams.inc(ctx)
            write(OversizeOutput, Wire.write(team))
            JobCounter.OversizeTeamsWritten.inc(ctx)
          if team.teamSize < 2 then JobCounter.TeamsWithoutPairs.inc(ctx)
          var count = 0L
          expand(team, run).foreach { p =>
            write(PairOutput, Wire.write(p))
            count += 1
          }
          if count > 0 then JobCounter.EmittedPairs.inc(ctx, count)
