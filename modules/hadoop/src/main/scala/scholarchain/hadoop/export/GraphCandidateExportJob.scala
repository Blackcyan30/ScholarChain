package scholarchain.hadoop.graphoutput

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
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.Validator
import scholarchain.core.wire.{RecordCodec, Wire}
import scholarchain.hadoop.common.*
import scholarchain.hadoop.link.LinkJobSupport

object GraphCandidateExportJob:
  val JobName = "J09-graph-candidate-export"
  val Policy = "graph-export-v2"
  val outputs = Vector(
    "works",
    "mentions",
    "authorship",
    "teams",
    "pairs",
    "topics",
    "institutions",
    "metadata",
    "affiliations",
    "decisions",
    "rejects"
  )

  def classify(line: String): Either[String, (String, String)] =
    def read[T: RecordCodec: Validator](name: String)(id: T => String) =
      Wire.readValidated[T](line).left.map(_.message).map(v => (name, id(v)))
    val kind = scala.util.Try(ujson.read(line)("recordType").str).toOption.getOrElse("")
    kind match
      case "WorkRecord"       => read[WorkRecord]("works")(_.workId)
      case "AuthorMention"    => read[AuthorMention]("mentions")(_.mentionId)
      case "AuthorshipRecord" =>
        read[AuthorshipRecord]("authorship")(x => x.workId + "\u001f" + x.mentionId)
      case "PublicationTeam"       => read[PublicationTeam]("teams")(_.workId)
      case "CoauthorPairCandidate" =>
        read[CoauthorPairCandidateV3]("pairs")(x =>
          x.workId + "\u001f" + x.mentionIdA + "\u001f" + x.mentionIdB
        )
      case "Topic"                 => read[Topic]("topics")(_.topicId)
      case "Institution"           => read[Institution]("institutions")(_.institutionId)
      case "SourceWorkMetadata"    => read[SourceWorkMetadata]("metadata")(_.workId)
      case "SourceWorkAffiliation" => read[SourceWorkAffiliation]("affiliations")(_.mentionId)
      case "MatchDecision"         =>
        read[MatchDecision]("decisions")(x => x.sourceId + "\u001f" + x.targetId)
      case _ => Left("unsupported or malformed record type")

  final case class Spec(
      inputs: Vector[Path],
      outputBase: Path,
      snapshotLabel: String,
      codeVersion: String,
      configDigest: String,
      inputRunIds: Vector[String],
      fingerprint: String,
      inputSnapshotIds: Vector[String],
      reducers: Int = 2,
      attempt: Int = 1,
      sourceInputSha256: Option[String] = None
  ):
    val snapshotId = StableIds
      .snapshotId("dblp", snapshotLabel)
      .fold(e => throw new IllegalArgumentException(e.message), identity)
    require(
      inputSnapshotIds.nonEmpty && inputSnapshotIds.forall(StableIds.isSnapshotId),
      "input snapshot IDs must be non-empty and valid"
    )
    require(sourceInputSha256.forall(_.matches("[0-9a-f]{64}")), "invalid source SHA-256")
    val parameters = Map(
      "policyVersion" -> Policy,
      "inputFingerprint" -> fingerprint,
      "outputSnapshotId" -> snapshotId
    ) ++ sourceInputSha256.map("sourceInputSha256" -> _)
    val runId = StableIds.runId(
      JobName,
      codeVersion,
      1,
      configDigest,
      attempt,
      inputSnapshotIds,
      inputRunIds,
      parameters
    )

  final case class Result(
      runId: String,
      jobDir: Path,
      skipped: Boolean,
      counters: Vector[(String, Long)]
  )

  def main(args: Array[String]): Unit =
    val kv = JobArgs.parse(args)
    val inputs = kv("inputs").split(',').toVector.map(new Path(_))
    val spec = Spec(
      inputs,
      new Path(kv("output-base")),
      kv("snapshot-label"),
      kv("code-version"),
      kv("config-digest"),
      kv.get("input-run-id").fold(Vector.empty[String])(_.split(',').toVector),
      kv("input-fingerprint"),
      kv("input-snapshot-ids").split(',').toVector,
      kv.get("reducers").fold(2)(_.toInt)
    )
    println(run(spec))

  def run(spec: Spec, base: Configuration = new Configuration()): Result =
    require(
      spec.inputs.nonEmpty && spec.reducers > 0 && IdHash.TextHashPattern.matches(spec.fingerprint)
    )
    val dir = OutputLayout(spec.outputBase, spec.snapshotId, spec.runId).jobDir(JobName)
    val fs = dir.getFileSystem(base)
    if !JobSupport.prepareOutput(fs, dir, base) then Result(spec.runId, dir, true, Vector.empty)
    else
      val conf = new Configuration(base)
      JobSupport.configureCompression(conf)
      RunContext(spec.runId, spec.snapshotId, Policy, JobName).toConf(conf)
      val job = Job.getInstance(conf, JobName)
      job.setJarByClass(classOf[ExportMapper])
      job.setInputFormatClass(classOf[TextInputFormat])
      FileInputFormat.setInputPaths(job, spec.inputs*)
      job.setMapperClass(classOf[ExportMapper])
      job.setMapOutputKeyClass(classOf[Text]); job.setMapOutputValueClass(classOf[Text])
      job.setPartitionerClass(classOf[HashKeyPartitioner[Text]])
      job.setReducerClass(classOf[ExportReducer]); job.setNumReduceTasks(spec.reducers)
      job.setOutputKeyClass(classOf[NullWritable]); job.setOutputValueClass(classOf[Text])
      LazyOutputFormat.setOutputFormatClass(job, classOf[TextOutputFormat[NullWritable, Text]])
      outputs.foreach(n =>
        MultipleOutputs.addNamedOutput(
          job,
          n,
          classOf[TextOutputFormat[NullWritable, Text]],
          classOf[NullWritable],
          classOf[Text]
        )
      )
      FileOutputFormat.setOutputPath(job, dir)
      if !job.waitForCompletion(false) then throw new IllegalStateException(s"$JobName failed")
      val counters = job.getCounters
      JobSupport.reconcile(counters)
      outputs.foreach(n => fs.mkdirs(new Path(dir, n)))
      JobSupport.writeCounters(fs, dir, counters)
      JobSupport.writeManifest(
        fs,
        dir,
        RunManifest(
          spec.runId,
          JobName,
          spec.codeVersion,
          1,
          spec.configDigest,
          spec.attempt,
          spec.inputSnapshotIds,
          spec.inputRunIds,
          spec.parameters
        )
      )
      Result(spec.runId, dir, false, JobCounter.snapshot(counters))

  final class ExportMapper extends Mapper[LongWritable, Text, Text, Text]:
    private type Ctx = Mapper[LongWritable, Text, Text, Text]#Context
    private var run: RunContext = null
    private var file = ""
    override def setup(ctx: Ctx): Unit =
      run = RunContext.fromConf(ctx.getConfiguration)
      file = ctx.getInputSplit.asInstanceOf[FileSplit].getPath.toString
    override def map(offset: LongWritable, value: Text, ctx: Ctx): Unit =
      JobCounter.InputRecords.inc(ctx)
      val line = value.toString
      classify(line) match
        case Right((kind, id)) =>
          JobCounter.AcceptedRecords.inc(ctx)
          ctx.write(new Text(kind + "\u001e" + id), new Text(line))
        case Left(error) =>
          val reject = LinkJobSupport.reject(run, s"$file@${offset.get}", error, line)
          JobCounter.RejectedRecords.inc(ctx); JobCounter.SchemaFailureRecords.inc(ctx)
          ctx.write(new Text("rejects\u001e" + reject.rejectId), new Text(Wire.write(reject)))

  final class ExportReducer extends Reducer[Text, Text, NullWritable, Text]:
    private type Ctx = Reducer[Text, Text, NullWritable, Text]#Context
    private var mos: MultipleOutputs[NullWritable, Text] = null
    override def setup(ctx: Ctx): Unit = mos = new MultipleOutputs(ctx)
    override def reduce(key: Text, values: java.lang.Iterable[Text], ctx: Ctx): Unit =
      val kind = key.toString.takeWhile(_ != '\u001e')
      val it = values.iterator()
      while it.hasNext do
        mos.write(kind, NullWritable.get(), new Text(it.next()), s"$kind/part")
        if kind == "rejects" then JobCounter.RejectsWritten.inc(ctx)
        else ctx.getCounter("ScholarChain.Export", kind).increment(1)
    override def cleanup(ctx: Ctx): Unit = mos.close()
