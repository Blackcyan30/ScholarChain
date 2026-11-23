package scholarchain.hadoop.dblp

import java.nio.charset.Charset
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.{Job, Mapper, Reducer}
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, FileSplit}
import org.apache.hadoop.mapreduce.lib.output.{
  FileOutputFormat,
  LazyOutputFormat,
  MultipleOutputs,
  TextOutputFormat
}
import scholarchain.core.ids.StableIds
import scholarchain.core.model.{RejectReason, RunManifest, SourceType}
import scholarchain.core.wire.{StrictJson, Wire}
import scholarchain.hadoop.common.*

/** J01 DblpExtractJob: DBLP XML to WorkRecord, AuthorMention, a detail record and rejects. The
  * contract is `modules/hadoop/JOBS.md`.
  */
object DblpExtractJob:
  val JobName = "J01-dblp-extract"
  val PolicyVersion = "dblp-extract-v2"
  val DetailRecordType = "DblpWorkDetail"
  val DetailSchemaVersion = 1

  val CharsetKey = "scholarchain.dblp.input.charset"
  val WorkOutput = "works"
  val MentionOutput = "mentions"
  val DetailOutput = "details"
  val RejectOutput = "rejects"

  /** Shuffle key prefixes: `W` work (key = work ID), `R` reject (key = reject ID). */
  private val WorkPrefix = "W\u001f"
  private val RejectPrefix = "R\u001f"

  final case class Spec(
      input: Path,
      outputBase: Path,
      datasetId: String,
      snapshotLabel: String,
      codeVersion: String,
      configVersion: Int,
      configDigest: String,
      attempt: Int = 1,
      reducers: Int = 4,
      charset: String = "ISO-8859-1",
      maxRecordBytes: Int = DblpXmlInputFormat.DefaultMaxRecordBytes,
      maxSplitBytes: Option[Long] = None
  ):
    def snapshotId: String =
      StableIds
        .snapshotId(datasetId, snapshotLabel)
        .fold(e => throw new IllegalArgumentException(e.message), identity)

    /** Logical parameters only: the reducer count and split size change layout, not content. */
    def parameters: Map[String, String] =
      Map(
        "charset" -> charset,
        "maxRecordBytes" -> maxRecordBytes.toString,
        "policyVersion" -> PolicyVersion
      )

    def runId: String =
      StableIds.runId(
        JobName,
        codeVersion,
        configVersion,
        configDigest,
        attempt,
        Seq(snapshotId),
        Seq.empty,
        parameters
      )

  final case class Result(
      runId: String,
      jobDir: Path,
      skipped: Boolean,
      counters: Vector[(String, Long)]
  )

  /** Runs the job unless its output directory is already complete (idempotent rerun). */
  def run(spec: Spec, baseConf: Configuration = new Configuration()): Result =
    require(spec.reducers >= 1, "reducers must be >= 1")
    val runId = spec.runId
    val layout = OutputLayout(spec.outputBase, spec.snapshotId, runId)
    val jobDir = layout.jobDir(JobName)
    val fs = jobDir.getFileSystem(baseConf)
    if !JobSupport.prepareOutput(fs, jobDir, baseConf) then
      Result(runId, jobDir, skipped = true, Vector.empty)
    else
      val conf = new Configuration(baseConf)
      JobSupport.configureCompression(conf)
      RunContext(runId, spec.snapshotId, PolicyVersion, JobName).toConf(conf)
      conf.set(CharsetKey, spec.charset)
      conf.setInt(DblpXmlInputFormat.MaxRecordBytesKey, spec.maxRecordBytes)

      val job = Job.getInstance(conf, s"$JobName $runId")
      job.setJarByClass(classOf[DblpExtractMapper])
      job.setInputFormatClass(classOf[DblpXmlInputFormat])
      FileInputFormat.setInputPaths(job, spec.input)
      spec.maxSplitBytes.foreach(FileInputFormat.setMaxInputSplitSize(job, _))
      job.setMapperClass(classOf[DblpExtractMapper])
      job.setMapOutputKeyClass(classOf[Text])
      job.setMapOutputValueClass(classOf[Text])
      job.setPartitionerClass(classOf[HashKeyPartitioner[Text]])
      job.setReducerClass(classOf[DblpExtractReducer])
      job.setNumReduceTasks(spec.reducers)
      job.setOutputKeyClass(classOf[NullWritable])
      job.setOutputValueClass(classOf[Text])
      LazyOutputFormat.setOutputFormatClass(job, classOf[TextOutputFormat[NullWritable, Text]])
      Seq(WorkOutput, MentionOutput, DetailOutput, RejectOutput).foreach { n =>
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
          runId = runId,
          jobName = JobName,
          codeVersion = spec.codeVersion,
          configVersion = spec.configVersion,
          configDigest = spec.configDigest,
          attempt = spec.attempt,
          inputSnapshotIds = Vector(spec.snapshotId),
          inputRunIds = Vector.empty,
          parameters = spec.parameters
        )
      )
      Result(runId, jobDir, skipped = false, JobCounter.snapshot(counters))

  /** `--input --output-base --snapshot-label --code-version --config-version --config-digest` are
    * required; `--dataset-id` (dblp), `--attempt` (1), `--reducers` (4), `--charset` (ISO-8859-1),
    * `--max-record-bytes` and `--max-split-bytes` are optional.
    */
  def main(args: Array[String]): Unit =
    val kv = args.toList
      .grouped(2)
      .map {
        case List(k, v) if k.startsWith("--") => k.drop(2) -> v
        case other                            =>
          throw new IllegalArgumentException(
            s"expected --name value pairs, got ${other.mkString(" ")}"
          )
      }
      .toMap
    def req(k: String) = kv.getOrElse(k, throw new IllegalArgumentException(s"missing --$k"))
    val spec = Spec(
      input = new Path(req("input")),
      outputBase = new Path(req("output-base")),
      datasetId = kv.getOrElse("dataset-id", "dblp"),
      snapshotLabel = req("snapshot-label"),
      codeVersion = req("code-version"),
      configVersion = req("config-version").toInt,
      configDigest = req("config-digest"),
      attempt = kv.get("attempt").fold(1)(_.toInt),
      reducers = kv.get("reducers").fold(4)(_.toInt),
      charset = kv.getOrElse("charset", "ISO-8859-1"),
      maxRecordBytes =
        kv.get("max-record-bytes").fold(DblpXmlInputFormat.DefaultMaxRecordBytes)(_.toInt),
      maxSplitBytes = kv.get("max-split-bytes").map(_.toLong)
    )
    val r = run(spec)
    println(
      s"$JobName run ${r.runId} ${if r.skipped then "already complete" else "done"}: ${r.jobDir}"
    )
    r.counters.foreach((k, v) => println(s"  $k=$v"))

  /** JSON line of a [[DblpWorkDetail]] with its envelope. */
  def detailLine(d: DblpWorkDetail): String =
    val body = StrictJson.writeJs(d).obj
    val out = ujson.Obj("recordType" -> DetailRecordType, "schemaVersion" -> DetailSchemaVersion)
    body.foreach((k, v) => out(k) = v)
    ujson.write(out)

  // Mapper ---------------------------------------------------------------------------------------

  /** Input: (byte offset, record bytes). Output: `W<US>workId` to the extraction JSON for an
    * accepted record, `R<US>rejectId` to the RejectRecord JSON for a rejected record or a dropped
    * field. Counters: INPUT_RECORDS, REJECTED_RECORDS, the reason counter, FIELD_DROPS,
    * REPEATED_AUTHORS, EDITORS_SKIPPED, per-element type counters.
    */
  final class DblpExtractMapper extends Mapper[LongWritable, Text, Text, Text]:
    private type Ctx = Mapper[LongWritable, Text, Text, Text]#Context
    private var extractor: DblpExtractor = null
    private var fileName = ""
    private val outKey = new Text
    private val outValue = new Text

    override def setup(ctx: Ctx): Unit =
      val conf = ctx.getConfiguration
      extractor =
        new DblpExtractor(RunContext.fromConf(conf), Charset.forName(conf.get(CharsetKey)))
      fileName = ctx.getInputSplit match
        case s: FileSplit => s.getPath.getName
        case _            => "input"

    private def emit(ctx: Ctx, prefix: String, id: String, json: String): Unit =
      outKey.set(prefix + id)
      outValue.set(json)
      ctx.write(outKey, outValue)

    override def map(offset: LongWritable, value: Text, ctx: Ctx): Unit =
      JobCounter.InputRecords.inc(ctx)
      val bytes = value.getBytes
      val len = value.getLength
      JobCounter.incType(
        ctx,
        extractor.elementOf(bytes, len) match { case "" => "(none)"; case e => e }
      )
      extractor.extract(bytes, len, s"$fileName@${offset.get}") match
        case ExtractOutcome.Rejected(reject, counter) =>
          JobCounter.RejectedRecords.inc(ctx)
          counter.inc(ctx)
          emit(ctx, RejectPrefix, reject.rejectId, Wire.write(reject))
        case ExtractOutcome.Accepted(extraction, fieldRejects, repeated, editors) =>
          emit(ctx, WorkPrefix, extraction.work.workId, StrictJson.write(extraction))
          fieldRejects.foreach { r =>
            JobCounter.FieldDrops.inc(ctx)
            emit(ctx, RejectPrefix, r.rejectId, Wire.write(r))
          }
          if repeated > 0 then JobCounter.RepeatedAuthors.inc(ctx, repeated)
          if editors > 0 then JobCounter.EditorsSkipped.inc(ctx, editors)

  // Reducer --------------------------------------------------------------------------------------

  /** Input: shuffle key and all its values. A `W` key holds the extractions of one work ID: one in
    * a clean snapshot; with several, the one with the greatest `mdate` (ties: smallest input
    * location) wins and each other becomes a DUPLICATE_RECORDS reject. A `R` key holds reject
    * records, written as they are. Output (named outputs, gzip text): `works/` WorkRecord,
    * `mentions/` AuthorMention, `details/` DblpWorkDetail, `rejects/` RejectRecord, one JSON per
    * line. Counters: ACCEPTED_RECORDS, REJECTED_RECORDS and DUPLICATE_RECORDS (duplicates),
    * WORKS_WRITTEN, MENTIONS_WRITTEN, DETAILS_WRITTEN, REJECTS_WRITTEN, WORKS_WITHOUT_AUTHORS.
    */
  final class DblpExtractReducer extends Reducer[Text, Text, NullWritable, Text]:
    private type Ctx = Reducer[Text, Text, NullWritable, Text]#Context
    private var mos: MultipleOutputs[NullWritable, Text] = null
    private var rejects: RejectFactory = null
    private val line = new Text

    override def setup(ctx: Ctx): Unit =
      mos = new MultipleOutputs[NullWritable, Text](ctx)
      rejects = new RejectFactory(RunContext.fromConf(ctx.getConfiguration), SourceType.Dblp)

    override def cleanup(ctx: Ctx): Unit = mos.close()

    private def write(name: String, json: String): Unit =
      line.set(json)
      mos.write(name, NullWritable.get(), line, s"$name/part")

    override def reduce(key: Text, values: java.lang.Iterable[Text], ctx: Ctx): Unit =
      val k = key.toString
      val vs = Vector.newBuilder[String]
      values.forEach(v => vs += v.toString)
      val all = vs.result().sorted
      if k.startsWith(RejectPrefix) then
        all.foreach { r =>
          write(RejectOutput, r)
          JobCounter.RejectsWritten.inc(ctx)
        }
      else
        // Winner first: latest mdate (ISO dates sort as text), then smallest input location.
        val ordered = all
          .map(StrictJson.read[DblpExtraction](_))
          .sortBy(e => (e.detail.mdate.getOrElse(""), e.inputLocation))(using
            Ordering.Tuple2(Ordering.String.reverse, Ordering.String)
          )
        val winner = ordered.head
        JobCounter.AcceptedRecords.inc(ctx)
        write(WorkOutput, Wire.write(winner.work))
        JobCounter.WorksWritten.inc(ctx)
        winner.work.authors.foreach { m =>
          write(MentionOutput, Wire.write(m))
          JobCounter.MentionsWritten.inc(ctx)
        }
        if winner.work.authors.isEmpty then JobCounter.WorksWithoutAuthors.inc(ctx)
        write(DetailOutput, detailLine(winner.detail))
        JobCounter.DetailsWritten.inc(ctx)
        ordered.tail.foreach { loser =>
          JobCounter.DuplicateRecords.inc(ctx)
          JobCounter.RejectedRecords.inc(ctx)
          val r = rejects.reject(
            RejectReason.ContractViolation,
            s"duplicate DBLP key ${loser.detail.dblpKey}; kept the record at ${winner.inputLocation}",
            loser.inputLocation,
            Some(loser.detail.dblpKey),
            None
          )
          write(RejectOutput, Wire.write(r))
          JobCounter.RejectsWritten.inc(ctx)
        }
