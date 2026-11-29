package scholarchain.hadoop.graphoutput

import java.io.{FileNotFoundException, OutputStream}
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path as LocalPath}
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest
import java.util.HexFormat
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{FileStatus, FileSystem, Path}
import org.apache.hadoop.fs.viewfs.{ConfigUtil, Constants, ViewFileSystem}
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import scala.util.Using
import scholarchain.core.ids.IdHash
import scholarchain.core.model.RunManifest
import scholarchain.core.wire.{StrictJson, Wire}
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
  /** Default bound, kept for the committed sample and older launchers. */
  val DefaultSourceLimit: Long = 64L * 1024 * 1024

  /** Hard ceiling for any run's signed input bound. */
  val MaxSourceLimit: Long = 512L * 1024 * 1024
  private val MetadataLimit = 1024 * 1024
  private val Dataset = "dblp"
  private val DriverPolicy = "bounded-dblp-graph-v1"

  final case class Spec(
      input: Path,
      sourceSha256: String,
      outputBase: Path,
      snapshotLabel: String,
      codeVersion: String,
      reducers: Int = 2,
      maxInputBytes: Long = DefaultSourceLimit
  ):
    require(
      maxInputBytes > 0 && maxInputBytes <= MaxSourceLimit,
      s"max input bytes must be between 1 and $MaxSourceLimit"
    )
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

  private final case class VerifiedRun(
      stages: Vector[(Stage, HadoopStageReceipt.Attestation)]
  ):
    val result = Result(stages.map(_._1), stages.last._2.manifestSha256)

  private final case class Partition(path: Path, files: Vector[FileStatus], rows: Long)

  def run(spec: Spec, base: Configuration = new Configuration()): Result =
    runVerified(spec, base).result

  private def runVerified(
      spec: Spec,
      base: Configuration,
      resultFile: Option[LocalPath] = None
  ): VerifiedRun =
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
    resultFile.foreach { path =>
      requireOutsideLocalStaging(path, uri)
      if uri.getScheme == "viewfs" then requireOutsideViewStaging(path, fs, output)
    }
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
    require(raw.isFile && raw.getLen > 0, "invalid bounded DBLP input")
    require(
      raw.getLen <= spec.maxInputBytes,
      s"bounded DBLP input of ${raw.getLen} bytes exceeds the ${spec.maxInputBytes} byte bound"
    )
    val sourceDir = new Path(output, "_bounded-source")
    fs.mkdirs(sourceDir)
    val pinned = new Path(sourceDir, s"${spec.sourceSha256}.xml")
    if fs.exists(pinned) then
      verifySource(
        sourceFs,
        raw.getPath,
        spec.sourceSha256,
        OutputStream.nullOutputStream(),
        spec.maxInputBytes
      )
      verifySource(
        fs,
        pinned,
        spec.sourceSha256,
        OutputStream.nullOutputStream(),
        spec.maxInputBytes
      )
    else
      val pending = new Path(sourceDir, "input.pending")
      try
        Using.resource(fs.create(pending, true)) { out =>
          verifySource(sourceFs, raw.getPath, spec.sourceSha256, out, spec.maxInputBytes)
        }
        require(fs.rename(pending, pinned), s"could not publish verified DBLP input at $pinned")
      finally if fs.exists(pending) then fs.delete(pending, false)
    pinned

  private def verifySource(
      fs: FileSystem,
      path: Path,
      expected: String,
      output: OutputStream,
      limit: Long
  ): Unit =
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = new Array[Byte](64 * 1024)
    Using.resource(fs.open(path)) { input =>
      var total = 0L
      var n = input.read(buffer)
      while n >= 0 do
        total += n
        require(total <= limit, s"bounded DBLP input exceeds $limit bytes")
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
  )(launchWasReused: => Boolean)(validate: Stage => A): (Stage, A, HadoopStageReceipt.Attestation) =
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
  ): VerifiedRun =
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
    val (j01, (works, mentions), extractReceipt) = executeStage(
      fs,
      jobPath(extractSpec.runId, DblpExtractJob.JobName),
      extractSpec.runId,
      Vector.empty
    )(DblpExtractJob.run(extractSpec, conf).skipped) { extract =>
      val works = select(extract, DblpExtractJob.WorkOutput, WorksWritten)
      require(works.rows > 0, s"no DBLP works to export at ${extract.path}")
      (works, select(extract, DblpExtractJob.MentionOutput, MentionsWritten))
    }
    val worksHashes = partHashes(works, extractReceipt.artifacts)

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
    val (j07, (authorship, teams), teamReceipt) = executeStage(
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
    val teamHashes = partHashes(teams, teamReceipt.artifacts)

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
    val (j08, pairs, pairReceipt) = executeStage(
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
    val hashes = worksHashes ++ partHashes(mentions, extractReceipt.artifacts) ++
      partHashes(authorship, teamReceipt.artifacts) ++ teamHashes ++
      partHashes(pairs, pairReceipt.artifacts)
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
    val (j09, _, exportReceipt) = executeStage(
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
    VerifiedRun(
      Vector(j01 -> extractReceipt, j07 -> teamReceipt, j08 -> pairReceipt, j09 -> exportReceipt)
    )

  private def freshResultPath(value: String): LocalPath =
    require(value.trim.nonEmpty, "result file path is empty")
    val path = LocalPath.of(value).toAbsolutePath
    require(Files.notExists(path, NOFOLLOW_LINKS), s"result file already exists: $path")
    require(Files.isDirectory(path.getParent), s"result file parent is not a directory: $path")
    path

  private def requireOutsideLocalStaging(path: LocalPath, staging: URI): Unit =
    if staging.getScheme == "file" then
      val root = LocalPath.of(staging)
      val realParent = path.getParent.toRealPath()
      val localRoot = root.toFile.getCanonicalFile.toPath
      require(
        !path.normalize().startsWith(root.normalize()) &&
          !realParent.resolve(path.getFileName).startsWith(localRoot),
        s"result file must be outside local Hadoop staging: $path"
      )

  private def requireOutsideViewStaging(path: LocalPath, fs: FileSystem, output: Path): Unit =
    val resolved =
      try Some(fs.resolvePath(output).toUri)
      catch case _: FileNotFoundException => None
    val backing = resolved.filterNot(_.getScheme == "viewfs")
    backing.foreach(target => requireOutsideLocalStaging(path, target))
    fs match
      case view: ViewFileSystem =>
        val root = LocalPath.of(output.toUri.getPath)
        val mounts = view.getMountPoints.toVector.map { mount =>
          LocalPath.of(
            mount.getMountedOnPath.toUri.getPath
          ) -> mount.getTargetFileSystemURIs.toVector
        }
        if backing.isEmpty then
          // A virtual directory can route its children through an enclosing mount or fallback.
          val (prefix, targets) = mounts
            .filter((mountedOn, _) => root.startsWith(mountedOn))
            .maxByOption(_._1.getNameCount)
            .getOrElse(root.getRoot -> fallbackTargets(view))
          require(
            resolved.isEmpty || (targets.nonEmpty && targets.forall(_.getScheme != "viewfs")),
            s"cannot resolve backing staging filesystem: $output"
          )
          targets.filter(_.getScheme == "file").foreach { target =>
            val localRoot = LocalPath.of(target).resolve(prefix.relativize(root))
            requireOutsideLocalStaging(path, localRoot.toUri)
          }
        mounts.iterator
          .filter((mountedOn, _) => mountedOn.startsWith(root))
          .flatMap(_._2)
          .foreach(target => requireOutsideLocalStaging(path, target))
      case _ =>
        require(backing.nonEmpty, s"cannot resolve backing staging filesystem: $output")

  private def fallbackTargets(view: ViewFileSystem): Vector[URI] =
    val uri = view.getUri
    val conf = view.getConf
    val authority =
      if uri.getPort != -1 && conf.getBoolean(
          Constants.CONFIG_VIEWFS_IGNORE_PORT_IN_MOUNT_TABLE_NAME,
          Constants.CONFIG_VIEWFS_IGNORE_PORT_IN_MOUNT_TABLE_NAME_DEFAULT
        )
      then uri.getHost
      else uri.getAuthority
    val table = Option(authority).getOrElse(ConfigUtil.getDefaultMountTableName(conf))
    val prefix = ConfigUtil.getConfigViewFsPrefix(table)
    Option(conf.get(s"$prefix.${Constants.CONFIG_VIEWFS_LINK_FALLBACK}")).toVector.map(URI.create)

  private def publishResult(path: LocalPath, spec: Spec, verified: VerifiedRun): Unit =
    val destination = path.getParent.toRealPath().resolve(path.getFileName)
    val stages = verified.stages.map { (stage, attestation) =>
      ujson.Obj(
        "jobName" -> stage.manifest.jobName,
        "path" -> stage.path.toUri.toASCIIString,
        "runId" -> stage.manifest.runId,
        "inputRunIds" -> ujson.Arr.from(stage.manifest.inputRunIds),
        "manifestSha256" -> attestation.manifestSha256,
        "receiptSha256" -> attestation.receiptSha256
      )
    }
    val receipt = ujson.Obj(
      "version" -> 1,
      "sourceSha256" -> spec.sourceSha256,
      "codeVersion" -> spec.codeVersion,
      "j09ManifestSha256" -> verified.result.j09ManifestSha256,
      "stages" -> ujson.Arr.from(stages)
    )
    val bytes = (StrictJson.write(receipt, indent = 2) + "\n").getBytes(UTF_8)
    val pending = Files.createTempFile(destination.getParent, ".bounded-dblp-result-", ".pending")
    try
      Files.write(pending, bytes)
      // Linking within one directory publishes complete bytes without replacing a racing file.
      Files.createLink(destination, pending)
    finally Files.deleteIfExists(pending)

  def main(args: Array[String]): Unit =
    val options = JobArgs.parse(args)
    val required = Set("input", "source-sha256", "output-base", "snapshot-label", "code-version")
    require(
      required.subsetOf(options.keySet) && options.keySet.subsetOf(
        required ++ Set("reducers", "result-file", "max-input-bytes")
      ) && args.length == 2 * options.size,
      "expected --input --source-sha256 --output-base --snapshot-label --code-version " +
        "[--reducers] [--result-file] [--max-input-bytes]"
    )
    val resultFile = options.get("result-file").map(freshResultPath)
    val spec = Spec(
      new Path(options("input")),
      options("source-sha256"),
      new Path(options("output-base")),
      options("snapshot-label"),
      options("code-version"),
      options.get("reducers").fold(2)(_.toInt),
      options.get("max-input-bytes").fold(DefaultSourceLimit)(_.toLong)
    )
    val verified = runVerified(spec, new Configuration(), resultFile)
    resultFile.foreach(path => publishResult(path, spec, verified))
    val result = verified.result
    result.stages.foreach { job =>
      println(s"${job.manifest.jobName} ${if job.skipped then "reused" else "ran"} ${job.path}")
    }
    println(s"J09_PATH=${result.j09.path}")
    println(s"J09_MANIFEST_SHA256=${result.j09ManifestSha256}")
