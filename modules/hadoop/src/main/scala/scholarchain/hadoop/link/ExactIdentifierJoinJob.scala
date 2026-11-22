package scholarchain.hadoop.link

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.{Mapper, Reducer}
import org.apache.hadoop.mapreduce.lib.input.FileSplit
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*
import scholarchain.core.wire.{Wire, RecordCodec, StrictJson}
import scholarchain.core.validation.Validation
import scholarchain.hadoop.common.*
import scala.jdk.CollectionConverters.*
import StrictJson.ReadWriter

final case class SubjectIndexEntry(key: ExactIdentifierKey, assertions: Vector[ExactIdentifierKey])
    derives ReadWriter
object SubjectIndexEntry:
  given RecordCodec[SubjectIndexEntry] = RecordCodec("SubjectIndexEntry", 1, Set(1))

final case class ExactPairConflict(
    left: Vector[ExactIdentifierKey],
    right: Vector[ExactIdentifierKey]
) derives ReadWriter
object ExactPairConflict:
  given RecordCodec[ExactPairConflict] = RecordCodec("ExactPairConflict", 1, Set(1))

object ExactIdentifierJoinJob:
  val JobName = "J04-exact-identifier-join"
  val SubjectStage = "J04-subject-conflicts"
  val Policy = "exact-join-v3"

  def classify(
      entries: Vector[ExactIdentifierKey]
  ): (Vector[ExactIdentifierKey], Vector[ExactIdentifierKey], Int) =
    val sorted = entries.sortBy(Wire.write(_))
    val unique = sorted.distinct
    val duplicates = entries.size - unique.size
    if unique.groupBy(_.idType).exists(_._2.map(_.idValue).distinct.size > 1) then
      (Vector.empty, unique, duplicates)
    else (unique, Vector.empty, duplicates)

  def run(
      spec: LinkJobSupport.Spec,
      conf: Configuration = new Configuration()
  ): LinkJobSupport.Result =
    val first = LinkJobSupport.run(
      spec,
      SubjectStage,
      Policy,
      classOf[SubjectMapper],
      Some(classOf[SubjectReducer]),
      Vector("clean", "conflicts", "unresolved", "deferred"),
      conf
    )
    val clean = new Path(first.jobDir, "clean")
    clean.getFileSystem(conf).mkdirs(clean)
    val second = spec.copy(
      input = clean,
      inputRunIds = spec.inputRunIds :+ first.runId,
      inputFingerprint = IdHash.textHash(first.runId + "/clean")
    )
    LinkJobSupport.run(
      second,
      JobName,
      Policy,
      classOf[IdentifierMapper],
      Some(classOf[IdentifierReducer]),
      Vector("matches", "oversize", "conflicts", "unresolved"),
      conf
    )
  def main(args: Array[String]): Unit = println(run(LinkJobSupport.parse(args)))

  abstract class BaseMapper extends Mapper[LongWritable, Text, Text, Text]:
    private type Ctx = Mapper[LongWritable, Text, Text, Text]#Context
    private var outputs: MultipleOutputs[Text, Text] = null
    private var context: RunContext = null
    private var file = ""
    def group(e: ExactIdentifierKey): String
    override def setup(ctx: Ctx): Unit =
      outputs = new MultipleOutputs[Text, Text](ctx)
      context = RunContext.fromConf(ctx.getConfiguration)
      file = ctx.getInputSplit match
        case s: FileSplit => s.getPath.getName
        case _            => "input"
    override def map(offset: LongWritable, input: Text, ctx: Ctx): Unit =
      JobCounter.InputRecords.inc(ctx)
      Wire.readValidated[ExactIdentifierKey](input.toString) match
        case Right(e) =>
          if !e.idType.subjectIsWork then
            outputs.write("deferred", NullWritable.get(), new Text(input.toString), "deferred/part")
            ctx.getCounter("ScholarChain", "DEFERRED_MENTION_ASSERTIONS").increment(1)
          else ctx.write(new Text(group(e)), new Text(input.toString))
          JobCounter.AcceptedRecords.inc(ctx)
        case Left(err) =>
          val r =
            LinkJobSupport.reject(context, s"$file@${offset.get}", err.message, input.toString)
          outputs.write("rejects", NullWritable.get(), new Text(Wire.write(r)), "rejects/part")
          JobCounter.RejectedRecords.inc(ctx)
          JobCounter.SchemaFailureRecords.inc(ctx)
          JobCounter.RejectsWritten.inc(ctx)
    override def cleanup(ctx: Ctx): Unit = outputs.close()

  final class SubjectMapper extends BaseMapper:
    def group(e: ExactIdentifierKey): String = e.subjectId

  final class IdentifierMapper extends Mapper[LongWritable, Text, Text, Text]:
    private type Ctx = Mapper[LongWritable, Text, Text, Text]#Context
    private var outputs: MultipleOutputs[Text, Text] = null
    private var context: RunContext = null
    private var file = ""
    override def setup(ctx: Ctx): Unit =
      outputs = new MultipleOutputs[Text, Text](ctx)
      context = RunContext.fromConf(ctx.getConfiguration)
      file = ctx.getInputSplit match
        case s: FileSplit => s.getPath.getName
        case _            => "input"
    override def map(offset: LongWritable, value: Text, ctx: Ctx): Unit =
      JobCounter.InputRecords.inc(ctx)
      val parsed = Wire
        .read[SubjectIndexEntry](value.toString)
        .toOption
        .filter(e =>
          e.key.idType.subjectIsWork && e.assertions.nonEmpty && e.assertions.contains(e.key) &&
            e.assertions
              .forall(a =>
                a.idType.subjectIsWork && a.subjectId == e.key.subjectId &&
                  Validation.validate(a).isRight
              ) &&
            classify(e.assertions)._2.isEmpty
        )
      parsed match
        case Some(e) =>
          ctx.write(
            new Text(e.key.idType.wire + "\u001f" + e.key.idValue),
            new Text(value.toString)
          )
          JobCounter.AcceptedRecords.inc(ctx)
        case None =>
          val r = LinkJobSupport.reject(
            context,
            s"$file@${offset.get}",
            "invalid subject index entry",
            value.toString
          )
          outputs.write("rejects", NullWritable.get(), new Text(Wire.write(r)), "rejects/part")
          JobCounter.RejectedRecords.inc(ctx)
          JobCounter.SchemaFailureRecords.inc(ctx)
          JobCounter.RejectsWritten.inc(ctx)
    override def cleanup(ctx: Ctx): Unit = outputs.close()

  abstract class BoundedReducer extends Reducer[Text, Text, NullWritable, Text]:
    protected type Ctx = Reducer[Text, Text, NullWritable, Text]#Context
    protected var outputs: MultipleOutputs[NullWritable, Text] = null
    protected var runContext: RunContext = null
    private var max = 0
    def oversizeOutput: String
    def process(entries: Vector[String], ctx: Ctx): Unit
    override def setup(ctx: Ctx): Unit =
      outputs = new MultipleOutputs(ctx)
      runContext = RunContext.fromConf(ctx.getConfiguration)
      max = ctx.getConfiguration.getInt("scholarchain.link.max.block.size", 100)
    def write(name: String, line: String): Unit =
      outputs.write(name, NullWritable.get(), new Text(line), s"$name/part")
    override def reduce(key: Text, values: java.lang.Iterable[Text], ctx: Ctx): Unit =
      val buf = scala.collection.mutable.ArrayBuffer.empty[String]
      var overflow = false
      values.asScala.foreach { v =>
        val line = v.toString
        if overflow then write(oversizeOutput, line)
        else if buf.size < max then buf += line
        else
          overflow = true
          JobCounter.OversizeBlocks.inc(ctx)
          buf.foreach(write(oversizeOutput, _))
          buf.clear()
          write(oversizeOutput, line)
      }
      if !overflow then process(buf.toVector, ctx)
    override def cleanup(ctx: Ctx): Unit = outputs.close()

  final class SubjectReducer extends BoundedReducer:
    def oversizeOutput = "conflicts"
    def process(lines: Vector[String], ctx: Ctx): Unit =
      val entries = lines.map(s => Wire.read[ExactIdentifierKey](s).toOption.get)
      def bound(e: ExactIdentifierKey): Boolean =
        val p = e.provenance
        p.sourceRecordIds match
          case Vector(native) =>
            StableIds.normalizeWorkSourceId(p.sourceType, native).contains(native) &&
            (!e.idType.subjectIsWork || StableIds
              .workId(p.sourceType, native)
              .contains(e.subjectId))
          case _ => false
      def nativeConsistent(e: ExactIdentifierKey): Boolean =
        val p = e.provenance
        p.sourceRecordIds match
          case Vector(native) =>
            (!(Set(
              (SourceType.Crossref, ExactIdType.Doi),
              (SourceType.Arxiv, ExactIdType.Arxiv),
              (SourceType.OpenAlex, ExactIdType.OpenAlexWork),
              (SourceType.SemanticScholar, ExactIdType.S2Paper)
            ).contains((p.sourceType, e.idType))) || e.idValue == native)
          case _ => false
      if !entries.forall(bound) then
        entries.foreach(e => write("unresolved", Wire.write(e)))
        ctx.getCounter("ScholarChain", "UNRESOLVED_ASSERTIONS").increment(entries.size)
      else
        val (clean, conflicts, duplicates) = classify(entries)
        JobCounter.DuplicateRecords.inc(ctx, duplicates.toLong)
        if conflicts.nonEmpty then JobCounter.ConflictRecords.inc(ctx, conflicts.size.toLong)
        conflicts.foreach(e => write("conflicts", Wire.write(e)))
        if conflicts.isEmpty then
          if clean.forall(nativeConsistent) then
            clean.foreach(e => write("clean", Wire.write(SubjectIndexEntry(e, clean))))
          else
            clean.foreach(e => write("unresolved", Wire.write(e)))
            ctx.getCounter("ScholarChain", "UNRESOLVED_ASSERTIONS").increment(clean.size)

  final class IdentifierReducer extends BoundedReducer:
    def oversizeOutput = "oversize"
    def process(lines: Vector[String], ctx: Ctx): Unit =
      val entries = lines.map(s => Wire.read[SubjectIndexEntry](s).toOption.get)
      val unique = entries
        .sortBy(Wire.write(_))
        .groupBy(_.key.subjectId)
        .values
        .map(_.head)
        .toVector
        .sortBy(_.key.subjectId)
      JobCounter.DuplicateRecords.inc(ctx, entries.size.toLong - unique.size)
      for i <- unique.indices; j <- i + 1 until unique.size do
        val left = unique(i); val right = unique(j)
        val a = left.key; val b = right.key
        val disagree = left.assertions.exists(x =>
          right.assertions.exists(y => x.idType == y.idType && x.idValue != y.idValue)
        )
        if disagree then
          write("conflicts", Wire.write(ExactPairConflict(left.assertions, right.assertions)))
          JobCounter.ConflictRecords.inc(ctx)
        else emitMatch(a, b, ctx)

    private def emitMatch(a: ExactIdentifierKey, b: ExactIdentifierKey, ctx: Ctx): Unit =
      val kind = if a.idType.subjectIsWork then CandidateKind.Work else CandidateKind.Researcher
      val block = "exact:" + a.idType.wire + ":" + a.idValue
      val provenance = Provenance(
        SourceType.ScholarChain,
        Vector(a.subjectId, b.subjectId),
        None,
        runContext.runId,
        Some(runContext.policyVersion),
        None
      )
      val c = MatchCandidate(
        StableIds
          .matchCandidateId(kind, a.subjectId, b.subjectId, block, runContext.policyVersion),
        kind,
        a.subjectId,
        b.subjectId,
        a.provenance.sourceType,
        b.provenance.sourceType,
        a.provenance.sourceRecordIds.head,
        b.provenance.sourceRecordIds.head,
        block,
        BlockSource.ExactIdentifier,
        Vector(MatchFeature("exactIdentifier", 1.0)),
        provenance
      )
      write("matches", Wire.write(c))
      ctx.getCounter("ScholarChain", "EXACT_MATCHES_WRITTEN").increment(1)
