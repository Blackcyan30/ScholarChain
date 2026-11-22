package scholarchain.hadoop

import java.nio.file.Files
import org.apache.hadoop.fs.{FileSystem, Path}
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.hadoop.common.*

class CommonJobPlumbingSuite extends munit.FunSuite:
  private val snapshot = StableIds.snapshotId("dblp", "2026-11-01").toOption.get
  private val runId =
    StableIds.runId("J", "c", 1, IdHash.textHash("x"), 1, Seq(snapshot), Seq.empty, Map.empty)

  test("output layout holds snapshot, run ID and job, with no colon in the path") {
    val l = OutputLayout(new Path("/base"), snapshot, runId)
    val p = l.jobDir("J01-dblp-extract").toString
    assertEquals(
      p,
      s"/base/snapshot=dblp.2026-11-01/run_id=${runId.stripPrefix("run:")}/J01-dblp-extract"
    )
    assert(!p.contains(":"))
  }

  test("output layout rejects a malformed run or snapshot ID") {
    intercept[IllegalArgumentException](OutputLayout(new Path("/b"), "dblp", runId))
    intercept[IllegalArgumentException](OutputLayout(new Path("/b"), snapshot, "run-1"))
  }

  test("partitioner is a pure function of the key bytes, in range, and spreads keys") {
    val keys = (1 to 2000).map(i => s"W\u001fwork:dblp:conf/x/K$i".getBytes("UTF-8"))
    val parts = keys.map(HashKeyPartitioner.partitionOf(_, 7))
    assert(parts.forall(p => p >= 0 && p < 7))
    assertEquals(parts, keys.map(HashKeyPartitioner.partitionOf(_, 7)))
    assertEquals(parts.distinct.size, 7)
    assert(parts.groupBy(identity).values.forall(_.size > 150))
    assertEquals(HashKeyPartitioner.partitionOf("anything".getBytes, 1), 0)
    // Pinned value: a change of the hash would silently change every partition layout.
    assertEquals(
      HashKeyPartitioner.partitionOf("work:dblp:conf/dac/LuoWH10".getBytes("UTF-8"), 16),
      8
    )
  }

  test("prepareOutput: runs on a missing or partial directory, skips a complete one") {
    val dir = Files.createTempDirectory("prep")
    val fs = FileSystem.getLocal(new org.apache.hadoop.conf.Configuration(false))
    val job = new Path(dir.resolve("job").toUri)
    assert(JobSupport.prepareOutput(fs, job))
    fs.mkdirs(job)
    JobSupport.writeText(fs, new Path(job, "part-r-00000.gz"), "partial")
    JobSupport.writeText(fs, new Path(job, "_SUCCESS"), "")
    assert(JobSupport.prepareOutput(fs, job), "_SUCCESS without a manifest is partial")
    assert(!fs.exists(job), "partial output is removed")
    fs.mkdirs(job)
    JobSupport.writeText(fs, new Path(job, "_SUCCESS"), "")
    JobSupport.writeText(fs, new Path(job, JobSupport.ManifestFile), "{}")
    JobSupport.writeText(fs, new Path(job, JobSupport.CountersFile), "{}")
    assert(JobSupport.prepareOutput(fs, job), "invalid manifest must not cause a skip")
  }

  test("reject excerpts never cut a surrogate pair") {
    val s = ("x" * 999) + "😀" + "tail"
    assertEquals(RejectFactory.excerpt(s).length, 999)
  }
