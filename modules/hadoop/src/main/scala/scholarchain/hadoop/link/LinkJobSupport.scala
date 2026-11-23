package scholarchain.hadoop.link

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.{NullWritable, Text}
import org.apache.hadoop.mapreduce.{Job, Mapper, Reducer}
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, TextInputFormat}
import org.apache.hadoop.mapreduce.lib.output.{
  FileOutputFormat,
  LazyOutputFormat,
  MultipleOutputs,
  TextOutputFormat
}
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.{Provenance, RejectReason, RejectRecord, RunManifest, SourceType}
import scholarchain.hadoop.common.*

object LinkJobSupport:
  def reject(
      run: RunContext,
      location: String,
      detail: String,
      raw: String,
      reason: RejectReason = RejectReason.ContractViolation
  ): RejectRecord =
    val evidence =
      "evidence:" + IdHash.digest("scholarchain/link-input/v1", Seq(location, run.runId))
    RejectRecord(
      StableIds.rejectId(run.stage, SourceType.ScholarChain, location, reason, run.runId),
      run.stage,
      location,
      reason,
      detail,
      Some(RejectFactory.excerpt(raw)),
      Provenance(
        SourceType.ScholarChain,
        Vector(evidence),
        None,
        run.runId,
        Some(run.policyVersion),
        None
      )
    )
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
      reducers: Int = 2,
      maxBlockSize: Int = 100,
      inputFingerprint: String = ""
  ):
    def snapshotId: String = StableIds
      .snapshotId(datasetId, snapshotLabel)
      .fold(e => throw new IllegalArgumentException(e.message), identity)

  final case class Result(
      runId: String,
      jobDir: Path,
      skipped: Boolean,
      counters: Vector[(String, Long)]
  )

  final case class AdditionalInputs(
      snapshotIds: Vector[String] = Vector.empty,
      parameters: Map[String, String] = Map.empty,
      configureInput: Option[Job => Unit] = None
  )

  def parse(args: Array[String]): Spec =
    val kv = JobArgs.parse(args)
    def req(k: String) = kv.getOrElse(k, throw new IllegalArgumentException(s"missing --$k"))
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
      kv.get("reducers").fold(2)(_.toInt),
      kv.get("max-block-size").fold(100)(_.toInt),
      req("input-fingerprint")
    )

  def run(
      spec: Spec,
      name: String,
      policy: String,
      mapper: Class[? <: Mapper[?, ?, ?, ?]],
      reducer: Option[Class[? <: Reducer[?, ?, ?, ?]]],
      outputs: Vector[String],
      base: Configuration,
      additional: AdditionalInputs = AdditionalInputs()
  ): Result =
    require(spec.maxBlockSize >= 2, "max block size must be at least 2")
    require(spec.reducers >= 1, "reducers must be at least 1")
    require(
      IdHash.TextHashPattern.matches(spec.inputFingerprint),
      "input-fingerprint must be a sha256 of the selected immutable input"
    )
    val parameters = Map(
      "policyVersion" -> policy,
      "maxBlockSize" -> spec.maxBlockSize.toString,
      "inputFingerprint" -> spec.inputFingerprint
    ) ++ additional.parameters
    val snapshotIds = (Vector(spec.snapshotId) ++ additional.snapshotIds).distinct.sorted
    val runId = StableIds.runId(
      name,
      spec.codeVersion,
      spec.configVersion,
      spec.configDigest,
      spec.attempt,
      snapshotIds,
      spec.inputRunIds,
      parameters
    )
    val dir = OutputLayout(spec.outputBase, spec.snapshotId, runId).jobDir(name)
    val fs = dir.getFileSystem(base)
    if !JobSupport.prepareOutput(fs, dir, base) then Result(runId, dir, true, Vector.empty)
    else
      val conf = new Configuration(base)
      JobSupport.configureCompression(conf)
      RunContext(runId, spec.snapshotId, policy, name).toConf(conf)
      conf.setInt("scholarchain.link.max.block.size", spec.maxBlockSize)
      val job = Job.getInstance(conf, s"$name $runId")
      job.setJarByClass(mapper)
      additional.configureInput match
        case Some(configure) => configure(job)
        case None            =>
          FileInputFormat.setInputPaths(job, spec.input)
          job.setInputFormatClass(classOf[TextInputFormat])
          job.setMapperClass(mapper)
      reducer match
        case Some(cls) =>
          job.setMapOutputKeyClass(classOf[Text])
          job.setMapOutputValueClass(classOf[Text])
          job.setPartitionerClass(classOf[HashKeyPartitioner[Text]])
          job.setReducerClass(cls)
          job.setNumReduceTasks(spec.reducers)
        case None => job.setNumReduceTasks(0)
      job.setOutputKeyClass(classOf[NullWritable])
      job.setOutputValueClass(classOf[Text])
      LazyOutputFormat.setOutputFormatClass(job, classOf[TextOutputFormat[NullWritable, Text]])
      (outputs :+ "rejects").distinct.foreach(n =>
        MultipleOutputs.addNamedOutput(
          job,
          n,
          classOf[TextOutputFormat[NullWritable, Text]],
          classOf[NullWritable],
          classOf[Text]
        )
      )
      FileOutputFormat.setOutputPath(job, dir)
      if !job.waitForCompletion(false) then throw new IllegalStateException(s"$name failed")
      val counters = job.getCounters
      JobSupport.reconcile(counters)
      (outputs :+ "rejects").distinct.foreach(n => fs.mkdirs(new Path(dir, n)))
      JobSupport.writeCounters(fs, dir, counters)
      JobSupport.writeManifest(
        fs,
        dir,
        RunManifest(
          runId,
          name,
          spec.codeVersion,
          spec.configVersion,
          spec.configDigest,
          spec.attempt,
          snapshotIds,
          spec.inputRunIds,
          parameters
        )
      )
      Result(runId, dir, false, JobCounter.snapshot(counters))
