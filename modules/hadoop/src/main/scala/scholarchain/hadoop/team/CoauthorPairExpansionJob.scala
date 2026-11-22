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
  CoauthorPairCandidate,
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
  val JobName = "J08-coauthor-pair-expansion"
  val PolicyVersion = "coauthor-pair-expansion-v1"
  val PairOutput = "pairs"

  /** Named output (Hadoop forbids `-` in the name); its files sit under `oversize-teams/`. */
  val OversizeOutput = "oversize"
  val OversizeDir = "oversize-teams"
  val RejectOutput = "rejects"

  /** Oversize threshold key: a team with more than this many researchers is not expanded. */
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
    if !JobSupport.prepareOutput(fs, jobDir) then Result(runId, jobDir, true, Vector.empty)
    else
      val conf = new Configuration(baseConf)
      JobSupport.configureCompression(conf)
      RunContext(runId, spec.snapshotId, PolicyVersion, JobName).toConf(conf)
      conf.setInt(MaxTeamSizeKey, spec.maxTeamSize)
      val job = Job.getInstance(conf, s"$JobName $runId")
      job.setJarByClass(classOf[PairMapper])
      job.setInputFormatClass(classOf[TextInputFormat])
      FileInputFormat.addInputPath(job, spec.input)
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

  /** Pure expansion: pairs i < j in team order, endpoints in the core canonical order, positions
    * and mention IDs from the team provenance. Left when the team provenance does not follow the
    * J07 convention.
    */
  def expand(
      team: PublicationTeam,
      run: RunContext
  ): Either[String, Iterator[CoauthorPairCandidate]] =
    val ids = team.provenance.sourceRecordIds
    val members = ids.drop(1).map(TeamBuilder.parseMember)
    if ids.headOption.contains(team.workId) && members.size == team.teamSize &&
      members.forall(_.isDefined)
    then
      val entries = members.flatten
      val base = Provenance(
        sourceType = SourceType.Dblp,
        sourceRecordIds = Vector.empty,
        snapshotId = Some(run.snapshotId),
        runId = run.runId,
        policyVersion = Some(run.policyVersion),
        promptVersion = None
      )
      val n = team.teamSize
      Right(
        for
          i <- Iterator.range(0, n)
          j <- Iterator.range(i + 1, n)
        yield
          val (a, b) = StableIds.canonicalPair(team.researcherIds(i), team.researcherIds(j))
          // Provenance lists the members in pair order (researcherA first).
          val iFirst = a == team.researcherIds(i)
          val (x, y) = if iFirst then (entries(i), entries(j)) else (entries(j), entries(i))
          CoauthorPairCandidate(
            researcherA = a,
            researcherB = b,
            workId = team.workId,
            year = team.year,
            provenance = base.copy(sourceRecordIds =
              Vector(team.workId, s"${x._1}:${x._2}", s"${y._1}:${y._2}")
            )
          )
      )
    else Left(s"team provenance of ${team.workId} does not follow the J07 convention")

  /** Input: (offset, one PublicationTeam JSON line). Output (named outputs, gzip text): `pairs/`
    * CoauthorPairCandidate; `oversize-teams/` the PublicationTeam of a team above the threshold
    * (not expanded); `rejects/` RejectRecord. Counters: INPUT_RECORDS, ACCEPTED_RECORDS,
    * REJECTED_RECORDS, MALFORMED_RECORDS, SCHEMA_FAILURE_RECORDS, OVERSIZE_AUTHOR_TEAMS,
    * OVERSIZE_TEAMS_WRITTEN, PAIRS_SKIPPED_OVERSIZE, EMITTED_PAIRS, TEAMS_WITHOUT_PAIRS,
    * REJECTS_WRITTEN and the team size histogram.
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
        case Right(team) if team.teamSize > maxTeam =>
          JobCounter.AcceptedRecords.inc(ctx)
          JobCounter.incTeamSize(ctx, team.teamSize)
          JobCounter.OversizeAuthorTeams.inc(ctx)
          write(OversizeOutput, Wire.write(team))
          JobCounter.OversizeTeamsWritten.inc(ctx)
          val n = team.teamSize.toLong
          JobCounter.PairsSkippedOversize.inc(ctx, n * (n - 1) / 2)
        case Right(team) =>
          expand(team, run) match
            case Left(why) =>
              reject(
                ctx,
                RejectReason.ContractViolation,
                JobCounter.SchemaFailureRecords,
                why,
                loc,
                Some(team.workId),
                text
              )
            case Right(pairs) =>
              JobCounter.AcceptedRecords.inc(ctx)
              JobCounter.incTeamSize(ctx, team.teamSize)
              if team.teamSize < 2 then JobCounter.TeamsWithoutPairs.inc(ctx)
              var count = 0L
              pairs.foreach { p =>
                write(PairOutput, Wire.write(p))
                count += 1
              }
              if count > 0 then JobCounter.EmittedPairs.inc(ctx, count)
