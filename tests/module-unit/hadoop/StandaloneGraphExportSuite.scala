package scholarchain.hadoop

import java.nio.file.{Files, Paths}
import org.apache.hadoop.fs.Path
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.{CoauthorPairCandidateV3, MatchDecision, RejectRecord, Topic}
import scholarchain.core.wire.Wire
import scholarchain.hadoop.graphoutput.GraphCandidateExportJob

class StandaloneGraphExportSuite extends munit.FunSuite:
  import HadoopTestSupport.*

  test("only declared paths are read when the base configuration contains another input") {
    val work = tempDir("j09-inherited")
    val declared = work.resolve("declared.jsonl")
    val inherited = work.resolve("inherited.jsonl")
    val fixture = repoRoot.resolve("tests/module-unit/core/resources/wire/Topic.v1.json")
    val data = ujson.write(ujson.read(Files.readString(fixture))) + "\n"
    Files.writeString(declared, data)
    Files.writeString(inherited, "not a declared record\n")
    val conf = localConf(work)
    conf.set("mapreduce.input.fileinputformat.inputdir", new Path(inherited.toUri).toString)
    val spec = GraphCandidateExportJob.Spec(
      Vector(new Path(declared.toUri)),
      new Path(work.resolve("out").toUri),
      "export",
      "test",
      IdHash.textHash("configuration"),
      Vector.empty,
      IdHash.textHash(data),
      Vector("snapshot:openalex:2026-10-28")
    )
    val result = GraphCandidateExportJob.run(spec, conf)
    val counters = result.counters.toMap
    assertEquals(counters("INPUT_RECORDS"), 1L)
    assertEquals(counters("ACCEPTED_RECORDS"), 1L)
    assertEquals(counters.getOrElse("REJECTED_RECORDS", 0L), 0L)
    val dir = Paths.get(result.jobDir.toUri)
    assertEquals(partLines(dir.resolve("topics")).size, 1)
    assertEquals(partLines(dir.resolve("rejects")).size, 0)
    val manifest = ujson.read(Files.readString(dir.resolve("_run-manifest.json")))
    assertEquals(manifest("parameters")("policyVersion").str, "graph-export-v2")
    val oldParameters = spec.parameters.updated("policyVersion", "graph-export-v1")
    val oldRun = StableIds.runId(
      GraphCandidateExportJob.JobName,
      spec.codeVersion,
      1,
      spec.configDigest,
      spec.attempt,
      spec.inputSnapshotIds,
      spec.inputRunIds,
      oldParameters
    )
    assertNotEquals(spec.runId, oldRun)
    assertEquals(manifest("parameters")("inputFingerprint").str, IdHash.textHash(data))
    assertEquals(
      manifest("inputSnapshotIds").arr.map(_.str).toVector,
      Vector("snapshot:openalex:2026-10-28")
    )
  }

  test("standalone J09 exports typed input, rejects invalid lines and preserves time") {
    val work = tempDir("standalone-j09")
    val input = work.resolve("records.jsonl")
    def fixture(name: String) = ujson.read(
      Files.readString(
        repoRoot.resolve(s"tests/module-unit/core/resources/wire/$name.v1.json")
      )
    )
    val topic = fixture("Topic")
    val decision = fixture("MatchDecision")
    val pair = ujson.read(
      Files.readString(
        repoRoot.resolve(
          "tests/module-unit/core/resources/wire/CoauthorPairCandidate.v3.json"
        )
      )
    )
    def content = Vector(ujson.write(topic), ujson.write(decision), ujson.write(pair), "bad")
      .mkString("\n") + "\n"
    Files.writeString(input, content)
    val path = new Path(input.toUri)
    val spec = GraphCandidateExportJob.Spec(
      Vector(path),
      new Path(work.resolve("out").toUri),
      "export",
      "test",
      IdHash.textHash("configuration"),
      Vector("run:0123456789abcdef0123456789abcdef"),
      IdHash.textHash(content),
      Vector("snapshot:openalex:2026-10-28"),
      reducers = 2
    )
    val conf = localConf(work)
    val first = GraphCandidateExportJob.run(spec, conf)
    val dir = Paths.get(first.jobDir.toUri)
    val counters = first.counters.toMap
    assertEquals(counters("INPUT_RECORDS"), 4L)
    assertEquals(counters("ACCEPTED_RECORDS"), 3L)
    assertEquals(counters("REJECTED_RECORDS"), 1L)
    assertEquals(counters("REJECTS_WRITTEN"), 1L)
    assert(Wire.readValidated[Topic](partLines(dir.resolve("topics")).head).isRight)
    assert(
      Wire.readValidated[CoauthorPairCandidateV3](partLines(dir.resolve("pairs")).head).isRight
    )
    val exported = Wire
      .readValidated[MatchDecision](partLines(dir.resolve("decisions")).head)
      .fold(e => fail(e.message), identity)
    assertEquals(exported.decidedAt.toString, "2026-11-20T12:00:00Z")
    assert(Wire.readValidated[RejectRecord](partLines(dir.resolve("rejects")).head).isRight)
    val manifest = ujson.read(Files.readString(dir.resolve("_run-manifest.json")))
    assertEquals(
      manifest("inputSnapshotIds").arr.map(_.str).toVector,
      Vector("snapshot:openalex:2026-10-28")
    )
    assertEquals(manifest("parameters")("inputFingerprint").str, spec.fingerprint)
    assert(GraphCandidateExportJob.run(spec, conf).skipped)
    decision("decidedAt") = "2026-11-21T12:00:00Z"
    Files.writeString(input, content)
    val changed = spec.copy(fingerprint = IdHash.textHash(content))
    assertNotEquals(spec.runId, changed.runId)
    val second = GraphCandidateExportJob.run(changed, conf)
    assert(!second.skipped)
    val updated = Wire
      .readValidated[MatchDecision](
        partLines(Paths.get(second.jobDir.toUri).resolve("decisions")).head
      )
      .fold(e => fail(e.message), identity)
    assertEquals(updated.decidedAt.toString, "2026-11-21T12:00:00Z")
    assertNotEquals(
      spec.runId,
      spec.copy(inputSnapshotIds = Vector("snapshot:openalex:other")).runId
    )
    assertNotEquals(
      spec.runId,
      spec.copy(inputRunIds = Vector("run:ffffffffffffffffffffffffffffffff")).runId
    )
  }
