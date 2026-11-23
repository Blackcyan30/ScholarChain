package scholarchain.hadoop.link

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.{Mapper, Reducer}
import org.apache.hadoop.mapreduce.lib.input.FileSplit
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.wire.Wire
import scholarchain.hadoop.common.*
import scala.jdk.CollectionConverters.*

object CandidateJoinJob:
  val JobName = "J06-candidate-join"
  val Policy = "candidate-features-v1"
  def pairIndices(size: Int, max: Int): Vector[(Int, Int)] =
    if size > max then Vector.empty
    else (for i <- 0 until size; j <- i + 1 until size yield (i, j)).toVector

  def candidate(x: BlockingEntry, y: BlockingEntry, run: RunContext): MatchCandidate =
    val (a, b) = if x.subjectId < y.subjectId then (x, y) else (y, x)
    val kind = if a.subjectId == a.work.workId then CandidateKind.Work else CandidateKind.Researcher
    def author(e: BlockingEntry) = e.mention
    val aa = author(a); val bb = author(b)
    def equalPresent[T](a: Option[T], b: Option[T]): Double =
      if a.nonEmpty && a == b then 1.0 else 0.0
    val fa = aa.toVector.flatMap(_.institutionIds).toSet
    val fb = bb.toVector.flatMap(_.institutionIds).toSet
    val coA = a.coauthors.toSet
    val coB = b.coauthors.toSet
    val features = Vector(
      MatchFeature("affiliationOverlap", if fa.intersect(fb).nonEmpty then 1.0 else 0.0),
      MatchFeature("coauthorOverlap", if coA.intersect(coB).nonEmpty then 1.0 else 0.0),
      MatchFeature("nameEqual", equalPresent(aa.map(_.normalizedName), bb.map(_.normalizedName))),
      MatchFeature("sourceEqual", if a.work.source == b.work.source then 1.0 else 0.0),
      MatchFeature(
        "titleEqual",
        if a.work.normalizedTitle == b.work.normalizedTitle then 1.0 else 0.0
      ),
      MatchFeature("venueEqual", equalPresent(a.work.venueId, b.work.venueId)),
      MatchFeature("yearEqual", equalPresent(a.work.year, b.work.year))
    )
    val provenance = Provenance(
      SourceType.ScholarChain,
      Vector(a.subjectId, b.subjectId),
      None,
      run.runId,
      Some(run.policyVersion),
      None
    )
    MatchCandidate(
      StableIds.matchCandidateId(kind, a.subjectId, b.subjectId, a.blockKey, run.policyVersion),
      kind,
      a.subjectId,
      b.subjectId,
      a.work.source,
      b.work.source,
      a.work.sourceRecordId,
      b.work.sourceRecordId,
      a.blockKey,
      a.blockSource,
      features,
      provenance
    )

  def run(spec: LinkJobSupport.Spec, conf: Configuration = new Configuration()) =
    LinkJobSupport.run(
      spec,
      JobName,
      Policy,
      classOf[CandidateMapper],
      Some(classOf[CandidateReducer]),
      Vector("candidates", "oversize"),
      conf
    )
  def main(args: Array[String]): Unit = println(run(LinkJobSupport.parse(args)))

  final class CandidateMapper extends Mapper[LongWritable, Text, Text, Text]:
    private type Ctx = Mapper[LongWritable, Text, Text, Text]#Context
    private var outputs: MultipleOutputs[Text, Text] = null
    private var runContext: RunContext = null
    private var file = ""
    override def setup(ctx: Ctx): Unit =
      outputs = new MultipleOutputs[Text, Text](ctx)
      runContext = RunContext.fromConf(ctx.getConfiguration)
      file = ctx.getInputSplit match
        case s: FileSplit => s.getPath.getName
        case _            => "input"
    override def map(offset: LongWritable, input: Text, ctx: Ctx): Unit =
      JobCounter.InputRecords.inc(ctx)
      val line = input.toString
      val entry = Wire
        .read[BlockingEntry](line)
        .toOption
        .filter(BlockingKeyJob.valid)
      entry match
        case Some(e) =>
          ctx.write(new Text(e.blockKey), new Text(line))
          JobCounter.AcceptedRecords.inc(ctx)
        case None =>
          val r = LinkJobSupport.reject(
            runContext,
            s"$file@${offset.get}",
            "invalid blocking entry",
            line
          )
          outputs.write("rejects", NullWritable.get(), new Text(Wire.write(r)), "rejects/part")
          JobCounter.RejectedRecords.inc(ctx)
          JobCounter.SchemaFailureRecords.inc(ctx)
          JobCounter.RejectsWritten.inc(ctx)
    override def cleanup(ctx: Ctx): Unit = outputs.close()

  final class CandidateReducer extends Reducer[Text, Text, NullWritable, Text]:
    private type Ctx = Reducer[Text, Text, NullWritable, Text]#Context
    private var outputs: MultipleOutputs[NullWritable, Text] = null
    private var run: RunContext = null
    private var max = 0
    override def setup(ctx: Ctx): Unit =
      outputs = new MultipleOutputs(ctx)
      run = RunContext.fromConf(ctx.getConfiguration)
      max = ctx.getConfiguration.getInt("scholarchain.link.max.block.size", 100)
    override def reduce(key: Text, values: java.lang.Iterable[Text], ctx: Ctx): Unit =
      val buffer = scala.collection.mutable.ArrayBuffer.empty[String]
      var overflow = false
      def over(line: String): Unit =
        outputs.write("oversize", NullWritable.get(), new Text(line), "oversize/part")
      values.asScala.foreach { v =>
        val line = v.toString
        if overflow then over(line)
        else if buffer.size < max then buffer += line
        else
          overflow = true
          JobCounter.OversizeBlocks.inc(ctx)
          buffer.foreach(over)
          buffer.clear()
          over(line)
      }
      if !overflow then
        val entries = buffer.sorted
          .map(s => Wire.read[BlockingEntry](s).toOption.get)
          .groupBy(_.subjectId)
          .values
          .map(_.head)
          .toVector
          .sortBy(_.subjectId)
        pairIndices(entries.size, max).foreach { (i, j) =>
          val a = entries(i); val b = entries(j)
          val sameKind = (a.subjectId == a.work.workId) == (b.subjectId == b.work.workId)
          val crossSource = !a.blockKey.startsWith("fallback:") || a.work.source != b.work.source
          if sameKind && crossSource then
            val c = candidate(a, b, run)
            outputs.write(
              "candidates",
              NullWritable.get(),
              new Text(Wire.write(c)),
              "candidates/part"
            )
            ctx.getCounter("ScholarChain", "CANDIDATES_WRITTEN").increment(1)
        }
    override def cleanup(ctx: Ctx): Unit = outputs.close()
