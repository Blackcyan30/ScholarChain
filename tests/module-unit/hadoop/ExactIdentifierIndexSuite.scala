package scholarchain.hadoop

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.hadoop.link.ExactIdentifierIndexJob
import scholarchain.hadoop.dblp.DblpExtractJob
import scholarchain.core.ids.IdHash
import scholarchain.core.wire.Wire
import org.apache.hadoop.fs.Path
import java.nio.file.{Files, Paths}

class ExactIdentifierIndexSuite extends FunSuite:
  test("work and author identifiers keep their source subjects") {
    val p = Provenance(
      SourceType.Dblp,
      Vector("journals/x/1"),
      Some("snapshot:dblp:sample"),
      "run:0123456789abcdef0123456789abcdef",
      Some("extract-v1"),
      None
    )
    val author = AuthorMention(
      "mention:0123456789abcdef0123456789abcdef",
      "work:dblp:journals/x/1",
      0,
      "A Smith",
      "a smith",
      Some("0000-0002-1825-0097"),
      None,
      None,
      Vector.empty,
      p
    )
    val work = WorkRecord(
      "work:dblp:journals/x/1",
      SourceType.Dblp,
      "journals/x/1",
      "Example",
      "example",
      Some(2020),
      None,
      Some("10.1234/example"),
      None,
      Vector(author),
      None,
      p
    )
    val keys = ExactIdentifierIndexJob.extract(work)
    assertEquals(
      keys.map(k => (k.idType, k.subjectId)).toSet,
      Set((ExactIdType.Doi, work.workId), (ExactIdType.Orcid, author.mentionId))
    )
    assert(keys.forall(_.provenance == p))
  }

  test("local J03 reads J01 sample and preserves valid identifier evidence") {
    import HadoopTestSupport.*
    val base = tempDir("j03-local")
    val conf = localConf(base)
    val digest = IdHash.textHash("cfg")
    val j01 = DblpExtractJob.run(
      DblpExtractJob.Spec(
        new Path(sampleXml.toUri),
        new Path(base.resolve("out").toUri),
        "dblp",
        "sample",
        "test",
        1,
        digest,
        reducers = 1
      ),
      conf
    )
    val spec = ExactIdentifierIndexJob.Spec(
      new Path(j01.jobDir, "works"),
      new Path(base.resolve("out").toUri),
      "dblp",
      "sample",
      "test",
      1,
      digest,
      Vector(j01.runId),
      inputFingerprint = IdHash.textHash(j01.runId + "/works")
    )
    val result = ExactIdentifierIndexJob.run(spec, conf)
    val counts = result.counters.toMap
    assertEquals(counts("INPUT_RECORDS"), 24L)
    assertEquals(counts("ACCEPTED_RECORDS"), 24L)
    val index = sortedPartLines(Paths.get(result.jobDir.toUri).resolve("index"))
    assert(index.nonEmpty)
    assert(index.forall(line => Wire.readValidated[ExactIdentifierKey](line).isRight))
    assert(ExactIdentifierIndexJob.run(spec, conf).skipped)
    val oneWork = sortedPartLines(Paths.get(j01.jobDir.toUri).resolve("works")).head
    val input = base.resolve("bad-input.jsonl")
    Files.writeString(input, oneWork + "\n{bad\n")
    val badResult =
      ExactIdentifierIndexJob.run(
        spec.copy(
          input = new Path(input.toUri),
          attempt = 2,
          inputFingerprint = IdHash.textHash(oneWork + "\n{bad\n")
        ),
        conf
      )
    val rejects = sortedPartLines(Paths.get(badResult.jobDir.toUri).resolve("rejects"))
    assertEquals(rejects.size, 1)
    assert(Wire.readValidated[RejectRecord](rejects.head).isRight)
  }

  test("native arxiv and crossref IDs are indexed when optional fields are empty") {
    import HadoopTestSupport.*
    val dir = tempDir("native-exact")
    val conf = localConf(dir)
    val cases = Vector(
      (SourceType.Arxiv, "arxiv", "2401.12345", ExactIdType.Arxiv),
      (SourceType.Crossref, "crossref", "10.1234/native", ExactIdType.Doi)
    )
    cases.foreach { (source, dataset, native, kind) =>
      val p = Provenance(
        source,
        Vector(native),
        Some(s"snapshot:$dataset:sample"),
        "run:0123456789abcdef0123456789abcdef",
        Some("test-v1"),
        None
      )
      val work = WorkRecord(
        scholarchain.core.ids.StableIds.workId(source, native).toOption.get,
        source,
        native,
        "Example",
        "example",
        None,
        None,
        None,
        None,
        Vector.empty,
        None,
        p
      )
      val line = Wire.write(work)
      val in = dir.resolve(dataset + ".jsonl")
      Files.writeString(in, line + "\n")
      val spec = ExactIdentifierIndexJob.Spec(
        new Path(in.toUri),
        new Path(dir.resolve("out").toUri),
        dataset,
        "sample",
        "test",
        1,
        IdHash.textHash("cfg"),
        inputFingerprint = IdHash.textHash(line + "\n")
      )
      val result = ExactIdentifierIndexJob.run(spec, conf)
      val lines = sortedPartLines(Paths.get(result.jobDir.toUri).resolve("index"))
      assertEquals(lines.size, 1)
      val key = Wire.readValidated[ExactIdentifierKey](lines.head).toOption.get
      assertEquals((key.idType, key.idValue), (kind, native))
      val conflicting = if source == SourceType.Crossref then work.copy(doi = Some("10.1234/other"))
      else work.copy(arxivId = Some("2401.12346"))
      val otherLine = Wire.write(conflicting)
      val otherInput = dir.resolve(dataset + "-conflict.jsonl")
      Files.writeString(otherInput, otherLine + "\n")
      val other = ExactIdentifierIndexJob.run(
        spec.copy(
          input = new Path(otherInput.toUri),
          inputFingerprint = IdHash.textHash(otherLine + "\n")
        ),
        conf
      )
      val ids = sortedPartLines(Paths.get(other.jobDir.toUri).resolve("index"))
        .map(s => Wire.readValidated[ExactIdentifierKey](s).toOption.get.idValue)
        .toSet
      val alternative = if source == SourceType.Crossref then "10.1234/other" else "2401.12346"
      assertEquals(ids, Set(native, alternative))
    }
  }

  test("empty J03 index is a valid input to J04") {
    import HadoopTestSupport.*
    val dir = tempDir("empty-exact")
    val conf = localConf(dir)
    val output = new Path(dir.resolve("out").toUri)
    val extracted = DblpExtractJob.run(
      DblpExtractJob.Spec(
        new Path(sampleXml.toUri),
        output,
        "dblp",
        "sample",
        "test",
        1,
        IdHash.textHash("cfg"),
        reducers = 1
      ),
      conf
    )
    val line = sortedPartLines(Paths.get(extracted.jobDir.toUri).resolve("works"))
      .find(s =>
        Wire.readValidated[WorkRecord](s).toOption.exists(_.workId == "work:dblp:conf/dac/1989")
      )
      .getOrElse(fail("sample work missing"))
    val in = dir.resolve("work.jsonl")
    Files.writeString(in, line + "\n")
    val index = ExactIdentifierIndexJob.run(
      ExactIdentifierIndexJob.Spec(
        new Path(in.toUri),
        output,
        "dblp",
        "sample",
        "test",
        1,
        IdHash.textHash("cfg"),
        inputFingerprint = IdHash.textHash(line + "\n")
      ),
      conf
    )
    assert(Files.isDirectory(Paths.get(index.jobDir.toUri).resolve("index")))
    val result = scholarchain.hadoop.link.ExactIdentifierJoinJob.run(
      scholarchain.hadoop.link.LinkJobSupport.Spec(
        new Path(index.jobDir, "index"),
        output,
        "dblp",
        "sample",
        "test",
        1,
        IdHash.textHash("cfg"),
        Vector(index.runId),
        inputFingerprint = IdHash.textHash(index.runId + "/index")
      ),
      conf
    )
    assertEquals(sortedPartLines(Paths.get(result.jobDir.toUri).resolve("matches")).size, 0)
  }
