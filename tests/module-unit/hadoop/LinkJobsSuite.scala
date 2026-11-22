package scholarchain.hadoop

import munit.FunSuite
import scholarchain.hadoop.link.{BlockingKeyJob, CandidateJoinJob, ExactIdentifierJoinJob}
import scholarchain.core.model.*
import scholarchain.core.ids.IdHash
import scholarchain.core.wire.Wire
import scholarchain.hadoop.dblp.DblpExtractJob
import scholarchain.hadoop.link.LinkJobSupport
import org.apache.hadoop.fs.Path
import java.nio.file.{Files, Paths}
import scala.jdk.CollectionConverters.*

class LinkJobsSuite extends FunSuite:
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
    assertEquals(manifest("parameters")("policyVersion").str, "exact-join-v3")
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

  test("P04-B8 verified author exact links retain publication provenance".ignore) {
    import HadoopTestSupport.*
    val dir = tempDir("p04-b8")
    val conf = localConf(dir)
    val keys = Vector("journals/x/2", "journals/x/3").map { native =>
      val p = Provenance(
        SourceType.Dblp,
        Vector(native),
        Some("snapshot:dblp:sample"),
        "run:0123456789abcdef0123456789abcdef",
        Some("test-v1"),
        None
      )
      ExactIdentifierKey(
        ExactIdType.Orcid,
        "0000-0002-1825-0097",
        scholarchain.core.ids.StableIds.mentionId(SourceType.Dblp, native, 0),
        p
      )
    }
    val input = dir.resolve("keys.jsonl")
    val text = keys.map(Wire.write(_)).mkString("\n") + "\n"
    Files.writeString(input, text)
    val spec = LinkJobSupport.Spec(
      new Path(input.toUri),
      new Path(dir.resolve("out").toUri),
      "dblp",
      "sample",
      "test",
      1,
      IdHash.textHash("cfg"),
      inputFingerprint = IdHash.textHash(text)
    )
    val result = ExactIdentifierJoinJob.run(spec, conf)
    val lines = sortedPartLines(Paths.get(result.jobDir.toUri).resolve("matches"))
    assertEquals(lines.size, 1)
    val candidate =
      Wire.readValidated[MatchCandidate](lines.head).fold(e => fail(e.message), identity)
    assertEquals(candidate.kind, CandidateKind.Researcher)
    assertEquals(
      Set(candidate.leftSourceRecordId, candidate.rightSourceRecordId),
      Set("journals/x/2", "journals/x/3")
    )
    val wrong = Vector(keys.head.copy(provenance = keys.last.provenance), keys.last)
    val wrongText = wrong.map(Wire.write(_)).mkString("\n") + "\n"
    val wrongInput = dir.resolve("wrong.jsonl")
    Files.writeString(wrongInput, wrongText)
    val wrongResult = ExactIdentifierJoinJob.run(
      spec.copy(input = new Path(wrongInput.toUri), inputFingerprint = IdHash.textHash(wrongText)),
      conf
    )
    assertEquals(sortedPartLines(Paths.get(wrongResult.jobDir.toUri).resolve("matches")).size, 0)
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
