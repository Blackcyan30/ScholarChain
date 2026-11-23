package scholarchain.hadoop.link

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
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*
import scholarchain.core.wire.{Wire, WireError}
import scholarchain.hadoop.common.*

object ExactIdentifierIndexJob:
  val JobName = "J03-exact-identifier-index"
  val PolicyVersion = "exact-index-v1"

  def extract(w: WorkRecord): Vector[ExactIdentifierKey] =
    val dois =
      (w.doi.toVector ++ Option.when(w.source == SourceType.Crossref)(w.sourceRecordId)).distinct
        .map(ExactIdentifierKey(ExactIdType.Doi, _, w.workId, w.provenance))
    val arxivs =
      (w.arxivId.toVector ++ Option.when(w.source == SourceType.Arxiv)(w.sourceRecordId)).distinct
        .map(ExactIdentifierKey(ExactIdType.Arxiv, _, w.workId, w.provenance))
    val own = dois ++ arxivs ++ Vector(
      Option.when(w.source == SourceType.OpenAlex)(
        ExactIdentifierKey(ExactIdType.OpenAlexWork, w.sourceRecordId, w.workId, w.provenance)
      ),
      Option.when(w.source == SourceType.SemanticScholar)(
        ExactIdentifierKey(ExactIdType.S2Paper, w.sourceRecordId, w.workId, w.provenance)
      )
    ).flatten
    own ++ w.authors.flatMap { a =>
      Vector(
        a.orcid.map(ExactIdentifierKey(ExactIdType.Orcid, _, a.mentionId, a.provenance)),
        a.dblpPersonKey.map(
          ExactIdentifierKey(ExactIdType.DblpPerson, _, a.mentionId, a.provenance)
        ),
        a.openAlexAuthorId.map(
          ExactIdentifierKey(ExactIdType.OpenAlexAuthor, _, a.mentionId, a.provenance)
        )
      ).flatten
    }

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
      inputFingerprint: String = ""
  ):
    def snapshotId: String = StableIds
      .snapshotId(datasetId, snapshotLabel)
      .fold(e => throw new IllegalArgumentException(e.message), identity)
    def parameters: Map[String, String] =
      Map("policyVersion" -> PolicyVersion, "inputFingerprint" -> inputFingerprint)
    def runId: String = StableIds.runId(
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
    require(
      IdHash.TextHashPattern.matches(spec.inputFingerprint),
      "input-fingerprint must be a sha256 of the selected immutable input"
    )
    val source = spec.datasetId match
      case "dblp"     => SourceType.Dblp
      case "openalex" => SourceType.OpenAlex
      case "crossref" => SourceType.Crossref
      case "s2"       => SourceType.SemanticScholar
      case "arxiv"    => SourceType.Arxiv
      case _          => throw new IllegalArgumentException("unsupported dataset-id for work index")
    val dir = OutputLayout(spec.outputBase, spec.snapshotId, spec.runId).jobDir(JobName)
    val fs = dir.getFileSystem(baseConf)
    if !JobSupport.prepareOutput(fs, dir, baseConf) then Result(spec.runId, dir, true, Vector.empty)
    else
      val conf = new Configuration(baseConf)
      JobSupport.configureCompression(conf)
      RunContext(spec.runId, spec.snapshotId, PolicyVersion, JobName).toConf(conf)
      conf.set("scholarchain.index.source", source.wire)
      val job = Job.getInstance(conf, s"$JobName ${spec.runId}")
      job.setJarByClass(classOf[IndexMapper])
      job.setInputFormatClass(classOf[TextInputFormat])
      FileInputFormat.setInputPaths(job, spec.input)
      job.setMapperClass(classOf[IndexMapper])
      job.setNumReduceTasks(0)
      job.setOutputKeyClass(classOf[NullWritable])
      job.setOutputValueClass(classOf[Text])
      LazyOutputFormat.setOutputFormatClass(job, classOf[TextOutputFormat[NullWritable, Text]])
      Seq("index", "rejects").foreach(n =>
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
      fs.mkdirs(new Path(dir, "index"))
      JobSupport.writeCounters(fs, dir, counters)
      JobSupport.writeManifest(
        fs,
        dir,
        RunManifest(
          spec.runId,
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
      Result(spec.runId, dir, false, JobCounter.snapshot(counters))

  def main(args: Array[String]): Unit =
    val kv = JobArgs.parse(args)
    def req(k: String) = kv.getOrElse(k, throw new IllegalArgumentException(s"missing --$k"))
    val r = run(
      Spec(
        new Path(req("input")),
        new Path(req("output-base")),
        kv.getOrElse("dataset-id", "dblp"),
        req("snapshot-label"),
        req("code-version"),
        req("config-version").toInt,
        req("config-digest"),
        kv.get("input-run-id").fold(Vector.empty[String])(_.split(',').toVector),
        kv.get("attempt").fold(1)(_.toInt),
        req("input-fingerprint")
      )
    )
    println(s"$JobName ${r.runId}: ${r.jobDir}")

  final class IndexMapper extends Mapper[LongWritable, Text, NullWritable, Text]:
    private type Ctx = Mapper[LongWritable, Text, NullWritable, Text]#Context
    private var outputs: MultipleOutputs[NullWritable, Text] = null
    private var rejects: RejectFactory = null
    private var fileName = ""
    private var source: SourceType = SourceType.Dblp
    override def setup(ctx: Ctx): Unit =
      outputs = new MultipleOutputs(ctx)
      source = SourceType.values
        .find(_.wire == ctx.getConfiguration.get("scholarchain.index.source"))
        .getOrElse(throw new IllegalArgumentException("invalid index source"))
      rejects = new RejectFactory(RunContext.fromConf(ctx.getConfiguration), source)
      fileName = ctx.getInputSplit match
        case s: FileSplit => s.getPath.getName
        case _            => "input"
    override def map(offset: LongWritable, value: Text, ctx: Ctx): Unit =
      JobCounter.InputRecords.inc(ctx)
      val line = value.toString
      Wire.readValidated[WorkRecord](line) match
        case Right(w) if w.source == source =>
          extract(w).foreach { key =>
            outputs.write("index", NullWritable.get(), new Text(Wire.write(key)), "index/part")
            ctx.getCounter("ScholarChain", "INDEX_KEYS_WRITTEN").increment(1)
          }
          JobCounter.AcceptedRecords.inc(ctx)
        case Right(_) =>
          val r = rejects.reject(
            RejectReason.ContractViolation,
            "work source differs from dataset",
            s"$fileName@${offset.get}",
            None,
            Some(line)
          )
          outputs.write("rejects", NullWritable.get(), new Text(Wire.write(r)), "rejects/part")
          JobCounter.RejectedRecords.inc(ctx)
          JobCounter.SchemaFailureRecords.inc(ctx)
          JobCounter.RejectsWritten.inc(ctx)
        case Left(err) =>
          val reason = err match
            case _: WireError.MalformedJson =>
              JobCounter.MalformedRecords.inc(ctx)
              RejectReason.MalformedRecord
            case _ =>
              JobCounter.SchemaFailureRecords.inc(ctx)
              RejectReason.ContractViolation
          JobCounter.RejectedRecords.inc(ctx)
          val reject =
            rejects.reject(reason, err.message, s"$fileName@${offset.get}", None, Some(line))
          outputs.write("rejects", NullWritable.get(), new Text(Wire.write(reject)), "rejects/part")
          JobCounter.RejectsWritten.inc(ctx)
    override def cleanup(ctx: Ctx): Unit = outputs.close()
