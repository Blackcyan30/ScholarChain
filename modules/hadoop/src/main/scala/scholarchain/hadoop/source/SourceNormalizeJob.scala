package scholarchain.hadoop.source

import java.util.Locale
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
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validator}
import scholarchain.core.wire.{RecordCodec, Wire}
import scholarchain.hadoop.common.*

object SourceNormalizeJob:
  val JobName = "J02-source-normalize"
  val PolicyVersion = "source-normalize-v1"
  private val OrcidPolicyVersion = "source-normalize-orcid-v2"
  val SourceKey = "scholarchain.source.kind"
  val ModeKey = "scholarchain.source.mode"
  val outputs = Vector(
    "works",
    "mentions",
    "metadata",
    "affiliations",
    "authors",
    "assertions",
    "institutions",
    "topics",
    "rejects"
  )

  private[hadoop] def outputCounterName(name: String): String =
    name.toUpperCase(Locale.ROOT) + "_WRITTEN"

  final case class Spec(
      input: Path,
      outputBase: Path,
      source: String,
      mode: String,
      snapshotLabel: String,
      codeVersion: String,
      configVersion: Int,
      configDigest: String,
      attempt: Int = 1,
      maxFileBytes: Int = 16777216
  ):
    private[SourceNormalizeJob] def policyVersion: String =
      if source == "orcid" then OrcidPolicyVersion else PolicyVersion

    def snapshotId: String = StableIds
      .snapshotId(source, snapshotLabel)
      .fold(e => throw new IllegalArgumentException(e.message), identity)
    private[SourceNormalizeJob] def manifest(inputSelection: Path): RunManifest =
      val snapshots = Vector(snapshotId)
      val parameters = Map(
        "source" -> source,
        "mode" -> mode,
        "policyVersion" -> policyVersion,
        "maxFileBytes" -> maxFileBytes.toString,
        "inputSelection" -> inputSelection.toString
      )
      val id = StableIds.runId(
        JobName,
        codeVersion,
        configVersion,
        configDigest,
        attempt,
        snapshots,
        Vector.empty,
        parameters
      )
      RunManifest(
        id,
        JobName,
        codeVersion,
        configVersion,
        configDigest,
        attempt,
        snapshots,
        Vector.empty,
        parameters
      )
  final case class Result(
      runId: String,
      jobDir: Path,
      skipped: Boolean,
      counters: Vector[(String, Long)]
  )

  def run(spec: Spec, baseConf: Configuration = new Configuration()): Result =
    require(
      Set(("crossref", "work"), ("openalex", "work"), ("openalex", "author"), ("orcid", "author"))
        .contains((spec.source, spec.mode)),
      "unsupported source and mode"
    )
    require(
      spec.maxFileBytes > 0 && spec.maxFileBytes <= WholeFileReader.MaxFileBytes,
      s"maxFileBytes must be between 1 and ${WholeFileReader.MaxFileBytes}"
    )
    val inputSelection = spec.input.getFileSystem(baseConf).makeQualified(spec.input)
    val manifest = spec.manifest(inputSelection)
    val id = manifest.runId
    val dir = OutputLayout(spec.outputBase, spec.snapshotId, id).jobDir(JobName)
    val fs = dir.getFileSystem(baseConf)
    if !JobSupport.prepareOutput(fs, dir, baseConf) then Result(id, dir, true, Vector.empty)
    else
      val conf = new Configuration(baseConf)
      JobSupport.configureCompression(conf)
      RunContext(id, spec.snapshotId, spec.policyVersion, JobName).toConf(conf)
      conf.set(SourceKey, spec.source)
      conf.set(ModeKey, spec.mode)
      conf.setInt("scholarchain.source.max.file.bytes", spec.maxFileBytes)
      val job = Job.getInstance(conf, s"$JobName $id")
      job.setJarByClass(classOf[SourceMapper])
      if spec.source == "orcid" then job.setInputFormatClass(classOf[WholeFileInputFormat])
      else job.setInputFormatClass(classOf[TextInputFormat])
      FileInputFormat.setInputPaths(job, inputSelection)
      job.setMapperClass(classOf[SourceMapper])
      job.setNumReduceTasks(0)
      job.setOutputKeyClass(classOf[NullWritable])
      job.setOutputValueClass(classOf[Text])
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
      if !job.waitForCompletion(false) then
        throw new IllegalStateException(s"$JobName failed for run $id; see the job log")
      val counters = job.getCounters
      JobSupport.reconcile(counters)
      JobSupport.writeCounters(fs, dir, counters)
      JobSupport.writeManifest(fs, dir, manifest)
      Result(id, dir, false, JobCounter.snapshot(counters))

  def main(args: Array[String]): Unit =
    val kv = JobArgs.parse(args)
    def req(k: String): String =
      kv.getOrElse(k, throw new IllegalArgumentException(s"missing --$k"))
    val result = run(
      Spec(
        new Path(req("input")),
        new Path(req("output-base")),
        req("source"),
        req("mode"),
        req("snapshot-label"),
        req("code-version"),
        req("config-version").toInt,
        req("config-digest"),
        kv.get("attempt").fold(1)(_.toInt),
        kv.get("max-file-bytes").fold(16777216)(_.toInt)
      )
    )
    println(s"$JobName run ${result.runId}: ${result.jobDir}; skipped=${result.skipped}")
    result.counters.foreach((k, v) => println(s"  $k=$v"))

  final class SourceMapper extends Mapper[LongWritable, Text, NullWritable, Text]:
    private type Ctx = Mapper[LongWritable, Text, NullWritable, Text]#Context
    private var mos: MultipleOutputs[NullWritable, Text] = null
    private var run: RunContext = null
    private var source = ""
    private var mode = ""
    private var rejects: RejectFactory = null
    private var file = ""
    override def setup(ctx: Ctx): Unit =
      run = RunContext.fromConf(ctx.getConfiguration)
      source = ctx.getConfiguration.get(SourceKey)
      mode = ctx.getConfiguration.get(ModeKey)
      val kind = source match
        case "crossref" => SourceType.Crossref
        case "openalex" => SourceType.OpenAlex
        case "orcid"    => SourceType.Orcid
        case other      => throw new IllegalArgumentException(s"unsupported source: $other")
      rejects = new RejectFactory(run, kind)
      file = ctx.getInputSplit.asInstanceOf[FileSplit].getPath.toString
      mos = new MultipleOutputs[NullWritable, Text](ctx)
    override def cleanup(ctx: Ctx): Unit = mos.close()
    private def write(name: String, json: String): Unit =
      mos.write(name, NullWritable.get(), new Text(json), s"$name/part")
    private def valid[T: Validator](values: Vector[T]): Option[String] =
      values.iterator.map(Validation.validate(_)).collectFirst { case Left(errors) =>
        errors.map(_.render).mkString("; ")
      }
    private def emit[T: RecordCodec](name: String, values: Vector[T], ctx: Ctx): Unit =
      values.foreach { value =>
        write(name, Wire.write(value))
        ctx.getCounter(JobCounter.Group, outputCounterName(name)).increment(1)
      }
    override def map(offset: LongWritable, text: Text, ctx: Ctx): Unit =
      JobCounter.InputRecords.inc(ctx)
      val raw = text.toString
      val readerStatus = if source == "orcid" then offset.get else 0L
      val parsed = if readerStatus == WholeFileReader.Oversize then
        Left(
          NormalizationFailure(RejectReason.ContractViolation, "ORCID profile exceeds byte limit")
        )
      else if readerStatus == WholeFileReader.UnsupportedCompression then
        Left(
          NormalizationFailure(
            RejectReason.UnsupportedRecordType,
            "unsupported ORCID compression format"
          )
        )
      else if readerStatus == WholeFileReader.MalformedCompression then
        Left(NormalizationFailure(RejectReason.MalformedRecord, "invalid gzip ORCID profile"))
      else if readerStatus == WholeFileReader.StorageReadFailure then
        Left(
          NormalizationFailure(RejectReason.MalformedRecord, "ORCID profile storage read failed")
        )
      else if readerStatus == WholeFileReader.InvalidEncoding then
        Left(NormalizationFailure(RejectReason.MalformedRecord, "invalid UTF-8 ORCID profile"))
      else
        (source, mode) match
          case ("crossref", _)      => CrossrefNormalizer.normalize(raw, run)
          case ("openalex", "work") => OpenAlexNormalizer.work(raw, run)
          case ("openalex", _)      => OpenAlexNormalizer.author(raw, run)
          case ("orcid", _)         => OrcidNormalizer.normalize(raw, run)
          case _                    =>
            throw new IllegalArgumentException(s"unsupported source and mode: $source/$mode")
      val checked = parsed.flatMap { v =>
        val failure = Vector(
          valid(v.works),
          valid(v.workMetadata),
          valid(v.workAffiliations),
          valid(v.authorObservations),
          valid(v.orcidWorkAssertions),
          valid(v.institutions),
          valid(v.topics),
          valid(v.works.flatMap(_.authors))
        ).flatten.headOption
        failure
          .map(s => Left(NormalizationFailure(RejectReason.ContractViolation, s)))
          .getOrElse(Right(v))
      }
      checked match
        case Left(f) =>
          JobCounter.RejectedRecords.inc(ctx)
          val counter = f.reason match
            case RejectReason.MalformedRecord       => JobCounter.MalformedRecords
            case RejectReason.UnsupportedRecordType => JobCounter.UnsupportedRecords
            case RejectReason.MissingRequiredField  => JobCounter.MissingFieldRecords
            case RejectReason.InvalidIdentifier     => JobCounter.InvalidIdentifierRecords
            case RejectReason.ContractViolation     => JobCounter.SchemaFailureRecords
          counter.inc(ctx)
          write(
            "rejects",
            Wire.write(
              rejects.reject(
                f.reason,
                f.detail,
                s"$file@${if readerStatus < 0 then 0L else offset.get}",
                f.sourceRecordId,
                Option.when(readerStatus >= 0 || readerStatus == WholeFileReader.Oversize)(raw)
              )
            )
          )
          JobCounter.RejectsWritten.inc(ctx)
        case Right(v) =>
          JobCounter.AcceptedRecords.inc(ctx)
          emit("works", v.works, ctx)
          emit("mentions", v.works.flatMap(_.authors), ctx)
          emit("metadata", v.workMetadata, ctx)
          emit("affiliations", v.workAffiliations, ctx)
          emit("authors", v.authorObservations, ctx)
          emit("assertions", v.orcidWorkAssertions, ctx)
          emit("institutions", v.institutions, ctx)
          emit("topics", v.topics, ctx)
