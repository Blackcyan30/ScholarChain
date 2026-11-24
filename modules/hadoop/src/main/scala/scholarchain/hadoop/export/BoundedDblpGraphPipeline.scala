package scholarchain.hadoop.graphoutput

import java.io.OutputStream
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.HexFormat
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{FileStatus, FileSystem, Path}
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import scala.util.Using
import scholarchain.core.ids.IdHash
import scholarchain.core.model.RunManifest
import scholarchain.core.wire.Wire
import scholarchain.hadoop.common.{
  JobArgs,
  JobCounter,
  JobSupport,
  LocalOutputReceipt,
  OutputLayout
}
import scholarchain.hadoop.common.JobCounter.*
import scholarchain.hadoop.dblp.DblpExtractJob
import scholarchain.hadoop.team.{CoauthorPairExpansionJob, PublicationTeamJob}

/** Verified single-file DBLP ingress for bounded Hadoop runs using cluster job configuration. */
object BoundedDblpGraphPipeline:
  private val SourceLimit = 64L * 1024 * 1024
  private val MetadataLimit = 1024 * 1024
  private val Dataset = "dblp"
  private val DriverPolicy = "bounded-dblp-graph-v1"

  final case class Spec(
      input: Path,
      sourceSha256: String,
      outputBase: Path,
      snapshotLabel: String,
      codeVersion: String,
      reducers: Int = 2
  ):
    require(sourceSha256.matches("[0-9a-f]{64}"), "invalid source SHA-256")
    require(reducers > 0 && codeVersion.trim.nonEmpty, "reducers and code version are required")

  final case class Stage(
      path: Path,
      manifest: RunManifest,
      counters: Map[String, Long],
      skipped: Boolean
  ):
    def count(counter: JobCounter): Long = counters.getOrElse(counter.label, 0L)

  final case class Result(stages: Vector[Stage], j09ManifestSha256: String):
    def j09: Stage = stages.last

  private final case class Partition(path: Path, files: Vector[FileStatus], rows: Long)

  def run(spec: Spec, base: Configuration = new Configuration()): Result =
    val conf = new Configuration(base)
    conf.setBoolean(LocalOutputReceipt.Enabled, false)
    conf.setBoolean("mapreduce.fileoutputcommitter.marksuccessfuljobs", true)
    conf.setBoolean(FileInputFormat.INPUT_DIR_RECURSIVE, false)
    conf.unset("mapreduce.input.pathFilter.class")
    val fs = spec.outputBase.getFileSystem(conf)
    val output = fs.makeQualified(spec.outputBase)
    val uri = output.toUri
    require(
      Set("hdfs", "viewfs", "file")(uri.getScheme) && output.getParent != null,
      "output base must be a non-root Hadoop staging directory"
    )
    require(
      !uri.getPath.exists(ch => "*?[]{}\\,;".contains(ch)),
      s"glob or path separator characters in output base unsupported: $output"
    )
    val localRunner = conf.get("mapreduce.framework.name", "local") == "local"
    require(uri.getScheme != "file" || localRunner, "cluster output requires shared FS")
    fs.mkdirs(output)
    val lock = new Path(output, "_bounded-dblp.lock")
    val lease = fs.create(lock, false)
    try
      lease.close()
      runJobs(spec, fs, output, pinInput(spec, conf, fs, output), conf)
    finally fs.delete(lock, false)

  private def pinInput(spec: Spec, conf: Configuration, fs: FileSystem, output: Path): Path =
    val sourceFs = spec.input.getFileSystem(conf)
    val raw = sourceFs.getFileStatus(spec.input)
    require(raw.isFile && raw.getLen > 0 && raw.getLen <= SourceLimit, "invalid bounded DBLP input")
    val sourceDir = new Path(output, "_bounded-source")
    fs.mkdirs(sourceDir)
    val pinned = new Path(sourceDir, s"${spec.sourceSha256}.xml")
    if fs.exists(pinned) then
      verifySource(sourceFs, raw.getPath, spec.sourceSha256, OutputStream.nullOutputStream())
      verifySource(fs, pinned, spec.sourceSha256, OutputStream.nullOutputStream())
    else
      val pending = new Path(sourceDir, "input.pending")
      try
        Using.resource(fs.create(pending, true)) { out =>
          verifySource(sourceFs, raw.getPath, spec.sourceSha256, out)
        }
        require(fs.rename(pending, pinned), s"could not publish verified DBLP input at $pinned")
      finally if fs.exists(pending) then fs.delete(pending, false)
    pinned

  private def verifySource(
      fs: FileSystem,
      path: Path,
      expected: String,
      output: OutputStream
  ): Unit =
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = new Array[Byte](64 * 1024)
    Using.resource(fs.open(path)) { input =>
      var total = 0L
      var n = input.read(buffer)
      while n >= 0 do
        total += n
        require(total <= SourceLimit, s"bounded DBLP input exceeds $SourceLimit bytes")
        digest.update(buffer, 0, n)
        output.write(buffer, 0, n)
        n = input.read(buffer)
    }
    require(
      HexFormat.of().formatHex(digest.digest()) == expected,
      s"source SHA-256 mismatch: $path"
    )

  private def metadata(fs: FileSystem, path: Path): Array[Byte] =
    val bytes = Using.resource(fs.open(path))(_.readNBytes(MetadataLimit + 1))
    require(bytes.length <= MetadataLimit, s"oversized Hadoop metadata at $path")
    bytes

  private def stage(
      fs: FileSystem,
      path: Path,
      runId: String,
      parents: Vector[String],
      skipped: Boolean
  ): Stage =
    require(
      fs.getFileStatus(new Path(path, JobSupport.SuccessFile)).isFile,
      s"incomplete job $path"
    )
    val manifest = Wire
      .readValidated[RunManifest](
        String(metadata(fs, new Path(path, JobSupport.ManifestFile)), UTF_8)
      )
      .fold(error => throw IllegalStateException(error.message), identity)
    require(
      manifest.runId == runId && manifest.jobName == path.getName && manifest.inputRunIds == parents,
      s"unexpected run lineage at $path"
    )
    val counters = ujson
      .read(String(metadata(fs, new Path(path, JobSupport.CountersFile)), UTF_8))
      .obj
      .iterator
      .map { (name, value) =>
        val n = value.num
        require(n >= 0 && n == n.toLong.toDouble, s"invalid counter $name in $path")
        name -> n.toLong
      }
      .toMap
    Stage(path, manifest, counters, skipped)

  private def executeStage[A](
      fs: FileSystem,
      path: Path,
      runId: String,
      parents: Vector[String]
  )(launchWasReused: => Boolean)(validate: Stage => A): (Stage, A, HadoopStageReceipt.Artifacts) =
    val prior = Option.when(fs.exists(path))(HadoopStageReceipt.verify(fs, path))
    if prior.isEmpty && launchWasReused then
      throw new IllegalStateException(s"unverified stage appeared during launch: $path")
    val recorded = stage(fs, path, runId, parents, prior.nonEmpty)
    val selected = validate(recorded)
    (recorded, selected, prior.getOrElse(HadoopStageReceipt.publish(fs, path)))

  private def partition(fs: FileSystem, path: Path, rows: Long): Partition =
    val files = if !fs.exists(path) && rows == 0 then Vector.empty
    else
      require(fs.getFileStatus(path).isDirectory, s"invalid job partition $path")
      fs.listStatus(path)
        .toVector
        .filterNot(status =>
          status.getPath.getName.startsWith("_") || status.getPath.getName.startsWith(".")
        )
        .sortBy(_.getPath.getName)
    require(
      files.forall(part =>
        part.isFile && part.getLen > 0 && part.getPath.getName.matches("part-[mr]-[0-9]+\\.gz")
      ) && files.nonEmpty == (rows > 0),
      s"incomplete job partition $path for $rows rows"
    )
    Partition(path, files, rows)

  private def partHashes(
      partition: Partition,
      artifacts: HadoopStageReceipt.Artifacts
  ): Vector[String] =
    partition.files.map { part =>
      val name = s"${partition.path.getName}/${part.getPath.getName}"
      s"$name:${artifacts(name)}"
    }

  private def runJobs(
      spec: Spec,
      fs: FileSystem,
      output: Path,
      input: Path,
      conf: Configuration
  ): Result =
    val digest = IdHash.textHash(s"$DriverPolicy:${spec.sourceSha256}")
    val extractSpec = DblpExtractJob.Spec(
      input,
      output,
      Dataset,
      spec.snapshotLabel,
      spec.codeVersion,
      1,
      digest,
      reducers = spec.reducers
    )
    def jobPath(id: String, name: String): Path =
      OutputLayout(output, extractSpec.snapshotId, id).jobDir(name)
    def select(job: Stage, name: String, counter: JobCounter): Partition =
      partition(fs, new Path(job.path, name), job.count(counter))
    val (j01, (works, mentions), extractArtifacts) = executeStage(
      fs,
      jobPath(extractSpec.runId, DblpExtractJob.JobName),
      extractSpec.runId,
      Vector.empty
    )(DblpExtractJob.run(extractSpec, conf).skipped) { extract =>
      val works = select(extract, DblpExtractJob.WorkOutput, WorksWritten)
      require(works.rows > 0, s"no DBLP works to export at ${extract.path}")
      (works, select(extract, DblpExtractJob.MentionOutput, MentionsWritten))
    }
    val worksHashes = partHashes(works, extractArtifacts)

    val teamParents = Vector(j01.manifest.runId)
    val teamSpec = PublicationTeamJob.Spec(
      works.path,
      output,
      Dataset,
      spec.snapshotLabel,
      spec.codeVersion,
      1,
      IdHash.textHash((digest +: worksHashes).mkString("\n")),
      teamParents,
      reducers = spec.reducers
    )
    val (j07, (authorship, teams), teamArtifacts) = executeStage(
      fs,
      jobPath(teamSpec.runId, PublicationTeamJob.JobName),
      teamSpec.runId,
      teamParents
    )(PublicationTeamJob.run(teamSpec, conf).skipped) { built =>
      require(built.count(InputRecords) == works.rows, s"J07 input count differs at ${built.path}")
      val teams = select(built, PublicationTeamJob.TeamOutput, TeamsWritten)
      if teams.rows == 0 && !built.skipped then fs.mkdirs(teams.path)
      (select(built, PublicationTeamJob.AuthorshipOutput, AuthorshipWritten), teams)
    }
    val teamHashes = partHashes(teams, teamArtifacts)

    val pairParents = Vector(j07.manifest.runId)
    val pairSpec = CoauthorPairExpansionJob.Spec(
      teams.path,
      output,
      Dataset,
      spec.snapshotLabel,
      spec.codeVersion,
      1,
      IdHash.textHash((digest +: teamHashes).mkString("\n")),
      pairParents
    )
    val (j08, pairs, pairArtifacts) = executeStage(
      fs,
      jobPath(pairSpec.runId, CoauthorPairExpansionJob.JobName),
      pairSpec.runId,
      pairParents
    )(CoauthorPairExpansionJob.run(pairSpec, conf).skipped) { expanded =>
      require(
        expanded.count(InputRecords) == teams.rows,
        s"J08 input count differs at ${expanded.path}"
      )
      select(expanded, CoauthorPairExpansionJob.PairOutput, EmittedPairs)
    }

    val inputs = Vector(works, mentions, authorship, teams, pairs)
    val exportParents = Vector(j01, j07, j08).map(_.manifest.runId)
    val hashes = worksHashes ++ partHashes(mentions, extractArtifacts) ++
      partHashes(authorship, teamArtifacts) ++ teamHashes ++ partHashes(pairs, pairArtifacts)
    val exportSpec = GraphCandidateExportJob.Spec(
      inputs.flatMap(_.files.map(_.getPath)),
      output,
      spec.snapshotLabel,
      spec.codeVersion,
      digest,
      exportParents,
      IdHash.textHash((digest +: hashes).mkString("\n")),
      Vector(extractSpec.snapshotId),
      reducers = spec.reducers,
      sourceInputSha256 = Some(spec.sourceSha256)
    )
    val (j09, _, exportArtifacts) = executeStage(
      fs,
      jobPath(exportSpec.runId, GraphCandidateExportJob.JobName),
      exportSpec.runId,
      exportParents
    )(GraphCandidateExportJob.run(exportSpec, conf).skipped) { exported =>
      require(
        exported.count(AcceptedRecords) == inputs.map(_.rows).sum &&
          exported.count(RejectedRecords) == 0,
        s"J09 export counts differ at ${exported.path}"
      )
      val rowsByPartition = inputs.map(part => part.path.getName -> part.rows).toMap
      GraphCandidateExportJob.outputs.foreach { name =>
        partition(fs, new Path(exported.path, name), rowsByPartition.getOrElse(name, 0L))
      }
    }
    val sha256 = exportArtifacts(JobSupport.ManifestFile).stripPrefix("sha256:")
    Result(Vector(j01, j07, j08, j09), sha256)

  def main(args: Array[String]): Unit =
    val options = JobArgs.parse(args)
    val required = Set("input", "source-sha256", "output-base", "snapshot-label", "code-version")
    require(
      required.subsetOf(options.keySet) && options.keySet.subsetOf(required + "reducers") &&
        args.length == 2 * options.size,
      "expected --input --source-sha256 --output-base --snapshot-label --code-version [--reducers]"
    )
    val result = run(
      Spec(
        new Path(options("input")),
        options("source-sha256"),
        new Path(options("output-base")),
        options("snapshot-label"),
        options("code-version"),
        options.get("reducers").fold(2)(_.toInt)
      )
    )
    result.stages.foreach { job =>
      println(s"${job.manifest.jobName} ${if job.skipped then "reused" else "ran"} ${job.path}")
    }
    println(s"J09_PATH=${result.j09.path}")
    println(s"J09_MANIFEST_SHA256=${result.j09ManifestSha256}")
