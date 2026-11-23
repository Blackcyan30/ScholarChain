package scholarchain.hadoop.common

import java.nio.charset.StandardCharsets
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{FileSystem, Path}
import org.apache.hadoop.mapreduce.Counters
import scholarchain.core.model.RunManifest
import scholarchain.core.validation.Validation
import scholarchain.core.wire.Wire

/** Plumbing every job driver reuses: compression, idempotent output, run manifest, counters file
  * and the counter reconciliation check. Pure functions of their arguments; no shared state.
  */
object JobSupport:
  val GzipCodec = "org.apache.hadoop.io.compress.GzipCodec"
  val ManifestFile = "_run-manifest.json"
  val CountersFile = "_counters.json"
  val SuccessFile = "_SUCCESS"

  /** Gzip for the map output (intermediate) and for the job output. Gzip is chosen because it needs
    * no native library locally and exists on EMR; the output of the job is read by Spark.
    */
  def configureCompression(conf: Configuration): Unit =
    conf.setBoolean("mapreduce.map.output.compress", true)
    conf.set("mapreduce.map.output.compress.codec", GzipCodec)
    conf.setBoolean("mapreduce.output.fileoutputformat.compress", true)
    conf.set("mapreduce.output.fileoutputformat.compress.codec", GzipCodec)

  def prepareOutput(fs: FileSystem, dir: Path, conf: Configuration): Boolean =
    if conf.getBoolean(LocalOutputReceipt.Enabled, false) then LocalOutputReceipt.prepare(dir)
    else prepareOutput(fs, dir)

  /** Idempotent output rule: a job directory is complete with `_SUCCESS`, counters and a validated
    * manifest bound to its job and run path. Returns false for a complete directory; otherwise
    * removes any partial directory left by an earlier attempt and returns true (run the job). The
    * path holds the run ID and snapshot, so a rerun with the same inputs lands in the same place.
    */
  def prepareOutput(fs: FileSystem, dir: Path): Boolean =
    val manifestPath = new Path(dir, ManifestFile)
    val complete = fs.exists(new Path(dir, SuccessFile)) && fs.exists(manifestPath) &&
      fs.exists(new Path(dir, CountersFile)) && {
        val in = fs.open(manifestPath)
        val content = try new String(in.readAllBytes(), StandardCharsets.UTF_8)
        finally in.close()
        Wire.readValidated[RunManifest](content).exists { m =>
          dir.getName == m.jobName && dir.getParent.getName ==
            "run_id=" + m.runId.stripPrefix("run:")
        }
      }
    if complete then false
    else
      if fs.exists(dir) && !fs.delete(dir, true) then
        throw new IllegalStateException(s"could not remove partial job directory: $dir")
      true

  def writeText(fs: FileSystem, path: Path, text: String): Unit =
    val out = fs.create(path, true)
    try out.write(text.getBytes(StandardCharsets.UTF_8))
    finally out.close()

  def writeManifest(fs: FileSystem, dir: Path, manifest: RunManifest): Unit =
    Validation.validate(manifest) match
      case Left(errs) =>
        throw new IllegalStateException(
          "run manifest is invalid: " + errs.map(_.render).mkString("; ")
        )
      case Right(m) =>
        val pending = new Path(dir, ManifestFile + ".pending")
        writeText(fs, pending, Wire.write(m) + "\n")
        if !fs.rename(pending, new Path(dir, ManifestFile)) then
          throw new IllegalStateException("could not publish run manifest")

  def writeCounters(fs: FileSystem, dir: Path, counters: Counters): Unit =
    val obj = ujson.Obj()
    JobCounter.snapshot(counters).foreach((k, v) => obj(k) = ujson.Num(v.toDouble))
    writeText(fs, new Path(dir, CountersFile), ujson.write(obj, indent = 2) + "\n")

  /** Throws when the counters do not explain every input record: INPUT_RECORDS = ACCEPTED_RECORDS +
    * REJECTED_RECORDS and REJECTS_WRITTEN = REJECTED_RECORDS + FIELD_DROPS.
    */
  def reconcile(counters: Counters): Unit =
    import JobCounter.*
    val in = InputRecords.read(counters)
    val acc = AcceptedRecords.read(counters)
    val rej = RejectedRecords.read(counters)
    val drops = FieldDrops.read(counters)
    val written = RejectsWritten.read(counters)
    if in != acc + rej then
      throw new IllegalStateException(
        s"counters do not reconcile: input $in != accepted $acc + rejected $rej"
      )
    if written != rej + drops then
      throw new IllegalStateException(
        s"counters do not reconcile: rejects written $written != rejected $rej + field drops $drops"
      )
