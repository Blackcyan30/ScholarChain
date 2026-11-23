package scholarchain.hadoop.team

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.{Job, Mapper, Reducer}
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, FileSplit, TextInputFormat}
import org.apache.hadoop.mapreduce.lib.output.{
  FileOutputFormat,
  LazyOutputFormat,
  MultipleOutputs,
  TextOutputFormat
}
import scholarchain.core.ids.StableIds
import scholarchain.core.model.{RejectReason, RunManifest, SourceType, WorkRecord}
import scholarchain.core.wire.{Wire, WireError}
import scholarchain.hadoop.common.*

/** J07 PublicationTeamJob: J01 `works/` to author-paper records and publication teams. The contract
  * is `modules/hadoop/JOBS.md`; the pure logic is [[TeamBuilder]].
  */
object PublicationTeamJob:
  val JobName = "J07-publication-team"
  val AuthorshipOutput = "authorship"
  val TeamOutput = "teams"
  val RejectOutput = "rejects"

  private val WorkPrefix = "W\u001f"
  private val RejectPrefix = "R\u001f"
  private val Sep = '\u001f'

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
      reducers: Int = 4
  ):
    def snapshotId: String =
      StableIds
        .snapshotId(datasetId, snapshotLabel)
        .fold(e => throw new IllegalArgumentException(e.message), identity)
    def parameters: Map[String, String] = Map("policyVersion" -> TeamBuilder.PolicyVersion)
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
    require(spec.reducers >= 1, "reducers must be >= 1")
    val runId = spec.runId
    val jobDir = OutputLayout(spec.outputBase, spec.snapshotId, runId).jobDir(JobName)
    val fs = jobDir.getFileSystem(baseConf)
    if !JobSupport.prepareOutput(fs, jobDir, baseConf) then
      Result(runId, jobDir, true, Vector.empty)
    else
      val conf = new Configuration(baseConf)
      JobSupport.configureCompression(conf)
      RunContext(runId, spec.snapshotId, TeamBuilder.PolicyVersion, JobName).toConf(conf)
      val job = Job.getInstance(conf, s"$JobName $runId")
      job.setJarByClass(classOf[TeamMapper])
      job.setInputFormatClass(classOf[TextInputFormat])
      FileInputFormat.setInputPaths(job, spec.input)
      job.setMapperClass(classOf[TeamMapper])
      job.setMapOutputKeyClass(classOf[Text])
      job.setMapOutputValueClass(classOf[Text])
      job.setPartitionerClass(classOf[HashKeyPartitioner[Text]])
      job.setReducerClass(classOf[TeamReducer])
      job.setNumReduceTasks(spec.reducers)
      job.setOutputKeyClass(classOf[NullWritable])
      job.setOutputValueClass(classOf[Text])
      LazyOutputFormat.setOutputFormatClass(job, classOf[TextOutputFormat[NullWritable, Text]])
      Seq(AuthorshipOutput, TeamOutput, RejectOutput).foreach { n =>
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
    * required; `--dataset-id --attempt --reducers --input-run-id` (repeatable by comma) optional.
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
      reducers = kv.get("reducers").fold(4)(_.toInt)
    )
    val r = run(spec)
    println(
      s"$JobName run ${r.runId} ${if r.skipped then "already complete" else "done"}: ${r.jobDir}"
    )
    r.counters.foreach((k, v) => println(s"  $k=$v"))

  /** Input: (offset, one WorkRecord JSON line). Output: `W<US>workId` to `location<US>json`, or
    * `R<US>rejectId` to a RejectRecord for a line that is not a valid WorkRecord. Counters:
    * INPUT_RECORDS, REJECTED_RECORDS, MALFORMED_RECORDS, SCHEMA_FAILURE_RECORDS.
    */
  final class TeamMapper extends Mapper[LongWritable, Text, Text, Text]:
    private type Ctx = Mapper[LongWritable, Text, Text, Text]#Context
    private var rejects: RejectFactory = null
    private var fileName = ""
    private val outKey = new Text
    private val outValue = new Text

    override def setup(ctx: Ctx): Unit =
      rejects = new RejectFactory(RunContext.fromConf(ctx.getConfiguration), SourceType.Dblp)
      fileName = ctx.getInputSplit match
        case s: FileSplit => s.getPath.getName
        case _            => "input"

    override def map(offset: LongWritable, value: Text, ctx: Ctx): Unit =
      JobCounter.InputRecords.inc(ctx)
      val line = value.toString
      val location = s"$fileName@${offset.get}"
      Wire.readValidated[WorkRecord](line) match
        case Right(w) =>
          outKey.set(WorkPrefix + w.workId)
          outValue.set(location + Sep + line)
          ctx.write(outKey, outValue)
        case Left(err) =>
          val (reason, counter) = err match
            case _: WireError.MalformedJson =>
              (RejectReason.MalformedRecord, JobCounter.MalformedRecords)
            case _ => (RejectReason.ContractViolation, JobCounter.SchemaFailureRecords)
          JobCounter.RejectedRecords.inc(ctx)
          counter.inc(ctx)
          val r = rejects.reject(reason, err.message, location, None, Some(line))
          outKey.set(RejectPrefix + r.rejectId)
          outValue.set(Wire.write(r))
          ctx.write(outKey, outValue)

  /** Input: shuffle key and all its values. A `W` key holds the lines of one work ID; the smallest
    * JSON text wins (deterministic), each other is a DUPLICATE_RECORDS reject. A work whose
    * mentions cannot be keyed is an INVALID_IDENTIFIER reject. Output (named outputs, gzip text):
    * `authorship/` AuthorshipRecord, `teams/` PublicationTeam, `rejects/` RejectRecord. Counters:
    * ACCEPTED_RECORDS, REJECTED_RECORDS, DUPLICATE_RECORDS, INVALID_IDENTIFIER_RECORDS,
    * AUTHORSHIP_WRITTEN, TEAMS_WRITTEN, COLLAPSED_AUTHORS, WORKS_WITHOUT_AUTHORS, REJECTS_WRITTEN,
    * and the team size histogram.
    */
  final class TeamReducer extends Reducer[Text, Text, NullWritable, Text]:
    private type Ctx = Reducer[Text, Text, NullWritable, Text]#Context
    private var mos: MultipleOutputs[NullWritable, Text] = null
    private var run: RunContext = null
    private var rejects: RejectFactory = null
    private val line = new Text

    override def setup(ctx: Ctx): Unit =
      run = RunContext.fromConf(ctx.getConfiguration)
      mos = new MultipleOutputs[NullWritable, Text](ctx)
      rejects = new RejectFactory(run, SourceType.Dblp)

    override def cleanup(ctx: Ctx): Unit = mos.close()

    private def write(name: String, json: String): Unit =
      line.set(json)
      mos.write(name, NullWritable.get(), line, s"$name/part")

    override def reduce(key: Text, values: java.lang.Iterable[Text], ctx: Ctx): Unit =
      val vs = Vector.newBuilder[String]
      values.forEach(v => vs += v.toString)
      val all = vs.result()
      if key.toString.startsWith(RejectPrefix) then
        all.sorted.foreach { r =>
          write(RejectOutput, r)
          JobCounter.RejectsWritten.inc(ctx)
        }
      else
        val ordered = all.map { v =>
          val i = v.indexOf(Sep)
          (v.substring(i + 1), v.substring(0, i))
        }.sorted
        val (json, _) = ordered.head
        val work = Wire.read[WorkRecord](json).toOption.get
        ordered.tail.foreach { (_, loc) =>
          JobCounter.DuplicateRecords.inc(ctx)
          JobCounter.RejectedRecords.inc(ctx)
          val r = rejects.reject(
            RejectReason.ContractViolation,
            s"duplicate work ${work.workId}; kept the lexicographically smallest record",
            loc,
            Some(work.workId),
            None
          )
          write(RejectOutput, Wire.write(r))
          JobCounter.RejectsWritten.inc(ctx)
        }
        TeamBuilder.build(work, run) match
          case Left(reason) =>
            JobCounter.RejectedRecords.inc(ctx)
            JobCounter.InvalidIdentifierRecords.inc(ctx)
            val r = rejects.reject(
              RejectReason.InvalidIdentifier,
              reason,
              ordered.head._2,
              Some(work.workId),
              None
            )
            write(RejectOutput, Wire.write(r))
            JobCounter.RejectsWritten.inc(ctx)
          case Right(built) =>
            JobCounter.AcceptedRecords.inc(ctx)
            built.authorship.foreach { a =>
              write(AuthorshipOutput, Wire.write(a))
              JobCounter.AuthorshipWritten.inc(ctx)
            }
            if built.collapsed > 0 then JobCounter.CollapsedAuthors.inc(ctx, built.collapsed)
            built.team match
              case Some(t) =>
                write(TeamOutput, Wire.write(t))
                JobCounter.TeamsWritten.inc(ctx)
                JobCounter.incTeamSize(ctx, t.teamSize)
              case None => JobCounter.WorksWithoutAuthors.inc(ctx)
