package scholarchain.hadoop.link

import java.net.URI
import java.nio.file.{Files, Paths}
import java.nio.file.attribute.BasicFileAttributes
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{FileStatus, Path}
import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.{Job, JobContext, Mapper, Reducer}
import org.apache.hadoop.mapreduce.lib.input.{
  FileInputFormat,
  FileSplit,
  MultipleInputs,
  TextInputFormat
}
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import org.apache.hadoop.mapreduce.security.TokenCache
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*
import scholarchain.core.wire.{Wire, RecordCodec, StrictJson}
import scholarchain.core.validation.Validation
import scholarchain.hadoop.common.*
import scala.jdk.CollectionConverters.*
import StrictJson.ReadWriter

final case class SubjectIndexEntry(
    key: ExactIdentifierKey,
    assertions: Vector[ExactIdentifierKey],
    authorPosition: Option[Int] = None
) derives ReadWriter
object SubjectIndexEntry:
  given RecordCodec[SubjectIndexEntry] = RecordCodec("SubjectIndexEntry", 2, Set(1, 2))

final case class ExactPairConflict(
    left: Vector[ExactIdentifierKey],
    right: Vector[ExactIdentifierKey]
) derives ReadWriter
object ExactPairConflict:
  given RecordCodec[ExactPairConflict] = RecordCodec("ExactPairConflict", 1, Set(1))

object ExactIdentifierJoinJob:
  val JobName = "J04-exact-identifier-join"
  val SubjectStage = "J04-subject-conflicts"
  val Policy = "exact-join-v4"
  private val AuthorWorkSourcesKey = "scholarchain.link.author-work-sources"
  private val PrimaryFilesKey = "scholarchain.link.primary-files"
  private val AuthorWorkFilesKey = "scholarchain.link.author-work-files"
  private val InputInventoryVersion = "2"
  private val AuthorWorkInventoryVersion = "1"
  private val BindingPrefix = "binding:"
  private val NativeIdTypes = Set(
    (SourceType.Crossref, ExactIdType.Doi),
    (SourceType.Arxiv, ExactIdType.Arxiv),
    (SourceType.OpenAlex, ExactIdType.OpenAlexWork),
    (SourceType.SemanticScholar, ExactIdType.S2Paper)
  )

  /** Normalized work selection and its source (run ID, snapshot ID) pairs. Hadoop globs are
    * supported. Selectors must be free of Hadoop configuration variable expressions.
    */
  final case class AuthorWorks(
      inputs: Vector[Path],
      fingerprint: String,
      sourceRuns: Vector[(String, String)]
  )

  private final case class AuthorBinding(key: ExactIdentifierKey, position: Int) derives ReadWriter
  private object AuthorBinding:
    given RecordCodec[AuthorBinding] = RecordCodec("AuthorBinding", 1, Set(1))

  private def sourceBinding(runId: String, snapshotId: String): String = s"$runId@$snapshotId"

  private def qualified(path: Path, conf: Configuration): Path =
    path.getFileSystem(conf).makeQualified(path)

  private def requireStaticSelector(path: Path): Unit =
    require(
      !path.toString.contains("${"),
      "J04 input selectors cannot contain configuration variables"
    )

  private class SelectionInputFormat extends TextInputFormat:
    def files(paths: Vector[Path], conf: Configuration): Vector[Path] =
      // Hadoop expands variables when reading input selectors from its configuration.
      // Job submission sets properties after the inventory and cache checks.
      val selectors = paths.map { path =>
        requireStaticSelector(path)
        val location = qualified(path, conf)
        requireStaticSelector(location)
        location
      }
      val job = Job.getInstance(conf)
      FileInputFormat.setInputPaths(job, selectors*)
      val ignoreDirectories = !FileInputFormat.getInputDirRecursive(job) &&
        job.getConfiguration.getBoolean(
          FileInputFormat.INPUT_DIR_NONRECURSIVE_IGNORE_SUBDIRS,
          false
        )
      listStatus(job)
        .iterator()
        .asScala
        .filterNot(status => ignoreDirectories && status.isDirectory)
        .map { status =>
          require(!status.isDirectory, s"J04 input resolves to a directory: ${status.getPath}")
          qualified(status.getPath, conf)
        }
        .toVector

  abstract class InventoriedInputFormat(key: String) extends TextInputFormat:
    override protected def listStatus(job: JobContext): java.util.List[FileStatus] =
      val conf = job.getConfiguration
      val paths =
        StrictJson.read[Vector[String]](conf.getRaw(key)).map(uri => new Path(URI.create(uri)))
      paths.map { path =>
        val status = path.getFileSystem(conf).getFileStatus(path)
        require(status.isFile, s"J04 inventoried input is no longer a file: $path")
        status.setPath(path)
        status
      }.asJava

  final class PrimaryInputFormat extends InventoriedInputFormat(PrimaryFilesKey)
  final class AuthorWorksInputFormat extends InventoriedInputFormat(AuthorWorkFilesKey)

  private def configureInputs(
      primary: Vector[Path],
      mapper: Class[? <: Mapper[?, ?, ?, ?]],
      authorWorks: Vector[Path] = Vector.empty
  )(job: Job): Unit =
    val conf = job.getConfiguration
    def store(key: String, paths: Vector[Path]): Unit =
      conf.set(key, StrictJson.write(paths.map(_.toUri.toASCIIString)))
    conf.unset(FileInputFormat.INPUT_DIR)
    TokenCache.obtainTokensForNamenodes(job.getCredentials, (primary ++ authorWorks).toArray, conf)
    store(PrimaryFilesKey, primary)
    if authorWorks.isEmpty then
      job.setInputFormatClass(classOf[PrimaryInputFormat])
      job.setMapperClass(mapper)
    else
      store(AuthorWorkFilesKey, authorWorks)
      conf.unset(MultipleInputs.DIR_FORMATS)
      conf.unset(MultipleInputs.DIR_MAPPERS)
      // MultipleInputs uses these paths as routing keys. Each format lists its own inventory.
      MultipleInputs.addInputPath(
        job,
        new Path("file:/j04-primary"),
        classOf[PrimaryInputFormat],
        mapper
      )
      MultipleInputs.addInputPath(
        job,
        new Path("file:/j04-author-works"),
        classOf[AuthorWorksInputFormat],
        classOf[AuthorWorkMapper]
      )

  private def locationsFingerprint(paths: Vector[Path]): String =
    // Rejects use Path.toString, which renders file:/ and file:/// the same way.
    val locations = paths.map(_.toString).sorted
    "sha256:" + IdHash.sha256Hex(StrictJson.write(locations))

  private def fileIdentity(path: Path, conf: Configuration): AnyRef =
    val uri = path.toUri
    uri.getScheme match
      case "file" =>
        val local = Paths.get(uri.getPath)
        Option(Files.readAttributes(local, classOf[BasicFileAttributes]).fileKey())
          .getOrElse(local.toRealPath())
      // S3 URI scheme aliases address the same objects and need no additional HEAD per file.
      case "s3" | "s3a" | "s3n" => (uri.getAuthority, uri.getPath)
      case _                    => path.getFileSystem(conf).resolvePath(path).toUri.normalize()

  private def requireDisjointInputs(paths: Vector[Path], conf: Configuration): Unit =
    val seen = scala.collection.mutable.HashMap.empty[AnyRef, Path]
    paths.foreach { path =>
      seen.put(fileIdentity(path, conf), path).foreach { earlier =>
        throw new IllegalArgumentException(
          s"overlapping J04 inputs resolve to one file: $earlier and $path"
        )
      }
    }

  private def nativeRecordId(e: ExactIdentifierKey): Option[String] =
    e.provenance.sourceRecordIds match
      case Vector(native)
          if StableIds.normalizeWorkSourceId(e.provenance.sourceType, native).contains(native) =>
        Some(native)
      case _ => None

  private def workBound(e: ExactIdentifierKey): Boolean =
    nativeRecordId(e).exists(native =>
      StableIds.workId(e.provenance.sourceType, native).contains(e.subjectId)
    )

  private def mentionBound(e: ExactIdentifierKey, position: Int): Boolean =
    position >= 0 && nativeRecordId(e).exists(native =>
      StableIds.mentionId(e.provenance.sourceType, native, position) == e.subjectId
    )

  private def nativeConsistent(e: ExactIdentifierKey): Boolean =
    val p = e.provenance
    !NativeIdTypes.contains((p.sourceType, e.idType)) || p.sourceRecordIds == Vector(e.idValue)

  def classify(
      entries: Vector[ExactIdentifierKey]
  ): (Vector[ExactIdentifierKey], Vector[ExactIdentifierKey], Int) =
    val sorted = entries.sortBy(Wire.write(_))
    val unique = sorted.distinct
    val duplicates = entries.size - unique.size
    if unique.groupBy(_.idType).exists(_._2.map(_.idValue).distinct.size > 1) then
      (Vector.empty, unique, duplicates)
    else (unique, Vector.empty, duplicates)

  /** Both index and author-work selectors are inventoried before cache lookup. Only those concrete
    * files are submitted. Hadoop globs may select immutable files. Configuration variable
    * expressions in selectors are refused before listing.
    */
  def run(
      spec: LinkJobSupport.Spec,
      conf: Configuration = new Configuration(),
      authorWorks: Option[AuthorWorks] = None
  ): LinkJobSupport.Result =
    runSelected(spec, conf, authorWorks, Vector.empty)

  /** A source-specific J03 index can contribute to the same identifier join as the DBLP index. */
  private[hadoop] def runSelected(
      spec: LinkJobSupport.Spec,
      conf: Configuration,
      authorWorks: Option[AuthorWorks],
      additionalIndexes: Vector[Path],
      cleanFingerprint: LinkJobSupport.Result => Option[String] = _ => None
  ): LinkJobSupport.Result =
    val subjectConf = new Configuration(conf)
    subjectConf.unset(AuthorWorkSourcesKey)
    val input = new SelectionInputFormat
    val indexPaths = spec.input +: additionalIndexes
    lazy val indexFiles = input.files(indexPaths, subjectConf)
    lazy val indexParameters = Map(
      "indexLocationsFingerprint" -> locationsFingerprint(indexFiles),
      "inputInventoryVersion" -> InputInventoryVersion
    )
    val (subjectSpec, additional) = authorWorks match
      case None =>
        (
          spec,
          LinkJobSupport.AdditionalInputs(
            parameters = indexParameters,
            configureInput = Some(configureInputs(indexFiles, classOf[SubjectMapper])(_))
          )
        )
      case Some(selection) =>
        require(
          IdHash.TextHashPattern.matches(selection.fingerprint),
          "invalid author-work fingerprint"
        )
        val paths = indexPaths ++ selection.inputs
        require(selection.inputs.nonEmpty, "author-work inputs required")
        require(paths.distinct == paths, "overlapping J04 inputs are not allowed")
        require(
          paths.forall(p => !p.toString.exists(c => c == ',' || c == ';')),
          "index and author-work paths cannot contain commas or semicolons"
        )
        require(
          selection.sourceRuns.nonEmpty && selection.sourceRuns.forall { (run, snapshot) =>
            StableIds.isRunId(run) && StableIds.isSnapshotId(snapshot)
          },
          "valid author-work source run and snapshot IDs required"
        )
        // List each mapper's selection before LinkJobSupport checks completion markers.
        val workFiles = input.files(selection.inputs, subjectConf)
        requireDisjointInputs(indexFiles ++ workFiles, subjectConf)
        val bindings = selection.sourceRuns.map(sourceBinding).distinct.sorted
        subjectConf.setStrings(AuthorWorkSourcesKey, bindings*)
        (
          spec.copy(inputRunIds = (spec.inputRunIds ++ selection.sourceRuns.map(_._1)).distinct),
          LinkJobSupport.AdditionalInputs(
            snapshotIds = selection.sourceRuns.map(_._2),
            parameters = indexParameters ++ Map(
              "authorWorkFingerprint" -> selection.fingerprint,
              "authorWorkSources" -> bindings.mkString(","),
              "authorWorkInventoryVersion" -> AuthorWorkInventoryVersion,
              "authorWorkLocationsFingerprint" -> locationsFingerprint(workFiles)
            ),
            configureInput = Some(configureInputs(indexFiles, classOf[SubjectMapper], workFiles)(_))
          )
        )
    val first = LinkJobSupport.run(
      subjectSpec,
      SubjectStage,
      Policy,
      classOf[SubjectMapper],
      Some(classOf[SubjectReducer]),
      Vector("clean", "conflicts", "unresolved", "deferred"),
      subjectConf,
      additional
    )
    val fingerprint = cleanFingerprint(first).getOrElse(IdHash.textHash(first.runId + "/clean"))
    val clean = new Path(first.jobDir, "clean")
    val cleanFs = clean.getFileSystem(conf)
    cleanFs.mkdirs(clean)
    val cleanFiles = cleanFs
      .listStatus(clean)
      .iterator
      .filter(_.getPath.getName.startsWith("part-"))
      .map(status => cleanFs.makeQualified(status.getPath))
      .toVector
    val second = subjectSpec.copy(
      input = clean,
      inputRunIds = subjectSpec.inputRunIds :+ first.runId,
      inputFingerprint = fingerprint
    )
    LinkJobSupport.run(
      second,
      JobName,
      Policy,
      classOf[IdentifierMapper],
      Some(classOf[IdentifierReducer]),
      Vector("matches", "oversize", "conflicts", "unresolved"),
      conf,
      additional.copy(configureInput =
        Some(configureInputs(cleanFiles, classOf[IdentifierMapper])(_))
      )
    )
  def main(args: Array[String]): Unit =
    val options = JobArgs.parse(args)
    val keys = Vector(
      "author-work-input",
      "author-work-fingerprint",
      "author-work-run-ids",
      "author-work-snapshot-ids"
    )
    val authorWorks = Option.when(keys.exists(options.contains)) {
      require(keys.forall(options.contains), "all four author-work arguments are required")
      val runs = options("author-work-run-ids").split(",", -1).toVector
      val snapshots = options("author-work-snapshot-ids").split(",", -1).toVector
      require(runs.size == snapshots.size, "author-work run and snapshot counts must match")
      AuthorWorks(
        options("author-work-input").split(",", -1).toVector.map(new Path(_)),
        options("author-work-fingerprint"),
        runs.zip(snapshots)
      )
    }
    println(run(LinkJobSupport.parse(args), authorWorks = authorWorks))

  abstract class InputMapper extends Mapper[LongWritable, Text, Text, Text]:
    protected type Ctx = Mapper[LongWritable, Text, Text, Text]#Context
    protected var outputs: MultipleOutputs[Text, Text] = null
    private var context: RunContext = null
    private var file = ""
    protected def process(line: String, ctx: Ctx): Either[String, Unit]
    override def setup(ctx: Ctx): Unit =
      outputs = new MultipleOutputs[Text, Text](ctx)
      context = RunContext.fromConf(ctx.getConfiguration)
      val path = ctx.getInputSplit match
        case s: FileSplit => s.getPath
        // MultipleInputs wraps a FileSplit and delegates to its path:start+length rendering.
        case split => new Path(split.toString.replaceFirst(":[0-9]+\\+[0-9]+$", ""))
      file = qualified(path, ctx.getConfiguration).toString
    override def map(offset: LongWritable, input: Text, ctx: Ctx): Unit =
      JobCounter.InputRecords.inc(ctx)
      val line = input.toString
      process(line, ctx) match
        case Right(_)     => JobCounter.AcceptedRecords.inc(ctx)
        case Left(detail) =>
          val r =
            LinkJobSupport.reject(context, s"$file@${offset.get}", detail, line)
          outputs.write("rejects", NullWritable.get(), new Text(Wire.write(r)), "rejects/part")
          JobCounter.RejectedRecords.inc(ctx)
          JobCounter.SchemaFailureRecords.inc(ctx)
          JobCounter.RejectsWritten.inc(ctx)
    override def cleanup(ctx: Ctx): Unit = outputs.close()

  final class SubjectMapper extends InputMapper:
    private var verifyAuthors = false
    override def setup(ctx: Ctx): Unit =
      super.setup(ctx)
      verifyAuthors = ctx.getConfiguration.get(AuthorWorkSourcesKey) != null
    protected def process(line: String, ctx: Ctx): Either[String, Unit] =
      Wire.readValidated[ExactIdentifierKey](line).left.map(_.message).map { e =>
        if e.idType.subjectIsWork || verifyAuthors then
          ctx.write(new Text(e.subjectId), new Text(line))
        else
          outputs.write("deferred", NullWritable.get(), new Text(line), "deferred/part")
          ctx.getCounter("ScholarChain", "DEFERRED_MENTION_ASSERTIONS").increment(1)
      }

  final class AuthorWorkMapper extends InputMapper:
    private var sourceRuns = Set.empty[String]
    override def setup(ctx: Ctx): Unit =
      super.setup(ctx)
      sourceRuns = ctx.getConfiguration.getTrimmedStrings(AuthorWorkSourcesKey).toSet
    protected def process(line: String, ctx: Ctx): Either[String, Unit] =
      Wire.readValidated[WorkRecord](line).left.map(_.message).flatMap { w =>
        val provenance = w.provenance
        val workBound = provenance.sourceRecordIds == Vector(w.sourceRecordId) &&
          provenance.snapshotId
            .exists(s => sourceRuns.contains(sourceBinding(provenance.runId, s))) &&
          StableIds.workId(w.source, w.sourceRecordId).contains(w.workId)
        val authorsBound = w.authors.forall(a =>
          a.provenance == provenance &&
            a.mentionId == StableIds.mentionId(w.source, w.sourceRecordId, a.position)
        )
        if !workBound || !authorsBound then Left("author work has inconsistent native provenance")
        else
          val positions = w.authors.map(a => a.mentionId -> a.position).toMap
          ExactIdentifierIndexJob.extract(w).filterNot(_.idType.subjectIsWork).foreach { key =>
            val binding = AuthorBinding(key, positions(key.subjectId))
            ctx.write(new Text(key.subjectId), new Text(BindingPrefix + Wire.write(binding)))
            ctx.getCounter("ScholarChain", "AUTHOR_WORK_BINDINGS").increment(1)
          }
          Right(())
      }

  final class IdentifierMapper extends InputMapper:
    protected def process(line: String, ctx: Ctx): Either[String, Unit] =
      Wire.read[SubjectIndexEntry](line).left.map(_.message).flatMap { e =>
        val work = e.key.idType.subjectIsWork
        val consistent = e.assertions.contains(e.key) && e.assertions.forall(a =>
          a.idType.subjectIsWork == work && a.subjectId == e.key.subjectId &&
            Validation.validate(a).isRight &&
            (if work then e.authorPosition.isEmpty && workBound(a) && nativeConsistent(a)
             else e.authorPosition.exists(mentionBound(a, _)))
        )
        if !consistent || classify(e.assertions)._2.nonEmpty then
          Left("invalid subject index entry")
        else
          ctx.write(
            new Text(e.key.idType.wire + "\u001f" + e.key.idValue),
            new Text(line)
          )
          Right(())
      }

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
    protected def writeOversize(line: String): Unit = write(oversizeOutput, line)
    override def reduce(key: Text, values: java.lang.Iterable[Text], ctx: Ctx): Unit =
      val buf = scala.collection.mutable.ArrayBuffer.empty[String]
      var overflow = false
      values.asScala.foreach { v =>
        val line = v.toString
        if overflow then writeOversize(line)
        else if buf.size < max then buf += line
        else
          overflow = true
          JobCounter.OversizeBlocks.inc(ctx)
          buf.foreach(writeOversize)
          buf.clear()
          writeOversize(line)
      }
      if !overflow then process(buf.toVector, ctx)
    override def cleanup(ctx: Ctx): Unit = outputs.close()

  final class SubjectReducer extends BoundedReducer:
    def oversizeOutput = "conflicts"
    override protected def writeOversize(line: String): Unit =
      if !line.startsWith(BindingPrefix) then super.writeOversize(line)
    def process(lines: Vector[String], ctx: Ctx): Unit =
      val (bindingLines, assertionLines) = lines.partition(_.startsWith(BindingPrefix))
      val authorPositions = bindingLines
        .map(s => Wire.read[AuthorBinding](s.stripPrefix(BindingPrefix)).toOption.get)
        .groupMap(_.key)(_.position)
        .collect { case (key, positions) if positions.distinct.size == 1 => key -> positions.head }
      val assertions =
        assertionLines.map(line => (Wire.read[ExactIdentifierKey](line).toOption.get, line))
      val (verified, deferred) = assertions.partition { (e, _) =>
        e.idType.subjectIsWork || authorPositions.contains(e)
      }
      deferred.foreach((_, line) => write("deferred", line))
      ctx.getCounter("ScholarChain", "DEFERRED_MENTION_ASSERTIONS").increment(deferred.size.toLong)
      val entries = verified.map(_._1)
      ctx
        .getCounter("ScholarChain", "VERIFIED_MENTION_ASSERTIONS")
        .increment(entries.count(e => !e.idType.subjectIsWork).toLong)
      if !entries.forall(e => !e.idType.subjectIsWork || workBound(e)) then
        entries.foreach(e => write("unresolved", Wire.write(e)))
        ctx.getCounter("ScholarChain", "UNRESOLVED_ASSERTIONS").increment(entries.size)
      else
        val (clean, conflicts, duplicates) = classify(entries)
        JobCounter.DuplicateRecords.inc(ctx, duplicates.toLong)
        if conflicts.nonEmpty then JobCounter.ConflictRecords.inc(ctx, conflicts.size.toLong)
        conflicts.foreach(e => write("conflicts", Wire.write(e)))
        if conflicts.isEmpty then
          if clean.forall(nativeConsistent) then
            clean.foreach(e =>
              write("clean", Wire.write(SubjectIndexEntry(e, clean, authorPositions.get(e))))
            )
            ctx.getCounter("ScholarChain", "CLEAN_ASSERTIONS_WRITTEN").increment(clean.size.toLong)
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
