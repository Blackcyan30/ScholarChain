package scholarchain.hadoop.graphoutput

import java.nio.file.{Files, Paths}
import java.util.concurrent.TimeUnit.NANOSECONDS
import scala.jdk.CollectionConverters.*
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.compress.CompressionCodecFactory
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.{RejectRecord, RunManifest}
import scholarchain.core.wire.Wire
import scholarchain.hadoop.common.{JobArgs, JobSupport, LocalOutputReceipt}
import scholarchain.hadoop.dblp.DblpExtractJob
import scholarchain.hadoop.link.{
  BlockingKeyJob,
  CandidateJoinJob,
  ExactIdentifierIndexJob,
  ExactIdentifierJoinJob,
  LinkJobSupport
}
import scholarchain.hadoop.source.SourceNormalizeJob
import scholarchain.hadoop.team.{CoauthorPairExpansionJob, PublicationTeamJob}

/** Sample-scale orchestration of the same Hadoop jobs used with distributed input. */
object LocalBoundedPipeline:
  import LocalInputInventory.{Selection, select}

  private val code = "local-v2"
  private val dataset = "dblp"
  private val sourceOptions = Vector(
    ("openalex-works", "openalex", "work"),
    ("openalex-authors", "openalex", "author"),
    ("crossref-works", "crossref", "work"),
    ("orcid-profiles", "orcid", "author")
  )
  private val sourceExportPartitions =
    Vector("works", "mentions", "metadata", "affiliations", "institutions", "topics")
      .map(name => name -> SourceNormalizeJob.outputCounterName(name))

  final case class SourceInput(path: Path, source: String, mode: String, snapshotLabel: String):
    def snapshotId: String = LocalBoundedPipeline.snapshotId(source, snapshotLabel)

  final case class Stage(
      name: String,
      dir: Path,
      manifest: RunManifest,
      counters: Vector[(String, Long)],
      skipped: Boolean,
      reducers: Int,
      elapsedMs: Long
  ):
    def count(counter: String): Long = counters.toMap.getOrElse(counter, 0L)

  final case class Result(stages: Vector[Stage]):
    def jobs: Vector[(String, Path, Vector[(String, Long)])] =
      stages.map(s => (s.name, s.dir, s.counters))

  private def snapshotId(source: String, label: String): String =
    StableIds
      .snapshotId(source, label)
      .fold(e => throw new IllegalArgumentException(e.message), identity)

  def fingerprint(paths: Vector[Path], locatedFrom: Int = Int.MaxValue): String =
    LocalInputInventory.fingerprint(paths.map(select), locatedFrom)

  private def timed[A](operation: => A): (A, Long) =
    val started = System.nanoTime()
    (operation, NANOSECONDS.toMillis(System.nanoTime() - started))

  private def readStage(
      name: String,
      dir: Path,
      skipped: Boolean,
      reducers: Int,
      elapsedMs: Long
  ): Stage =
    def read(file: String): String =
      Files.readString(LocalInputInventory.checkedPath(new Path(dir, file)))
    val manifest = Wire
      .readValidated[RunManifest](read(JobSupport.ManifestFile))
      .fold(error => throw new IllegalStateException(error.message), identity)
    if manifest.jobName != dir.getName ||
      dir.getParent.getName != s"run_id=${manifest.runId.stripPrefix("run:")}"
    then throw new IllegalStateException(s"run manifest does not match $dir")
    val counters = ujson
      .read(read(JobSupport.CountersFile))
      .obj
      .iterator
      .map { (key, value) =>
        val number = value.num
        require(number >= 0 && number == number.toLong.toDouble, s"invalid counter $key in $dir")
        key -> number.toLong
      }
      .toVector
      .sorted
    Stage(name, dir, manifest, counters, skipped, reducers, elapsedMs)

  private def checkedOutput(
      stage: Stage,
      name: String,
      counter: String,
      conf: Configuration
  ): Unit =
    val path = new Path(stage.dir, name)
    val local = LocalInputInventory.checkedPath(path)
    val expected = stage.count(counter)
    if !Files.exists(local) then
      if stage.skipped || expected != 0 then
        throw new IllegalStateException(s"missing $path: $counter=$expected")
      Files.createDirectories(local)
    if !Files.isDirectory(local) then
      throw new IllegalStateException(s"expected output directory: $path")
    val inventory = select(path)
    val actual = countRows(inventory, conf)(_ => ())
    if actual != expected then
      throw new IllegalStateException(s"incomplete $path: $counter=$expected, lines=$actual")

  private def countRows(selection: Selection, conf: Configuration)(check: String => Unit): Long =
    val fs = selection.path.getFileSystem(conf)
    val factory = new CompressionCodecFactory(conf)
    selection.files.iterator.map { file =>
      if !file.getFileName.toString.matches("part-[mr]-[0-9]+\\.gz") then
        throw new IllegalStateException(s"unexpected visible output: $file")
      val part = new Path(file.toUri)
      val raw = fs.open(part)
      try
        val decoded = factory.getCodec(part).createInputStream(raw)
        val reader = scala.io.Source.fromInputStream(decoded, "UTF-8")
        try
          reader.getLines().foldLeft(0L) { (count, line) =>
            check(line)
            count + 1
          }
        finally reader.close()
      finally raw.close()
    }.sum

  private def verifyExport(stage: Stage, conf: Configuration): Unit =
    val counters = stage.counters.toMap
    def persisted(name: String): Long = counters.getOrElse(
      name,
      throw new IllegalStateException(s"missing J09 counter $name in ${stage.dir}")
    )
    val counts = GraphCandidateExportJob.outputs.map { name =>
      val path = new Path(stage.dir, name)
      if !Files.isDirectory(LocalInputInventory.checkedPath(path)) then
        throw new IllegalStateException(s"missing J09 output directory $path")
      val count = countRows(select(path), conf) { line =>
        val valid = if name == "rejects" then
          Wire.readValidated[RejectRecord](line).exists { reject =>
            reject.stage == stage.manifest.jobName && reject.provenance.runId == stage.manifest.runId
          }
        else GraphCandidateExportJob.classify(line).exists(_._1 == name)
        if !valid then throw new IllegalStateException(s"invalid J09 row in $path")
      }
      name -> count
    }.toMap
    val input = persisted("INPUT_RECORDS")
    val accepted = persisted("ACCEPTED_RECORDS")
    val rejected = persisted("REJECTED_RECORDS")
    val fieldDrops = persisted("FIELD_DROPS")
    val rejectsWritten = persisted("REJECTS_WRITTEN")
    val actualRejects = counts("rejects")
    val actualAccepted = counts.values.sum - actualRejects
    if input != accepted + rejected || rejectsWritten != rejected + fieldDrops ||
      actualAccepted != accepted || actualRejects != rejectsWritten
    then
      throw new IllegalStateException(
        s"incomplete J09 ${stage.dir}: accepted=$actualAccepted/$accepted, " +
          s"rejects=$actualRejects/$rejectsWritten, input=$input, rejected=$rejected, " +
          s"fieldDrops=$fieldDrops, partitions=${counts.toVector.sorted.mkString(",")}"
      )

  def run(
      input: Path,
      output: Path,
      base: Configuration,
      extra: Vector[Path] = Vector.empty,
      extraSnapshotIds: Vector[String] = Vector.empty,
      sources: Vector[SourceInput] = Vector.empty,
      snapshotLabel: String = "sample"
  ): Result =
    require(
      extra.isEmpty == extraSnapshotIds.isEmpty && extraSnapshotIds.forall(StableIds.isSnapshotId),
      "extra inputs require valid extra snapshot IDs"
    )
    val dbSnapshot = snapshotId(dataset, snapshotLabel)
    val sourceKinds = sources.map(s => (s.source, s.mode))
    require(
      sourceKinds.distinct == sourceKinds && sourceKinds.forall { (source, mode) =>
        sourceOptions.exists((_, allowedSource, allowedMode) =>
          (allowedSource, allowedMode) == (source, mode)
        )
      },
      "expected distinct supported source and mode pairs"
    )

    val dbInput = select(input)
    val sourceInputs = sources.map(s => (s, s.snapshotId, select(s.path)))
    val extraInputs = extra.map(select)
    val rawSelections = Vector(dbInput) ++ sourceInputs.map(_._3) ++ extraInputs
    LocalInputInventory.requireDisjoint(rawSelections)
    val outputBase = LocalInputInventory.checkedPath(output)
    require(
      !rawSelections.exists(s => outputBase.startsWith(s.root)),
      "output base overlaps a local input"
    )

    LocalOutputReceipt.withOutputLock(outputBase) {
      runStages(
        dbInput,
        output,
        base,
        extraInputs,
        extraSnapshotIds,
        sourceInputs,
        dbSnapshot,
        snapshotLabel
      )
    }

  private def runStages(
      dbInput: Selection,
      output: Path,
      base: Configuration,
      extraInputs: Vector[Selection],
      extraSnapshotIds: Vector[String],
      sourceInputs: Vector[(SourceInput, String, Selection)],
      dbSnapshot: String,
      snapshotLabel: String
  ): Result =
    val conf = new Configuration(base)
    conf.set("mapreduce.framework.name", "local")
    conf.set("fs.defaultFS", "file:///")
    conf.setBoolean(FileInputFormat.INPUT_DIR_RECURSIVE, false)
    conf.setBoolean(LocalOutputReceipt.Enabled, true)
    conf.setBoolean("mapreduce.fileoutputcommitter.marksuccessfuljobs", true)
    conf.unset("mapreduce.input.pathFilter.class")
    val config =
      IdHash.textHash("bounded-local-v2:" + LocalInputInventory.fingerprint(Vector(dbInput), 0))
    val stages = Vector.newBuilder[Stage]
    def record(
        name: String,
        dir: Path,
        skipped: Boolean,
        reducers: Int,
        elapsedMs: Long,
        consumed: Vector[(String, String)] = Vector.empty
    ): Stage =
      val stage = readStage(name, dir, skipped, reducers, elapsedMs)
      consumed.foreach((partition, counter) => checkedOutput(stage, partition, counter, conf))
      if name == "J09" then verifyExport(stage, conf)
      if !skipped then LocalOutputReceipt.publish(dir)
      stages += stage
      stage
    def selected(stage: Stage, name: String): Selection = select(new Path(stage.dir, name))
    def selectedConfig(selection: Selection): String =
      IdHash.textHash(config + ":" + LocalInputInventory.fingerprint(Vector(selection)))

    val (one, oneMs) = timed(
      DblpExtractJob.run(
        DblpExtractJob
          .Spec(dbInput.path, output, dataset, snapshotLabel, code, 1, config, reducers = 2),
        conf
      )
    )
    val dbStage = record(
      "J01",
      one.jobDir,
      one.skipped,
      2,
      oneMs,
      Vector("works" -> "WORKS_WRITTEN", "mentions" -> "MENTIONS_WRITTEN")
    )
    val dbWorks = selected(dbStage, "works")
    val sourceStages = sourceInputs.map { (source, sourceSnapshot, selection) =>
      val sourceConfig =
        IdHash.textHash("bounded-local-v2:" + LocalInputInventory.fingerprint(Vector(selection), 0))
      val (job, elapsed) = timed(
        SourceNormalizeJob.run(
          SourceNormalizeJob.Spec(
            selection.path,
            output,
            source.source,
            source.mode,
            source.snapshotLabel,
            code,
            1,
            sourceConfig
          ),
          conf
        )
      )
      val stage =
        record(
          s"J02:${source.source}:${source.mode}",
          job.jobDir,
          job.skipped,
          0,
          elapsed,
          sourceExportPartitions
        )
      require(
        stage.manifest.inputSnapshotIds == Vector(sourceSnapshot),
        s"source manifest snapshot differs: ${stage.dir}"
      )
      (source, stage)
    }
    val workSources = Vector((dataset, snapshotLabel, dbStage, dbWorks)) ++ sourceStages.collect {
      case (source, stage) if source.mode == "work" =>
        (source.source, source.snapshotLabel, stage, selected(stage, "works"))
    }
    val indexes = workSources.map { (source, label, stage, works) =>
      val (job, elapsed) = timed(
        ExactIdentifierIndexJob.run(
          ExactIdentifierIndexJob.Spec(
            works.path,
            output,
            source,
            label,
            code,
            1,
            config,
            Vector(stage.manifest.runId),
            inputFingerprint = LocalInputInventory.fingerprint(Vector(works))
          ),
          conf
        )
      )
      val name = if source == dataset then "J03" else s"J03:$source"
      val indexed =
        record(name, job.jobDir, job.skipped, 0, elapsed, Vector("index" -> "INDEX_KEYS_WRITTEN"))
      (indexed, selected(indexed, "index"))
    }
    val workInputs = workSources.map(_._4)
    val workLineage = workSources.map { (_, _, stage, _) =>
      (stage.manifest.runId, stage.manifest.inputSnapshotIds.head)
    }
    val workFingerprint = LocalInputInventory.fingerprint(workInputs)
    def link(inputs: Vector[Selection], parents: Vector[String]): LinkJobSupport.Spec =
      LinkJobSupport.Spec(
        inputs.head.path,
        output,
        dataset,
        snapshotLabel,
        code,
        1,
        config,
        parents,
        inputFingerprint = LocalInputInventory.fingerprint(inputs)
      )
    val indexInputs = indexes.map(_._2)
    val exactSpec = link(indexInputs, indexes.map(_._1.manifest.runId))
    val authorWorks =
      ExactIdentifierJoinJob.AuthorWorks(workInputs.map(_.path), workFingerprint, workLineage)
    val subjectStarted = System.nanoTime()
    var identifierStarted = subjectStarted
    val exact = ExactIdentifierJoinJob.runSelected(
      exactSpec,
      conf,
      Some(authorWorks),
      indexInputs.tail.map(_.path),
      subjects =>
        val elapsed = NANOSECONDS.toMillis(System.nanoTime() - subjectStarted)
        val stage = record(
          "J04:subjects",
          subjects.jobDir,
          subjects.skipped,
          2,
          elapsed,
          Vector("clean" -> "CLEAN_ASSERTIONS_WRITTEN")
        )
        identifierStarted = System.nanoTime()
        Some(
          LocalInputInventory.fingerprint(
            Vector(selected(stage, "clean"))
          )
        )
    )
    record(
      "J04",
      exact.jobDir,
      exact.skipped,
      2,
      NANOSECONDS.toMillis(System.nanoTime() - identifierStarted)
    )

    val blockSpec = link(workInputs, workLineage.map(_._1))
    val (blocks, blockMs) = timed(
      BlockingKeyJob.runSelected(
        blockSpec,
        conf,
        workInputs.tail.map(_.path),
        workLineage.map(_._2)
      )
    )
    val blockStage = record(
      "J05",
      blocks.jobDir,
      blocks.skipped,
      0,
      blockMs,
      Vector("blocks" -> "BLOCK_ENTRIES_WRITTEN")
    )
    val blockPath = selected(blockStage, "blocks")
    val (candidates, candidateMs) = timed(
      CandidateJoinJob.run(link(Vector(blockPath), Vector(blocks.runId)), conf)
    )
    record("J06", candidates.jobDir, candidates.skipped, 2, candidateMs)
    val (team, teamMs) = timed(
      PublicationTeamJob.run(
        PublicationTeamJob.Spec(
          dbWorks.path,
          output,
          dataset,
          snapshotLabel,
          code,
          1,
          selectedConfig(dbWorks),
          Vector(one.runId),
          reducers = 2
        ),
        conf
      )
    )
    val teamStage = record(
      "J07",
      team.jobDir,
      team.skipped,
      2,
      teamMs,
      Vector("teams" -> "TEAMS_WRITTEN", "authorship" -> "AUTHORSHIP_WRITTEN")
    )
    val teams = selected(teamStage, "teams")
    val (pair, pairMs) = timed(
      CoauthorPairExpansionJob.run(
        CoauthorPairExpansionJob
          .Spec(
            teams.path,
            output,
            dataset,
            snapshotLabel,
            code,
            1,
            selectedConfig(teams),
            Vector(team.runId)
          ),
        conf
      )
    )
    val pairStage =
      record("J08", pair.jobDir, pair.skipped, 0, pairMs, Vector("pairs" -> "EMITTED_PAIRS"))

    val sourceExports = sourceStages
      .map { (_, stage) =>
        val parts = sourceExportPartitions.map((name, _) => selected(stage, name))
        (stage, parts.filter(_.files.nonEmpty))
      }
      .filter(_._2.nonEmpty)
    val inputs = Vector(
      dbWorks,
      selected(dbStage, "mentions"),
      selected(teamStage, "authorship"),
      teams,
      selected(pairStage, "pairs")
    ) ++ sourceExports.flatMap(_._2) ++ extraInputs
    val (exported, exportMs) = timed(
      GraphCandidateExportJob.run(
        GraphCandidateExportJob.Spec(
          inputs.map(_.path),
          output,
          snapshotLabel,
          code,
          config,
          Vector(one.runId, team.runId, pair.runId) ++ sourceExports.map(_._1.manifest.runId),
          LocalInputInventory.fingerprint(inputs, inputs.size - extraInputs.size),
          (Vector(dbSnapshot) ++ sourceExports.flatMap(
            _._1.manifest.inputSnapshotIds
          ) ++ extraSnapshotIds).distinct
        ),
        conf
      )
    )
    record("J09", exported.jobDir, exported.skipped, 2, exportMs)
    Result(stages.result())

  def main(args: Array[String]): Unit =
    val kv = JobArgs.parse(args)
    def path(value: String): Path =
      require(value.nonEmpty, "empty local path")
      val local = Paths.get(value).toAbsolutePath
      require(
        !local.iterator().asScala.exists(_.toString == ".."),
        s"local path cannot contain '..': $value"
      )
      new Path(local.toUri)
    val conf = new Configuration()
    conf.setInt("mapreduce.client.completion.pollinterval", 50)
    val sources = sourceOptions.flatMap { (option, source, mode) =>
      kv.get(option)
        .map(value =>
          SourceInput(path(value), source, mode, kv.getOrElse(s"$source-snapshot-label", "sample"))
        )
    }
    val extra = kv.get("extra-inputs").fold(Vector.empty[Path])(_.split(",", -1).toVector.map(path))
    val snapshots =
      kv.get("extra-snapshot-ids").fold(Vector.empty[String])(_.split(",", -1).toVector)
    val result = run(
      path(kv("input")),
      path(kv("output-base")),
      conf,
      extra,
      snapshots,
      sources,
      kv.getOrElse("dblp-snapshot-label", "sample")
    )
    result.stages.foreach { s =>
      val status = if s.skipped then "reused" else "ran"
      println(
        s"${s.name} $status elapsedMs=${s.elapsedMs} reducers=${s.reducers} ${s.dir} ${s.counters.mkString(",")}"
      )
    }
