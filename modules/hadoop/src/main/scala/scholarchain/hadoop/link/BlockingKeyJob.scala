package scholarchain.hadoop.link

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.Mapper
import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, FileSplit, TextInputFormat}
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import scholarchain.core.ids.IdHash
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.wire.{RecordCodec, StrictJson, Wire, WireError}
import scholarchain.hadoop.common.*
import StrictJson.ReadWriter

final case class BlockingEntry(
    blockKey: String,
    blockSource: BlockSource,
    subjectId: String,
    work: WorkRecord,
    mention: Option[AuthorMention],
    coauthors: Vector[String]
) derives ReadWriter
object BlockingEntry:
  given RecordCodec[BlockingEntry] = RecordCodec("BlockingEntry", 1, Set(1))

object BlockingKeyJob:
  val JobName = "J05-blocking-key"
  val Policy = "blocking-v2"
  val MaxCoauthors = 8
  val FallbackBuckets = 8
  private val WorkSources = Vector(
    SourceType.Dblp,
    SourceType.OpenAlex,
    SourceType.Crossref,
    SourceType.Arxiv,
    SourceType.SemanticScholar
  ).sortBy(_.wire)
  private def key(source: BlockSource, terms: Seq[String]): String =
    source.wire + ":" + IdHash.digest("scholarchain/block/v1", terms)

  def titleKeys(
      title: String,
      year: Option[Int],
      venue: Option[String]
  ): Vector[(BlockSource, String)] =
    val tokens = title.split("\\s+").filter(_.nonEmpty).distinct.sorted
    val primary =
      tokens.take(2).map(t => BlockSource.TitleToken -> key(BlockSource.TitleToken, Seq(t)))
    val fallback = year.toVector.map(y =>
      BlockSource.TitleYear ->
        key(BlockSource.TitleYear, Seq(title, y.toString))
    )
    val venues = for y <- year.toVector; v <- venue.toVector
    yield BlockSource.VenueYear -> key(BlockSource.VenueYear, Seq(v, y.toString))
    (primary.toVector ++ fallback ++ venues).distinct

  private def authorKeys(
      a: AuthorMention,
      coauthors: Vector[String],
      source: SourceType
  ): Vector[(BlockSource, String)] =
    val parts = a.normalizedName.split("\\s+").filter(_.nonEmpty)
    val names = Vector(BlockSource.NameFull -> key(BlockSource.NameFull, Seq(a.normalizedName))) ++
      Option
        .when(parts.length >= 2)(
          BlockSource.NameInitial ->
            key(BlockSource.NameInitial, Seq(parts.last, parts.head.take(1)))
        )
        .toVector
    val context = coauthors.map(n =>
      BlockSource.CoauthorContext ->
        key(BlockSource.CoauthorContext, Seq(a.normalizedName, n))
    )
    val affiliations = a.institutionIds.map(i =>
      BlockSource.Affiliation ->
        key(BlockSource.Affiliation, Seq(a.normalizedName, i))
    )
    val fallback = if parts.length < 2 then Vector.empty
    else
      val ownBucket = java.lang.Long
        .parseLong(IdHash.digest("scholarchain/fallback-bucket/v1", Seq(a.mentionId)).take(8), 16)
        .toInt & (FallbackBuckets - 1)
      (for other <- WorkSources if other != source; otherBucket <- 0 until FallbackBuckets yield
        val sources = Vector(source.wire, other.wire).sorted
        val (first, second) = if sources.head == source.wire then (ownBucket, otherBucket)
        else (otherBucket, ownBucket)
        val k = key(
          BlockSource.NameInitial,
          Seq(
            parts.last,
            parts.head.take(1),
            sources.head,
            sources.last,
            first.toString,
            second.toString
          )
        )
        BlockSource.NameInitial -> ("fallback:" + k)
      ).toVector
    (names ++ context ++ affiliations ++ fallback).distinct

  def valid(e: BlockingEntry): Boolean =
    Validation.validate(e.work).isRight && e.work.authors.isEmpty &&
      e.coauthors == e.coauthors.distinct.sorted && e.coauthors.size <= MaxCoauthors &&
      (e.mention match
        case None =>
          e.subjectId == e.work.workId && e.coauthors.isEmpty &&
          titleKeys(e.work.normalizedTitle, e.work.year, e.work.venueId)
            .contains((e.blockSource, e.blockKey))
        case Some(a) =>
          Validation.validate(a).isRight && a.workId == e.work.workId &&
          a.mentionId == e.subjectId && authorKeys(a, e.coauthors, e.work.source).contains(
            (e.blockSource, e.blockKey)
          ))

  def entries(w: WorkRecord): Vector[BlockingEntry] =
    val compact = w.copy(authors = Vector.empty)
    val allNames = w.authors.map(_.normalizedName).distinct.sorted
    val works = titleKeys(w.normalizedTitle, w.year, w.venueId).map { (source, k) =>
      BlockingEntry(k, source, w.workId, compact, None, Vector.empty)
    }
    val authors = w.authors.flatMap { a =>
      val coauthors = allNames.iterator.filterNot(_ == a.normalizedName).take(MaxCoauthors).toVector
      authorKeys(a, coauthors, w.source).map((s, k) =>
        BlockingEntry(k, s, a.mentionId, compact, Some(a), coauthors)
      )
    }
    (works ++ authors).distinct

  def run(spec: LinkJobSupport.Spec, conf: Configuration = new Configuration()) =
    LinkJobSupport.run(spec, JobName, Policy, classOf[BlockMapper], None, Vector("blocks"), conf)

  private[hadoop] def runSelected(
      spec: LinkJobSupport.Spec,
      conf: Configuration,
      additionalWorks: Vector[Path],
      snapshotIds: Vector[String]
  ): LinkJobSupport.Result =
    LinkJobSupport.run(
      spec,
      JobName,
      Policy,
      classOf[BlockMapper],
      None,
      Vector("blocks"),
      conf,
      LinkJobSupport.AdditionalInputs(
        snapshotIds,
        configureInput = Some(job =>
          FileInputFormat.setInputPaths(job, (spec.input +: additionalWorks)*)
          job.setInputFormatClass(classOf[TextInputFormat])
          job.setMapperClass(classOf[BlockMapper])
        )
      )
    )
  def main(args: Array[String]): Unit = println(run(LinkJobSupport.parse(args)))

  final class BlockMapper extends Mapper[LongWritable, Text, NullWritable, Text]:
    private type Ctx = Mapper[LongWritable, Text, NullWritable, Text]#Context
    private var outputs: MultipleOutputs[NullWritable, Text] = null
    private var runContext: RunContext = null
    private var file = ""
    override def setup(ctx: Ctx): Unit =
      outputs = new MultipleOutputs(ctx)
      runContext = RunContext.fromConf(ctx.getConfiguration)
      file = ctx.getInputSplit match
        case s: FileSplit => s.getPath.getName
        case _            => "input"
    override def map(offset: LongWritable, input: Text, ctx: Ctx): Unit =
      JobCounter.InputRecords.inc(ctx)
      Wire.readValidated[WorkRecord](input.toString) match
        case Right(w) =>
          entries(w).foreach { entry =>
            outputs.write("blocks", NullWritable.get(), new Text(Wire.write(entry)), "blocks/part")
            ctx.getCounter("ScholarChain", "BLOCK_ENTRIES_WRITTEN").increment(1)
          }
          JobCounter.AcceptedRecords.inc(ctx)
        case Left(err) =>
          val reason = err match
            case _: WireError.MalformedJson =>
              JobCounter.MalformedRecords.inc(ctx); RejectReason.MalformedRecord
            case _ =>
              JobCounter.SchemaFailureRecords.inc(ctx); RejectReason.ContractViolation
          val r =
            LinkJobSupport.reject(
              runContext,
              s"$file@${offset.get}",
              err.message,
              input.toString,
              reason
            )
          outputs.write("rejects", NullWritable.get(), new Text(Wire.write(r)), "rejects/part")
          JobCounter.RejectedRecords.inc(ctx)
          JobCounter.RejectsWritten.inc(ctx)
    override def cleanup(ctx: Ctx): Unit = outputs.close()
