package scholarchain.hadoop

import munit.FunSuite
import scholarchain.hadoop.link.{
  BlockingKeyJob,
  CandidateJoinJob,
  ExactIdentifierIndexJob,
  ExactIdentifierJoinJob
}
import scholarchain.core.model.*
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.wire.Wire
import scholarchain.hadoop.common.{OutputLayout, RunContext}
import scholarchain.hadoop.dblp.DblpExtractJob
import scholarchain.hadoop.link.LinkJobSupport
import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, MultipleInputs, TextInputFormat}
import java.nio.file.{Files, Paths}
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

class LinkJobsSuite extends FunSuite:
  test("J04 submits the recursive work inventory independently of job properties") {
    import HadoopTestSupport.*
    val dir = tempDir("exact-join-recursive-inventory")
    val index = Files.createDirectory(dir.resolve("index"))
    val works = Files.createDirectory(dir.resolve("works"))
    val part = Files.createDirectory(works.resolve("sub")).resolve("part.gz")
    Using.resource(new java.util.zip.GZIPOutputStream(Files.newOutputStream(part))) { stream =>
      stream.write("malformed\n".getBytes(java.nio.charset.StandardCharsets.UTF_8))
    }
    val conf = localConf(dir)
    conf.setBoolean(RunContext.StageKey, true)
    conf.set(FileInputFormat.INPUT_DIR_RECURSIVE, "${scholarchain.stage}")
    conf.setBoolean(FileInputFormat.INPUT_DIR_NONRECURSIVE_IGNORE_SUBDIRS, true)
    val spec = LinkJobSupport.Spec(
      new Path(index.toUri),
      new Path(dir.resolve("out").toUri),
      "dblp",
      "sample",
      "test",
      1,
      IdHash.textHash("cfg"),
      inputFingerprint = IdHash.textHash("")
    )
    val sourceRun = "run:0123456789abcdef0123456789abcdef"
    def run(at: LinkJobSupport.Spec, selector: java.nio.file.Path) =
      ExactIdentifierJoinJob.run(
        at,
        conf,
        Some(
          ExactIdentifierJoinJob.AuthorWorks(
            Vector(new Path(selector.toUri)),
            IdHash.textHash("malformed\n"),
            Vector(sourceRun -> spec.snapshotId)
          )
        )
      )
    def manifest(stage: Path): RunManifest =
      Wire
        .readValidated[RunManifest](
          Files.readString(Paths.get(new Path(stage, "_run-manifest.json").toUri))
        )
        .fold(e => fail(e.message), identity)
    def subjectArtifacts(at: LinkJobSupport.Spec, result: LinkJobSupport.Result) =
      val join = manifest(result.jobDir)
      val stage = OutputLayout(at.outputBase, at.snapshotId, join.inputRunIds.last)
        .jobDir(ExactIdentifierJoinJob.SubjectStage)
      val rejects = sortedPartLines(Paths.get(new Path(stage, "rejects").toUri))
      val counters = Files.readString(Paths.get(new Path(stage, "_counters.json").toUri))
      (manifest(stage), rejects, counters)

    val exact = run(spec, part)
    val warm = run(spec, works)
    val coldSpec = spec.copy(outputBase = new Path(dir.resolve("cold").toUri))
    val cold = run(coldSpec, works)
    assert(!exact.skipped)
    assert(warm.skipped)
    assert(!cold.skipped)
    assertEquals(warm.runId, exact.runId)
    assertEquals(cold.runId, exact.runId)
    val (subject, rejects, counters) = subjectArtifacts(spec, exact)
    assertEquals(rejects.size, 1)
    assertEquals(ujson.read(counters)("INPUT_RECORDS").num, 1.0)
    assertEquals(ujson.read(counters)("REJECTS_WRITTEN").num, 1.0)
    val reject = Wire.readValidated[RejectRecord](rejects.head).fold(e => fail(e.message), identity)
    assertEquals(reject.inputLocation, s"${new Path(part.toUri)}@0")
    assertEquals(reject.provenance.runId, subject.runId)
    assertEquals(subjectArtifacts(spec, warm), (subject, rejects, counters))
    assertEquals(subjectArtifacts(coldSpec, cold), (subject, rejects, counters))
  }

  test("J04 cold and warm runs preserve the selected reject location and identity") {
    import HadoopTestSupport.*
    val dir = tempDir("exact-join-replay-location")
    val indexDir = Files.createDirectory(dir.resolve("index"))
    val worksDir = Files.createDirectory(dir.resolve("base"))
    val alternateDir = Files.createDirectory(dir.resolve("alternate"))
    val original = worksDir.resolve("part-a.gz")
    Using.resource(new java.util.zip.GZIPOutputStream(Files.newOutputStream(original))) { stream =>
      stream.write("malformed\n".getBytes(java.nio.charset.StandardCharsets.UTF_8))
    }
    val alternate = Files.createLink(alternateDir.resolve("part-a.gz"), original)
    def fingerprint(path: java.nio.file.Path) =
      val digest = java.security.MessageDigest.getInstance("SHA-256")
      val hex = java.util.HexFormat.of().formatHex(digest.digest(Files.readAllBytes(path)))
      IdHash.textHash(s"${path.getFileName}:$hex")
    val declaredFingerprint = fingerprint(original)
    assertEquals(declaredFingerprint, fingerprint(alternate))
    val sourceRun = "run:0123456789abcdef0123456789abcdef"
    val conf = localConf(dir)
    conf.set("mapreduce.job.name", "base")
    conf.set(RunContext.StageKey, "base")
    conf.set("j04.test.selector", "${mapreduce.job.name}")
    val spec = LinkJobSupport.Spec(
      new Path(indexDir.toUri),
      new Path(dir.resolve("out").toUri),
      "dblp",
      "sample",
      "test",
      1,
      IdHash.textHash("cfg"),
      inputFingerprint = IdHash.textHash("")
    )
    def run(at: LinkJobSupport.Spec, input: Path) =
      val selection = ExactIdentifierJoinJob.AuthorWorks(
        Vector(input),
        declaredFingerprint,
        Vector(sourceRun -> spec.snapshotId)
      )
      ExactIdentifierJoinJob.run(at, conf, Some(selection))
    def manifest(stage: Path): RunManifest = Wire
      .readValidated[RunManifest](
        Files.readString(Paths.get(new Path(stage, "_run-manifest.json").toUri))
      )
      .fold(e => fail(e.message), identity)
    def subjectArtifacts(at: LinkJobSupport.Spec, result: LinkJobSupport.Result) =
      val join = manifest(result.jobDir)
      val stage = OutputLayout(at.outputBase, at.snapshotId, join.inputRunIds.last)
        .jobDir(ExactIdentifierJoinJob.SubjectStage)
      val lines = sortedPartLines(Paths.get(new Path(stage, "rejects").toUri))
      assertEquals(lines.size, 1)
      val reject = Wire.readValidated[RejectRecord](lines.head).fold(e => fail(e.message), identity)
      val subject = manifest(stage)
      assertEquals(reject.provenance.runId, subject.runId)
      (subject, reject)

    val originalRun = run(spec, new Path(worksDir.toUri))
    val (originalManifest, originalReject) = subjectArtifacts(spec, originalRun)
    val alternatePath = new Path(alternateDir.toUri)
    val warmRun = run(spec, alternatePath)
    val (warmManifest, warmReject) = subjectArtifacts(spec, warmRun)
    val coldSpec = spec.copy(outputBase = new Path(dir.resolve("cold").toUri))
    val coldRun = run(coldSpec, alternatePath)
    val (coldManifest, coldReject) = subjectArtifacts(coldSpec, coldRun)
    assertEquals(originalReject.inputLocation, s"${new Path(original.toUri)}@0")
    assertEquals(coldReject.inputLocation, s"${new Path(alternate.toUri)}@0")
    assertEquals(warmReject, coldReject, s"warm run skipped=${warmRun.skipped}")
    assertNotEquals(originalReject.rejectId, coldReject.rejectId)
    assertNotEquals(
      originalReject.provenance.sourceRecordIds,
      coldReject.provenance.sourceRecordIds
    )
    assertNotEquals(originalRun.runId, coldRun.runId)
    assertEquals(warmRun.runId, coldRun.runId)
    assert(!warmRun.skipped)
    assertEquals(warmManifest, coldManifest)
    assertEquals(coldManifest.parameters("authorWorkFingerprint"), declaredFingerprint)
    val indexLocations = "indexLocationsFingerprint"
    val workLocations = "authorWorkLocationsFingerprint"
    assertEquals(
      originalManifest.parameters(indexLocations),
      coldManifest.parameters(indexLocations)
    )
    assertNotEquals(
      originalManifest.parameters(workLocations),
      coldManifest.parameters(workLocations)
    )
    val coldJoin = manifest(coldRun.jobDir)
    Vector(indexLocations, workLocations).foreach { key =>
      assertEquals(coldManifest.parameters(key), coldJoin.parameters(key))
    }
    val replay = run(spec, new Path(alternatePath, "part-[a].gz"))
    assert(replay.skipped)
    assertEquals(subjectArtifacts(spec, replay), (coldManifest, coldReject))

    val jobName = s"${ExactIdentifierJoinJob.SubjectStage} ${originalManifest.runId}"
    Vector(jobName, ExactIdentifierJoinJob.SubjectStage).foreach { name =>
      val renamed = Files.createDirectory(dir.resolve(name))
      Files.createLink(renamed.resolve(original.getFileName), original)
    }
    def outcome(at: LinkJobSupport.Spec, attempt: Try[LinkJobSupport.Result]): String =
      attempt.fold(
        _.getMessage,
        result =>
          val (subject, reject) = subjectArtifacts(at, result)
          s"skipped=${result.skipped}, run=${subject.runId}, location=${reject.inputLocation}, " +
            s"reject=${reject.rejectId}, evidence=${reject.provenance.sourceRecordIds}"
      )
    def refused(attempt: Try[LinkJobSupport.Result]): Boolean =
      attempt.failed.toOption.exists(e =>
        e.isInstanceOf[IllegalArgumentException] && e.getMessage.contains("configuration variables")
      )
    val variableSelectors = Vector(
      "stage" -> "${scholarchain.stage}",
      "job-name" -> "${mapreduce.job.name}",
      "indirect" -> "${j04.test.selector}"
    )
    val trials = variableSelectors.map { (name, selector) =>
      val path = new Path(new Path(dir.toUri), selector)
      val out = dir.resolve(s"$name-cold")
      val cold = spec.copy(outputBase = new Path(out.toUri))
      (selector, out, cold, Try(run(spec, path)), Try(run(cold, path)))
    }
    trials.foreach { (selector, out, coldSpec, warm, cold) =>
      assert(
        refused(warm) && refused(cold),
        s"$selector: warm: ${outcome(spec, warm)}; cold: ${outcome(coldSpec, cold)}"
      )
      assert(!Files.exists(out))
    }
    val variableIndex = spec.copy(input = new Path(new Path(dir.toUri), "${mapreduce.job.name}"))
    assert(refused(Try(ExactIdentifierJoinJob.run(variableIndex, conf))))
  }

  test("local exact join retains conflicting Crossref native assertions") {
    import HadoopTestSupport.*
    val dir = tempDir("crossref-conflict")
    val prov = Provenance(
      SourceType.Crossref,
      Vector("10.1234/native"),
      Some("snapshot:crossref:sample"),
      "run:0123456789abcdef0123456789abcdef",
      Some("test-v1"),
      None
    )
    val native =
      ExactIdentifierKey(ExactIdType.Doi, "10.1234/native", "work:doi:10.1234/native", prov)
    val data = Vector(native, native.copy(idValue = "10.1234/other"))
      .map(Wire.write(_))
      .mkString("\n") + "\n"
    val input = dir.resolve("keys.jsonl")
    Files.writeString(input, data)
    val spec = LinkJobSupport.Spec(
      new Path(input.toUri),
      new Path(dir.resolve("out").toUri),
      "crossref",
      "sample",
      "test",
      1,
      IdHash.textHash("cfg"),
      inputFingerprint = IdHash.textHash(data)
    )
    val result = ExactIdentifierJoinJob.run(spec, localConf(tempDir("conflict-job")))
    val paths = Files.walk(dir.resolve("out"))
    val conflicts = try
      paths
        .iterator()
        .asScala
        .toVector
        .filter(_.getFileName.toString == "conflicts")
        .flatMap(sortedPartLines)
    finally paths.close()
    assertEquals(conflicts.size, 2)
    assertEquals(
      conflicts
        .map(x => Wire.readValidated[ExactIdentifierKey](x).toOption.get)
        .map(_.idValue)
        .toSet,
      Set("10.1234/native", "10.1234/other")
    )
    val subject = Files.walk(dir.resolve("out"))
    val counterFiles = try
      subject
        .iterator()
        .asScala
        .toVector
        .filter(_.getFileName.toString == "J04-subject-conflicts")
    finally subject.close()
    assertEquals(counterFiles.size, 1)
    val counters = ujson.read(Files.readString(counterFiles.head.resolve("_counters.json")))
    assertEquals(counters("CONFLICT_RECORDS").num, 2.0)
    val manifest = ujson.read(Files.readString(counterFiles.head.resolve("_run-manifest.json")))
    assertEquals(manifest("parameters")("policyVersion").str, "exact-join-v4")
    assertEquals(sortedPartLines(Paths.get(result.jobDir.toUri).resolve("matches")).size, 0)
  }
  test("local exact join does not match a false Crossref native DOI") {
    import HadoopTestSupport.*
    val dir = tempDir("crossref-native")
    val prov = Provenance(
      SourceType.Crossref,
      Vector("10.1234/native"),
      Some("snapshot:crossref:sample"),
      "run:0123456789abcdef0123456789abcdef",
      Some("test-v1"),
      None
    )
    val falseKey =
      ExactIdentifierKey(ExactIdType.Doi, "10.1234/other", "work:doi:10.1234/native", prov)
    val other = falseKey.copy(
      subjectId = "work:doi:10.1234/other",
      provenance = prov.copy(sourceRecordIds = Vector("10.1234/other"))
    )
    val data = Vector(falseKey, other).map(Wire.write(_)).mkString("\n") + "\n"
    val input = dir.resolve("keys.jsonl")
    Files.writeString(input, data)
    val spec = LinkJobSupport.Spec(
      new Path(input.toUri),
      new Path(dir.resolve("out").toUri),
      "crossref",
      "sample",
      "test",
      1,
      IdHash.textHash("cfg"),
      inputFingerprint = IdHash.textHash(data)
    )
    val result = ExactIdentifierJoinJob.run(spec, localConf(tempDir("crossref-job")))
    assertEquals(sortedPartLines(Paths.get(result.jobDir.toUri).resolve("matches")).size, 0)
    val paths = Files.walk(dir.resolve("out"))
    val unresolved = try
      paths
        .iterator()
        .asScala
        .toVector
        .filter(_.getFileName.toString == "unresolved")
        .flatMap(sortedPartLines)
    finally paths.close()
    assertEquals(unresolved.size, 1)
    assertEquals(Wire.readValidated[ExactIdentifierKey](unresolved.head).toOption.get, falseKey)
  }

  test("exact subject conflicts retain both distinct asserted values") {
    val p = Provenance(
      SourceType.Dblp,
      Vector("journals/x/1"),
      Some("snapshot:dblp:sample"),
      "run:0123456789abcdef0123456789abcdef",
      Some("test-v1"),
      None
    )
    val a = ExactIdentifierKey(ExactIdType.Doi, "10.1234/a", "work:dblp:journals/x/1", p)
    val b = a.copy(idValue = "10.1234/b")
    val r = ExactIdentifierJoinJob.classify(Vector(a, a, b))
    assertEquals(r._1.size, 0)
    assertEquals(r._2.toSet, Set(a, b))
    assertEquals(r._3, 1)
  }

  test("oversize candidate blocks are not partially expanded") {
    assertEquals(CandidateJoinJob.pairIndices(4, 3).size, 0)
    assertEquals(CandidateJoinJob.pairIndices(3, 3).size, 3)
  }

  test("blocking uses separate broad and fallback keys") {
    val keys = BlockingKeyJob.titleKeys("graph data systems", Some(2020), Some("venue:dblp/a"))
    assert(keys.exists(_._1 == BlockSource.TitleToken))
    assert(keys.exists(_._1 == BlockSource.TitleYear))
  }

  test("J03 to J04 links verified authors and defers a mention with another work's provenance") {
    import HadoopTestSupport.*
    val dir = tempDir("p04-b8")
    val upstream = "run:0123456789abcdef0123456789abcdef"
    def work(native: String, claimedPublication: String): WorkRecord =
      val workProvenance = Provenance(
        SourceType.Dblp,
        Vector(native),
        Some("snapshot:dblp:sample"),
        upstream,
        Some("test-v1"),
        None
      )
      val workId = s"work:dblp:$native"
      val author = AuthorMention(
        StableIds.mentionId(SourceType.Dblp, native, 0),
        workId,
        0,
        "A Researcher",
        "a researcher",
        Some("0000-0002-1825-0097"),
        None,
        None,
        Vector.empty,
        workProvenance.copy(sourceRecordIds = Vector(claimedPublication))
      )
      WorkRecord(
        workId,
        SourceType.Dblp,
        native,
        "Example",
        "example",
        None,
        None,
        Option.when(native != "journals/x/2")("10.1234/control"),
        None,
        Vector(author),
        None,
        workProvenance
      )
    val poisoned = work("journals/x/2", "journals/x/1")
    val left = work("journals/x/3", "journals/x/3")
    val right = work("journals/x/4", "journals/x/4")
    val text = Vector(poisoned, left, right).map(Wire.write(_)).mkString("\n") + "\n"
    val works = dir.resolve("works.jsonl")
    Files.writeString(works, text)
    val digest = IdHash.textHash("cfg")
    val index = ExactIdentifierIndexJob.run(
      ExactIdentifierIndexJob.Spec(
        new Path(works.toUri),
        new Path(dir.resolve("index-out").toUri),
        "dblp",
        "sample",
        "test",
        1,
        digest,
        inputRunIds = Vector(upstream),
        inputFingerprint = IdHash.textHash(text)
      ),
      localConf(dir)
    )
    val indexDir = new Path(index.jobDir, "index")
    val keys = sortedPartLines(Paths.get(indexDir.toUri))
    assertEquals(keys.size, 5)
    val out = dir.resolve("out")
    val args = Array(
      "--input",
      indexDir.toString,
      "--output-base",
      out.toUri.toString,
      "--dataset-id",
      "dblp",
      "--snapshot-label",
      "sample",
      "--code-version",
      "test",
      "--config-version",
      "1",
      "--config-digest",
      digest,
      "--input-run-id",
      index.runId,
      "--input-fingerprint",
      IdHash.textHash(keys.mkString("\n")),
      "--author-work-input",
      works.toUri.toString,
      "--author-work-fingerprint",
      IdHash.textHash(text),
      "--author-work-run-ids",
      upstream,
      "--author-work-snapshot-ids",
      "snapshot:dblp:sample"
    )
    ExactIdentifierJoinJob.main(args)
    def stage(name: String) = Using.resource(Files.walk(out)) { paths =>
      paths.iterator().asScala.find(_.getFileName.toString == name).get
    }
    val subject = stage("J04-subject-conflicts")
    val joined = stage("J04-exact-identifier-join")
    def records[T: scholarchain.core.wire.RecordCodec: scholarchain.core.validation.Validator](
        stage: java.nio.file.Path,
        name: String
    ): Vector[T] = sortedPartLines(stage.resolve(name))
      .map(s => Wire.readValidated[T](s).fold(e => fail(e.message), identity))
    val matches = records[MatchCandidate](joined, "matches")
    assertEquals(matches.map(_.kind).toSet, Set(CandidateKind.Work, CandidateKind.Researcher))
    assertEquals(matches.size, 2)
    val candidate = matches.find(_.kind == CandidateKind.Researcher).get
    assertEquals(
      Set(candidate.leftSourceRecordId, candidate.rightSourceRecordId),
      Set("journals/x/3", "journals/x/4")
    )
    assertEquals(
      Set(candidate.leftId, candidate.rightId),
      Set(left.authors.head.mentionId, right.authors.head.mentionId)
    )
    val deferred = records[ExactIdentifierKey](subject, "deferred")
    assertEquals(deferred.map(_.subjectId), Vector(poisoned.authors.head.mentionId))
    assertEquals(deferred.head.provenance.sourceRecordIds, Vector("journals/x/1"))
    assertEquals(records[RejectRecord](subject, "rejects").size, 1)
    val counters = ujson.read(Files.readString(subject.resolve("_counters.json")))
    assertEquals(counters("INPUT_RECORDS").num, 8.0)
    assertEquals(counters("ACCEPTED_RECORDS").num, 7.0)
    assertEquals(counters("REJECTED_RECORDS").num, 1.0)
    assertEquals(counters("DEFERRED_MENTION_ASSERTIONS").num, 1.0)
    assertEquals(counters("VERIFIED_MENTION_ASSERTIONS").num, 2.0)
    val manifest = Wire
      .readValidated[RunManifest](Files.readString(subject.resolve("_run-manifest.json")))
      .fold(e => fail(e.message), identity)
    assertEquals(manifest.inputRunIds.toSet, Set(index.runId, upstream))
    assertEquals(manifest.inputSnapshotIds, Vector("snapshot:dblp:sample"))
    assertEquals(manifest.parameters("authorWorkFingerprint"), IdHash.textHash(text))
    assertEquals(manifest.parameters("authorWorkInventoryVersion"), "1")

    val baseSpec = LinkJobSupport.parse(args)
    val lineage = Vector(upstream -> "snapshot:dblp:sample")
    val selection = ExactIdentifierJoinJob.AuthorWorks(
      Vector(new Path(works.toUri)),
      IdHash.textHash(text),
      lineage
    )
    val replay = ExactIdentifierJoinJob.run(baseSpec, localConf(dir), Some(selection))
    assert(replay.skipped)
    assertEquals(Paths.get(replay.jobDir.toUri), joined)

    val subsetFile = dir.resolve("subset.jsonl")
    val subsetText = Wire.write(left) + "\n"
    Files.writeString(subsetFile, subsetText)
    val subset = selection.copy(
      inputs = Vector(new Path(subsetFile.toUri)),
      fingerprint = IdHash.textHash(subsetText)
    )
    val inheritedConf = localConf(dir)
    inheritedConf.set(
      MultipleInputs.DIR_FORMATS,
      s"${new Path(works.toUri)};${classOf[TextInputFormat].getName}"
    )
    inheritedConf.set(
      MultipleInputs.DIR_MAPPERS,
      s"${new Path(works.toUri)};${classOf[ExactIdentifierJoinJob.AuthorWorkMapper].getName}"
    )
    val result = ExactIdentifierJoinJob.run(baseSpec, inheritedConf, Some(subset))
    assertNotEquals(result.runId, replay.runId)
    assertEquals(
      records[MatchCandidate](Paths.get(result.jobDir.toUri), "matches").map(_.kind),
      Vector(CandidateKind.Work)
    )

    val parts = Files.createDirectory(dir.resolve("author-works"))
    def writePart(name: String, work: WorkRecord) =
      val path = parts.resolve(name)
      Using.resource(new java.util.zip.GZIPOutputStream(Files.newOutputStream(path))) { stream =>
        stream.write((Wire.write(work) + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8))
      }
      path
    val partA = writePart("part-a.gz", left)
    val partB = writePart("part-b.gz", right)
    val fingerprint = IdHash.textHash(
      Vector(partA, partB)
        .map(p =>
          p.getFileName.toString + ":" + java.util.HexFormat
            .of()
            .formatHex(
              java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p))
            )
        )
        .mkString("\n")
    )
    val directory = new Path(parts.toUri)
    val part = new Path(partA.toUri)
    val unique = selection.copy(inputs = Vector(directory), fingerprint = fingerprint)
    val overlap = unique.copy(inputs = Vector(directory, part))
    val controlSpec = baseSpec.copy(maxBlockSize = 2)
    val control = ExactIdentifierJoinJob.run(controlSpec, localConf(dir), Some(unique))
    val controlMatches = Paths.get(control.jobDir.toUri).resolve("matches")
    assertEquals(records[MatchCandidate](controlMatches.getParent, "matches").size, 2)
    val freshOut = dir.resolve("fresh")
    val freshSpec = controlSpec.copy(outputBase = new Path(freshOut.toUri))
    val warmAttempt = Try(ExactIdentifierJoinJob.run(controlSpec, localConf(dir), Some(overlap)))
    val freshAttempt = Try(ExactIdentifierJoinJob.run(freshSpec, localConf(dir), Some(overlap)))
    def outcome(attempt: Try[LinkJobSupport.Result]) = attempt.fold(
      e => e.getMessage,
      r =>
        s"skipped=${r.skipped}, matches=${records[MatchCandidate](Paths.get(r.jobDir.toUri), "matches").size}"
    )
    def assertOverlap(attempt: Try[LinkJobSupport.Result], observed: => String): Unit =
      assert(
        attempt.failed.toOption.exists(e =>
          e.isInstanceOf[IllegalArgumentException] && e.getMessage.contains(
            "overlapping J04 inputs"
          )
        ),
        observed
      )
    val observed = s"fresh: ${outcome(freshAttempt)}; warm: ${outcome(warmAttempt)}"
    assertOverlap(freshAttempt, observed)
    assertOverlap(warmAttempt, observed)
    assert(!Files.exists(freshOut))
    val directoryAlias = Files.createSymbolicLink(dir.resolve("alias-works"), parts)
    val hardLink = Files.createLink(dir.resolve("duplicate-a.gz"), partA)
    val pattern = new Path(directory, "part-*.gz")
    Vector(pattern, new Path(directoryAlias.toUri), new Path(hardLink.toUri), indexDir).foreach {
      ambiguous =>
        val attempt = Try(
          ExactIdentifierJoinJob.run(
            controlSpec,
            localConf(dir),
            Some(unique.copy(inputs = Vector(directory, ambiguous)))
          )
        )
        assertOverlap(attempt, s"$ambiguous: ${outcome(attempt)}")
    }
    val replayByPart = ExactIdentifierJoinJob.run(
      controlSpec,
      localConf(dir),
      Some(unique.copy(inputs = Vector(new Path(partB.toUri), part)))
    )
    assert(replayByPart.skipped)
    assertEquals(replayByPart.runId, control.runId)
    val disjoint = ExactIdentifierJoinJob.run(
      freshSpec,
      localConf(dir),
      Some(unique.copy(inputs = Vector(new Path(partB.toUri), new Path(directory, "part-[a].gz"))))
    )
    assertEquals(disjoint.runId, control.runId)
    assertEquals(
      sortedPartLines(Paths.get(disjoint.jobDir.toUri).resolve("matches")),
      sortedPartLines(controlMatches)
    )
  }

  test("local exact join isolates conflicts and emits valid exact candidates") {
    import HadoopTestSupport.*
    val dir = tempDir("exact-join")
    val conf = localConf(dir)
    val p = Provenance(
      SourceType.Dblp,
      Vector("journals/x/1"),
      Some("snapshot:dblp:sample"),
      "run:0123456789abcdef0123456789abcdef",
      Some("test-v1"),
      None
    )
    def e(subject: String, doi: String) =
      ExactIdentifierKey(
        ExactIdType.Doi,
        doi,
        "work:dblp:journals/x/" + subject,
        p.copy(sourceRecordIds = Vector("journals/x/" + subject))
      )
    val mention2 = scholarchain.core.ids.StableIds.mentionId(SourceType.Dblp, "journals/x/2", 0)
    val mention3 = scholarchain.core.ids.StableIds.mentionId(SourceType.Dblp, "journals/x/3", 0)
    val deferredKeys = Vector(
      ExactIdentifierKey(ExactIdType.Orcid, "0000-0002-1825-0097", mention2, p),
      ExactIdentifierKey(
        ExactIdType.Orcid,
        "0000-0002-1825-0097",
        mention3,
        p.copy(sourceRecordIds = Vector("journals/x/3"))
      )
    )
    val keys = Vector(
      e("1", "10.1234/a"),
      e("1", "10.1234/b"),
      e("2", "10.1234/c"),
      e("3", "10.1234/c"),
      e("4", "10.1234/d"),
      e("5", "10.1234/d"),
      e("4", "10.1234/d").copy(idType = ExactIdType.Arxiv, idValue = "2401.12345"),
      e("5", "10.1234/d").copy(idType = ExactIdType.Arxiv, idValue = "2401.12346"),
      e("6", "10.1234/e").copy(provenance = p),
      e("7", "10.1234/e"),
      e("8", "10.1234/f").copy(provenance =
        p.copy(sourceRecordIds = Vector("journals/x/8", "journals/x/other"))
      )
    ) ++ deferredKeys
    val in = dir.resolve("in.jsonl")
    Files.writeString(in, keys.map(Wire.write(_)).mkString("\n") + "\n")
    val spec = LinkJobSupport.Spec(
      new Path(in.toUri),
      new Path(dir.resolve("out").toUri),
      "dblp",
      "sample",
      "test",
      1,
      IdHash.textHash("cfg"),
      reducers = 2,
      inputFingerprint = IdHash.textHash(keys.map(Wire.write(_)).mkString("\n"))
    )
    val result = ExactIdentifierJoinJob.run(spec, conf)
    val matches = sortedPartLines(Paths.get(result.jobDir.toUri).resolve("matches"))
    assertEquals(matches.size, 1)
    val candidate =
      Wire.readValidated[MatchCandidate](matches.head).fold(e => fail(e.message), identity)
    assertEquals(candidate.blockSource, BlockSource.ExactIdentifier)
    assertEquals(candidate.leftSourceRecordId, "journals/x/2")
    assertEquals(candidate.rightSourceRecordId, "journals/x/3")
    assertEquals(candidate.kind, CandidateKind.Work)
    val conflicts = sortedPartLines(Paths.get(result.jobDir.toUri).resolve("conflicts"))
    assertEquals(conflicts.size, 1)
    val conflict = Wire
      .read[scholarchain.hadoop.link.ExactPairConflict](conflicts.head)
      .fold(e => fail(e.message), identity)
    assertEquals(conflict.left.size, 2)
    assertEquals(conflict.right.size, 2)
    val conflictDirs = Files
      .walk(dir.resolve("out"))
      .toArray
      .map(_.asInstanceOf[java.nio.file.Path])
      .filter(_.getFileName.toString == "conflicts")
    assertEquals(conflictDirs.toVector.flatMap(sortedPartLines).size, 3)
    val unresolvedDirs = Files
      .walk(dir.resolve("out"))
      .toArray
      .map(_.asInstanceOf[java.nio.file.Path])
      .filter(_.getFileName.toString == "unresolved")
    val unresolved = unresolvedDirs.toVector.flatMap(sortedPartLines)
    assertEquals(unresolved.size, 2)
    assertEquals(
      unresolved.map(s => Wire.readValidated[ExactIdentifierKey](s).toOption.get).toSet,
      Set(keys(8), keys(10))
    )
    val deferredDir = Files
      .walk(dir.resolve("out"))
      .toArray
      .map(_.asInstanceOf[java.nio.file.Path])
      .find(_.getFileName.toString == "deferred")
      .get
    val deferred = sortedPartLines(deferredDir)
      .map(s => Wire.readValidated[ExactIdentifierKey](s).fold(e => fail(e.message), identity))
    assertEquals(deferred.size, 2)
    assertEquals(deferred.toSet, deferredKeys.toSet)
    val counters = Files.readString(deferredDir.getParent.resolve("_counters.json"))
    assert(counters.contains("\"DEFERRED_MENTION_ASSERTIONS\": 2"))
    assert(ExactIdentifierJoinJob.run(spec, conf).skipped)
  }

  test("local J05 and J06 consume J01 works and emit validated candidates") {
    import HadoopTestSupport.*
    val dir = tempDir("candidate-jobs")
    val conf = localConf(dir)
    val digest = IdHash.textHash("cfg")
    val output = new Path(dir.resolve("out").toUri)
    val j01 = DblpExtractJob.run(
      DblpExtractJob
        .Spec(new Path(sampleXml.toUri), output, "dblp", "sample", "test", 1, digest, reducers = 1),
      conf
    )
    val spec = LinkJobSupport.Spec(
      new Path(j01.jobDir, "works"),
      output,
      "dblp",
      "sample",
      "test",
      1,
      digest,
      Vector(j01.runId),
      reducers = 2,
      maxBlockSize = 100,
      inputFingerprint = IdHash.textHash(j01.runId + "/works")
    )
    val blocks = BlockingKeyJob.run(spec, conf)
    val candidates = CandidateJoinJob.run(
      spec.copy(
        input = new Path(blocks.jobDir, "blocks"),
        inputRunIds = Vector(blocks.runId),
        inputFingerprint = IdHash.textHash(blocks.runId + "/blocks")
      ),
      conf
    )
    val lines = sortedPartLines(Paths.get(candidates.jobDir.toUri).resolve("candidates"))
    assert(lines.nonEmpty)
    assert(lines.forall(Wire.readValidated[MatchCandidate](_).isRight))
    val other = CandidateJoinJob.run(
      spec.copy(
        input = new Path(blocks.jobDir, "blocks"),
        inputRunIds = Vector(blocks.runId),
        inputFingerprint = IdHash.textHash(blocks.runId + "/blocks"),
        outputBase = new Path(dir.resolve("other").toUri),
        reducers = 1
      ),
      conf
    )
    assertEquals(other.runId, candidates.runId)
    assertEquals(sortedPartLines(Paths.get(other.jobDir.toUri).resolve("candidates")), lines)
    assertEquals(blocks.counters.toMap.apply("INPUT_RECORDS"), 24L)
    assertEquals(blocks.counters.toMap.apply("REJECTED_RECORDS"), 0L)
    assert(
      CandidateJoinJob
        .run(
          spec.copy(
            input = new Path(blocks.jobDir, "blocks"),
            inputRunIds = Vector(blocks.runId),
            inputFingerprint = IdHash.textHash(blocks.runId + "/blocks")
          ),
          conf
        )
        .skipped
    )
    val entries = sortedPartLines(Paths.get(blocks.jobDir.toUri).resolve("blocks"))
    val oversizeInput = dir.resolve("oversize.jsonl")
    Files.writeString(oversizeInput, (Vector.fill(3)(entries.head) :+ "{bad").mkString("\n") + "\n")
    val oversize = CandidateJoinJob.run(
      spec.copy(
        input = new Path(oversizeInput.toUri),
        inputRunIds = Vector(blocks.runId),
        maxBlockSize = 2,
        inputFingerprint = IdHash.textHash(entries.head + "/oversize")
      ),
      conf
    )
    assertEquals(oversize.counters.toMap.apply("OVERSIZE_BLOCKS"), 1L)
    assertEquals(sortedPartLines(Paths.get(oversize.jobDir.toUri).resolve("oversize")).size, 3)
    assertEquals(sortedPartLines(Paths.get(oversize.jobDir.toUri).resolve("candidates")).size, 0)
    val rejects = sortedPartLines(Paths.get(oversize.jobDir.toUri).resolve("rejects"))
    assertEquals(rejects.size, 1)
    assert(Wire.readValidated[RejectRecord](rejects.head).isRight)
  }

  test("selected input fingerprint separates two subsets of one upstream run") {
    import HadoopTestSupport.*
    val dir = tempDir("selection-identity")
    val conf = localConf(dir)
    val p = Provenance(
      SourceType.Dblp,
      Vector("journals/x/1"),
      Some("snapshot:dblp:sample"),
      "run:0123456789abcdef0123456789abcdef",
      Some("test-v1"),
      None
    )
    def work(n: Int) = WorkRecord(
      s"work:dblp:journals/x/$n",
      SourceType.Dblp,
      s"journals/x/$n",
      s"Paper $n",
      s"paper $n",
      None,
      None,
      None,
      None,
      Vector.empty,
      None,
      p.copy(sourceRecordIds = Vector(s"journals/x/$n"))
    )
    val a = Wire.write(work(1)) + "\n"
    val b = Wire.write(work(2)) + "\n"
    val inA = dir.resolve("a.jsonl"); val inB = dir.resolve("b.jsonl")
    Files.writeString(inA, a); Files.writeString(inB, b)
    val spec = LinkJobSupport.Spec(
      new Path(inA.toUri),
      new Path(dir.resolve("out").toUri),
      "dblp",
      "sample",
      "test",
      1,
      IdHash.textHash("cfg"),
      Vector("run:0123456789abcdef0123456789abcdef"),
      inputFingerprint = IdHash.textHash(a)
    )
    val first = BlockingKeyJob.run(spec, conf)
    val second = BlockingKeyJob.run(
      spec.copy(input = new Path(inB.toUri), inputFingerprint = IdHash.textHash(b)),
      conf
    )
    assertNotEquals(first.runId, second.runId)
    assert(!second.skipped)
    val lines = sortedPartLines(Paths.get(second.jobDir.toUri).resolve("blocks"))
    assert(lines.forall(_.contains("work:dblp:journals/x/2")))
  }

  test("source fallback recovers cross-source pairs from oversize common-name blocks") {
    import HadoopTestSupport.*
    val dir = tempDir("source-fallback")
    val conf = localConf(dir)
    def work(source: SourceType, n: Int): WorkRecord =
      val native = if source == SourceType.Dblp then s"journals/x/$n" else s"W$n"
      val dataset = if source == SourceType.Dblp then "dblp" else "openalex"
      val workId = scholarchain.core.ids.StableIds.workId(source, native).toOption.get
      val p = Provenance(
        source,
        Vector(native),
        Some(s"snapshot:$dataset:sample"),
        "run:0123456789abcdef0123456789abcdef",
        Some("test-v1"),
        None
      )
      val a = AuthorMention(
        scholarchain.core.ids.StableIds.mentionId(source, native, 0),
        workId,
        0,
        "J Smith",
        "j smith",
        None,
        None,
        None,
        Vector.empty,
        p
      )
      WorkRecord(
        workId,
        source,
        native,
        "Example",
        "example",
        None,
        None,
        None,
        None,
        Vector(a),
        None,
        p
      )
    val works = (1 to 51).map(work(SourceType.Dblp, _)) ++
      (1 to 50).map(work(SourceType.OpenAlex, _))
    val text = works.map(Wire.write(_)).mkString("\n") + "\n"
    val input = dir.resolve("works.jsonl")
    Files.writeString(input, text)
    val spec = LinkJobSupport.Spec(
      new Path(input.toUri),
      new Path(dir.resolve("out").toUri),
      "dblp",
      "sample",
      "test",
      1,
      IdHash.textHash("cfg"),
      maxBlockSize = 100,
      inputFingerprint = IdHash.textHash(text)
    )
    val blocks = BlockingKeyJob.run(spec, conf)
    val joined = CandidateJoinJob.run(
      spec.copy(
        input = new Path(blocks.jobDir, "blocks"),
        inputRunIds = Vector(blocks.runId),
        inputFingerprint = IdHash.textHash(blocks.runId + "/blocks")
      ),
      conf
    )
    val candidates = sortedPartLines(Paths.get(joined.jobDir.toUri).resolve("candidates"))
      .map(s => Wire.readValidated[MatchCandidate](s).fold(e => fail(e.message), identity))
      .filter(c => c.blockKey.startsWith("fallback:") && c.kind == CandidateKind.Researcher)
    assertEquals(candidates.size, 51 * 50)
    assert(candidates.forall(c => c.leftSource != c.rightSource))
    assertEquals(candidates.map(c => (c.leftId, c.rightId)).distinct.size, 51 * 50)
    assert(joined.counters.toMap.apply("OVERSIZE_BLOCKS") >= 2L)
  }
