package scholarchain.hadoop

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Paths}
import org.apache.hadoop.fs.Path
import scholarchain.core.ids.IdHash
import scholarchain.core.model.{
  AuthorMention,
  WorkRecord,
  SourceWorkAffiliation,
  SourceWorkMetadata,
  SourceAuthorObservation,
  OrcidWorkAssertion,
  OrcidWorkIdentifier,
  RejectRecord,
  RejectReason,
  RunManifest
}
import scholarchain.core.wire.Wire
import scholarchain.hadoop.common.{JobSupport, RunContext}
import scholarchain.hadoop.source.{CrossrefNormalizer, SourceNormalizeJob}

class FailingMemberFileSystem extends org.apache.hadoop.fs.LocalFileSystem:
  override def open(path: Path, bufferSize: Int): org.apache.hadoop.fs.FSDataInputStream =
    val delegate = super.open(path, bufferSize)
    if !path.getName.startsWith("interrupted") then delegate
    else
      val cutoff = getConf.getLong("test.member.cutoff", -1L)
      val wrapped = new org.apache.hadoop.fs.FSInputStream:
        override def getPos(): Long = delegate.getPos
        override def seek(position: Long): Unit = delegate.seek(position)
        override def seekToNewSource(position: Long): Boolean = false
        override def close(): Unit = delegate.close()
        override def read(): Int =
          if getPos() >= cutoff then throw new java.io.IOException("storage unavailable")
          delegate.read()
        override def read(bytes: Array[Byte], offset: Int, length: Int): Int =
          if getPos() >= cutoff then throw new java.io.IOException("storage unavailable")
          delegate.read(bytes, offset, math.min(length.toLong, cutoff - getPos()).toInt)
      new org.apache.hadoop.fs.FSDataInputStream(wrapped)

class SourceNormalizeJobSuite extends munit.FunSuite:
  import HadoopTestSupport.*
  private def gzipMember(bytes: Array[Byte]): Array[Byte] =
    val output = new java.io.ByteArrayOutputStream()
    val gzip = new java.util.zip.GZIPOutputStream(output)
    gzip.write(bytes)
    gzip.close()
    output.toByteArray

  test("J02 normalizes supplementary ORCID DOI resolver characters without fabricating work IDs") {
    val root = tempDir("j02-orcid-supplementary").toRealPath()
    val input = root.resolve("input.xml")
    val literal = "https://doi.org/10.1234/😀"
    val escaped = "https://doi.org/10.1234/%F0%9F%98%80"
    val identifiers = Vector(
      OrcidWorkIdentifier("doi", literal, Some("self")),
      OrcidWorkIdentifier("DOI", escaped, Some("self")),
      OrcidWorkIdentifier("doi", "https://doi.org/10.1234/%Ｆ0%9F%98%80", Some("self")),
      OrcidWorkIdentifier("ＤＯＩ", "10.1234/lookalike", Some("self")),
      OrcidWorkIdentifier("doi", "10.1234/container", Some("part-of"))
    )
    val works = identifiers.zipWithIndex
      .map { (identifier, index) =>
        s"""<work:work-summary put-code="${index + 1}">
         |  <common:external-ids><common:external-id>
         |    <common:external-id-type>${identifier.kind}</common:external-id-type>
         |    <common:external-id-value>${identifier.value}</common:external-id-value>
         |    <common:external-id-relationship>${identifier.relationship.get}</common:external-id-relationship>
         |  </common:external-id></common:external-ids>
         |</work:work-summary>""".stripMargin
      }
      .mkString("\n")
    Files.writeString(
      input,
      s"""<record:record xmlns:record="http://www.orcid.org/ns/record"
         |  xmlns:common="http://www.orcid.org/ns/common" xmlns:work="http://www.orcid.org/ns/work"
         |  xmlns:activities="http://www.orcid.org/ns/activities">
         |  <common:orcid-identifier><common:path>0000-0002-1825-0097</common:path></common:orcid-identifier>
         |  <activities:activities-summary>$works</activities:activities-summary>
         |</record:record>""".stripMargin
    )
    val spec = SourceNormalizeJob.Spec(
      new Path(input.toUri),
      new Path(root.resolve("out").toUri),
      "orcid",
      "author",
      "sample",
      "test",
      1,
      IdHash.textHash("cfg")
    )
    val result = SourceNormalizeJob.run(spec, localConf(root))
    assertEquals(result.counters.toMap.apply("ACCEPTED_RECORDS"), 1L)
    val dir = Paths.get(result.jobDir.toUri)
    val assertions = partLines(dir.resolve("assertions"))
      .map { line =>
        Wire.readValidated[OrcidWorkAssertion](line).fold(error => fail(error.message), identity)
      }
      .sortBy(_.putCode)
    val workId = "work:doi:10.1234/😀"
    assertEquals(assertions.map(_.identifiers.head), identifiers)
    assertEquals(
      assertions.map(_.workIds),
      Vector(Vector(workId), Vector(workId), Vector.empty, Vector.empty, Vector.empty)
    )
    val authors = partLines(dir.resolve("authors")).map { line =>
      Wire.readValidated[SourceAuthorObservation](line).fold(error => fail(error.message), identity)
    }
    assertEquals(authors.map(_.workIds), Vector(Vector(workId)))
    assert(assertions.forall(_.provenance.runId == result.runId))
    assertEquals(authors.head.provenance.sourceRecordIds, Vector("0000-0002-1825-0097"))
    assertEquals(authors.head.provenance.policyVersion, Some("source-normalize-orcid-v2"))
    val manifest = Wire
      .readValidated[RunManifest](Files.readString(dir.resolve(JobSupport.ManifestFile)))
      .fold(error => fail(error.message), identity)
    assertEquals(manifest.parameters("policyVersion"), "source-normalize-orcid-v2")
    val replay = SourceNormalizeJob.run(spec, localConf(root))
    assert(replay.skipped)
    assertEquals(replay.jobDir, result.jobDir)
  }

  test("rejects a truncated later gzip member and keeps a valid neighboring profile") {
    val input = tempDir("j02-members-truncated")
    val profile =
      Files.readAllBytes(repoRoot.resolve("datasets/samples/orcid/0000-0001-8274-9688.xml"))
    val member = gzipMember(profile)
    Files.write(input.resolve("good.xml.gz"), member)
    Files.write(input.resolve("bad.xml.gz"), member ++ Array[Byte](0x1f, 0x8b.toByte, 8))
    val spec = SourceNormalizeJob.Spec(
      new Path(input.toUri),
      new Path(tempDir("j02-members-out").toUri),
      "orcid",
      "author",
      "2026-03",
      "test",
      1,
      IdHash.textHash("cfg")
    )
    val result = SourceNormalizeJob.run(spec, localConf(tempDir("j02-members-work")))
    assertEquals(result.counters.toMap.apply("INPUT_RECORDS"), 2L)
    assertEquals(result.counters.toMap.apply("ACCEPTED_RECORDS"), 1L)
    assertEquals(result.counters.toMap.apply("REJECTED_RECORDS"), 1L)
    val reject = Wire
      .readValidated[RejectRecord](
        partLines(Paths.get(result.jobDir.toUri).resolve("rejects")).head
      )
      .toOption
      .get
    assertEquals(reject.reason, scholarchain.core.model.RejectReason.MalformedRecord)
  }

  test("rejects a storage failure between members beside a valid profile") {
    val input = tempDir("j02-storage-failure")
    val profile =
      Files.readAllBytes(repoRoot.resolve("datasets/samples/orcid/0000-0001-8274-9688.xml"))
    val member = gzipMember(profile)
    Files.write(input.resolve("good.xml.gz"), member)
    Files.write(input.resolve("interrupted.xml.gz"), member ++ gzipMember(Array.emptyByteArray))
    val conf = localConf(tempDir("j02-storage-work"))
    conf.set("fs.file.impl", classOf[FailingMemberFileSystem].getName)
    conf.setBoolean("fs.file.impl.disable.cache", true)
    conf.setLong("test.member.cutoff", member.length.toLong)
    val spec = SourceNormalizeJob.Spec(
      new Path(input.toUri),
      new Path(tempDir("j02-storage-out").toUri),
      "orcid",
      "author",
      "2026-03",
      "test",
      1,
      IdHash.textHash("cfg")
    )
    val result = SourceNormalizeJob.run(spec, conf)
    assertEquals(result.counters.toMap.apply("ACCEPTED_RECORDS"), 1L)
    assertEquals(result.counters.toMap.apply("REJECTED_RECORDS"), 1L)
    val reject = Wire
      .readValidated[RejectRecord](
        partLines(Paths.get(result.jobDir.toUri).resolve("rejects")).head
      )
      .toOption
      .get
    assert(reject.detail.contains("storage read failed"))
  }

  test("accepts many gzip members without recursion") {
    val input = tempDir("j02-many-members")
    val profile =
      Files.readAllBytes(repoRoot.resolve("datasets/samples/orcid/0000-0001-8274-9688.xml"))
    val out = new java.io.ByteArrayOutputStream()
    val empty = gzipMember(Array.emptyByteArray)
    (1 to 30000).foreach(_ => out.write(empty))
    out.write(gzipMember(profile))
    Files.write(input.resolve("profile.xml.gz"), out.toByteArray)
    val spec = SourceNormalizeJob.Spec(
      new Path(input.toUri),
      new Path(tempDir("j02-many-out").toUri),
      "orcid",
      "author",
      "2026-03",
      "test",
      1,
      IdHash.textHash("cfg")
    )
    val result = SourceNormalizeJob.run(spec, localConf(tempDir("j02-many-work")))
    assertEquals(result.counters.toMap.apply("ACCEPTED_RECORDS"), 1L)
    assertEquals(result.counters.toMap.apply("REJECTED_RECORDS"), 0L)
  }

  test("gzip profiles at the decompressed cap pass and one byte over is rejected") {
    val input = tempDir("j02-gzip-cap")
    val profile =
      Files.readAllBytes(repoRoot.resolve("datasets/samples/orcid/0000-0001-8274-9688.xml"))
    Files.write(input.resolve("at.xml.gz"), gzipMember(profile))
    Files.write(input.resolve("over.xml.gz"), gzipMember(profile ++ Array[Byte](32)))
    val spec = SourceNormalizeJob.Spec(
      new Path(input.toUri),
      new Path(tempDir("j02-gzip-cap-out").toUri),
      "orcid",
      "author",
      "2026-03",
      "test",
      1,
      IdHash.textHash("cfg"),
      maxFileBytes = profile.length
    )
    val result = SourceNormalizeJob.run(spec, localConf(tempDir("j02-gzip-cap-work")))
    assertEquals(result.counters.toMap.apply("ACCEPTED_RECORDS"), 1L)
    assertEquals(result.counters.toMap.apply("REJECTED_RECORDS"), 1L)
    val reject = Wire
      .readValidated[RejectRecord](
        partLines(Paths.get(result.jobDir.toUri).resolve("rejects")).head
      )
      .toOption
      .get
    assertEquals(reject.reason, scholarchain.core.model.RejectReason.ContractViolation)
  }
  private val record =
    """{"DOI":"https://doi.org/10.1234/ABC","title":["A Title"],"issued":{"date-parts":[[2020]]},"author":[{"given":"Ada","family":"Lovelace","ORCID":"https://orcid.org/0000-0002-1825-0097","affiliation":[{"name":"Example University"}]}]}"""
  private val run = RunContext(
    "run:0123456789abcdef0123456789abcdef",
    "snapshot:crossref:2026-01-01",
    "source-normalize-v1",
    "J02-source-normalize"
  )
  test("Crossref preserves identifiers, position and affiliation") {
    val result = CrossrefNormalizer.normalize(record, run).toOption.get
    val work = result.works.head
    assertEquals(work.doi, Some("10.1234/abc"))
    assertEquals(work.year, Some(2020))
    assertEquals(work.authors.head.position, 0)
    assertEquals(work.authors.head.orcid, Some("0000-0002-1825-0097"))
    assertEquals(work.authors.head.institutionIds, result.institutions.map(_.institutionId))
    assert(CrossrefNormalizer.normalize("{", run).isLeft)
  }
  test("J02 LocalJobRunner writes versioned records and reconciles rejects") {
    val input = tempDir("j02-in")
    Files.writeString(input.resolve("input.jsonl"), record + "\n{\n")
    val out = tempDir("j02-out")
    val spec = SourceNormalizeJob.Spec(
      new Path(input.toUri),
      new Path(out.toUri),
      "crossref",
      "work",
      "2026-01-01",
      "test",
      1,
      IdHash.textHash("cfg")
    )
    val conf = localConf(tempDir("j02-work"))
    val result = SourceNormalizeJob.run(spec, conf)
    val dir = Paths.get(result.jobDir.toUri)
    val works = partLines(dir.resolve("works"))
    val mentions = partLines(dir.resolve("mentions"))
    assertEquals(works.size, 1)
    assert(Wire.readValidated[WorkRecord](works.head).isRight)
    assert(Wire.readValidated[AuthorMention](mentions.head).isRight)
    assertEquals(partLines(dir.resolve("rejects")).size, 1)
    assertEquals(result.counters.toMap.apply("INPUT_RECORDS"), 2L)
    assertEquals(result.counters.toMap.apply("REJECTED_RECORDS"), 1L)
    assert(SourceNormalizeJob.run(spec, conf).skipped)
  }

  test("J02 reads the bounded Crossref sample") {
    val sample = repoRoot.resolve("datasets/samples/crossref/crossref-works.jsonl")
    val out = tempDir("j02-sample-out")
    val spec = SourceNormalizeJob.Spec(
      new Path(sample.toUri),
      new Path(out.toUri),
      "crossref",
      "work",
      "2026-03",
      "test",
      1,
      IdHash.textHash("cfg")
    )
    val result = SourceNormalizeJob.run(spec, localConf(tempDir("j02-sample-work")))
    val counters = result.counters.toMap
    assertEquals(counters("INPUT_RECORDS"), 20L)
    assertEquals(
      counters("INPUT_RECORDS"),
      counters.getOrElse("ACCEPTED_RECORDS", 0L) + counters.getOrElse("REJECTED_RECORDS", 0L)
    )
  }

  test("J02 uses the declared input glob and ignores inherited source files") {
    val input = tempDir("j02-declared-snapshot")
    val oldInput = tempDir("j02-old-snapshot").resolve("old.jsonl")
    Files.writeString(input.resolve("first.jsonl"), record + "\n")
    Files.writeString(input.resolve("second.jsonl"), record.replace("/ABC", "/DEF") + "\n")
    Files.writeString(oldInput, record.replace("/ABC", "/OLD") + "\n")
    val conf = localConf(tempDir("j02-declared-work"))
    conf.set("mapreduce.input.fileinputformat.inputdir", oldInput.toUri.toString)
    val spec = SourceNormalizeJob.Spec(
      new Path(new Path(input.toUri), "{first,second}.jsonl"),
      new Path(tempDir("j02-declared-out").toUri),
      "crossref",
      "work",
      "2026-03",
      "test",
      1,
      IdHash.textHash("cfg")
    )
    val result = SourceNormalizeJob.run(spec, conf)
    val works = partLines(Paths.get(result.jobDir.toUri).resolve("works")).map(line =>
      Wire.readValidated[WorkRecord](line).fold(error => fail(error.message), identity)
    )
    assertEquals(works.map(_.sourceRecordId).sorted, Vector("10.1234/abc", "10.1234/def"))
    assertEquals(result.counters.toMap.apply("INPUT_RECORDS"), 2L)
    assertEquals(result.counters.toMap.apply("ACCEPTED_RECORDS"), 2L)
    assert(works.forall(_.provenance.snapshotId.contains(spec.snapshotId)))
  }

  test("J02 assigns separate runs to two shards from the same immutable snapshot") {
    val input = tempDir("j02-shard-snapshot")
    val first = new Path(Files.writeString(input.resolve("first.jsonl"), record + "\n").toUri)
    val second = new Path(
      Files.writeString(input.resolve("second.jsonl"), record.replace("/ABC", "/DEF") + "\n").toUri
    )
    val spec = SourceNormalizeJob.Spec(
      first,
      new Path(tempDir("j02-shard-out").toUri),
      "crossref",
      "work",
      "2026-03",
      "test",
      1,
      IdHash.textHash("cfg")
    )
    val conf = localConf(tempDir("j02-shard-work"))
    val a = SourceNormalizeJob.run(spec, conf)
    val b = SourceNormalizeJob.run(spec.copy(input = second), conf)
    assert(!a.skipped)
    assert(!b.skipped, "a different shard must not reuse completed output")
    assertNotEquals(a.runId, b.runId)
    assertNotEquals(a.jobDir, b.jobDir)
    for (result, path, doi) <- Vector((a, first, "abc"), (b, second, "def")) do
      val dir = Paths.get(result.jobDir.toUri)
      val works =
        partLines(dir.resolve("works")).map(Wire.readValidated[WorkRecord](_).toOption.get)
      assertEquals(works.map(_.sourceRecordId), Vector(s"10.1234/$doi"))
      assertEquals(works.map(_.provenance.runId), Vector(result.runId))
      val manifest = Wire
        .readValidated[RunManifest](Files.readString(dir.resolve(JobSupport.ManifestFile)))
        .toOption
        .get
      assertEquals(manifest.inputSnapshotIds, Vector(spec.snapshotId))
      assertEquals(manifest.parameters.get("inputSelection"), Some(path.toString))
      val replay = SourceNormalizeJob.run(spec.copy(input = path), conf)
      assert(replay.skipped)
      assertEquals(replay.runId, result.runId)
      assertEquals(replay.jobDir, result.jobDir)
  }

  test("J02 rejects malformed UTF-8 and retains valid international ORCID names") {
    val input = tempDir("j02-orcid-utf8")
    val profile =
      Files.readString(repoRoot.resolve("datasets/samples/orcid/0000-0001-8274-9688.xml"))
    val name = "Łucía 明 �"
    val givenNames = "<personal-details:given-names>"
    val nameOffset = profile.indexOf(givenNames + "Martin DF")
    assert(nameOffset >= 0, "missing ORCID fixture given name")
    val before = profile.take(nameOffset + givenNames.length)
    val after = profile.drop(before.length + "Martin DF".length)
    Files.write(
      input.resolve("invalid.xml"),
      before.getBytes(UTF_8) ++
        Array(0xff.toByte) ++ after.getBytes(UTF_8)
    )
    Files.write(input.resolve("valid.xml.gz"), gzipMember(s"$before$name$after".getBytes(UTF_8)))
    val spec = SourceNormalizeJob.Spec(
      new Path(input.toUri),
      new Path(tempDir("j02-utf8-out").toUri),
      "orcid",
      "author",
      "2026-03",
      "test",
      1,
      IdHash.textHash("cfg")
    )
    val result = SourceNormalizeJob.run(spec, localConf(tempDir("j02-utf8-work")))
    val dir = Paths.get(result.jobDir.toUri)
    val counters = result.counters.toMap
    assertEquals(counters("INPUT_RECORDS"), 2L)
    assertEquals(counters("ACCEPTED_RECORDS"), 1L)
    assertEquals(counters("REJECTED_RECORDS"), 1L)
    assertEquals(counters("MALFORMED_RECORDS"), 1L)
    assertEquals(counters("REJECTS_WRITTEN"), 1L)
    val rejects =
      partLines(dir.resolve("rejects")).map(Wire.readValidated[RejectRecord](_).toOption.get)
    assertEquals(rejects.size, 1)
    val reject = rejects.head
    assertEquals(reject.reason, RejectReason.MalformedRecord)
    assert(reject.detail.contains("UTF-8"))
    assert(reject.inputLocation.endsWith("/invalid.xml@0"))
    assertEquals(reject.provenance.runId, result.runId)
    assertEquals(reject.rawExcerpt, None)
    val authors = partLines(dir.resolve("authors")).map(
      Wire.readValidated[SourceAuthorObservation](_).toOption.get
    )
    assertEquals(authors.size, 1)
    assert(authors.head.nameVariants.contains(s"$name Wong"))
  }

  test("sample jobs retain affiliation strings, RORs and alternative identifiers") {
    val out = tempDir("j02-review-samples")
    val conf = localConf(tempDir("j02-review-work"))
    def job(path: String, source: String, mode: String): SourceNormalizeJob.Result =
      val spec = SourceNormalizeJob.Spec(
        new Path(repoRoot.resolve(path).toUri),
        new Path(out.toUri),
        source,
        mode,
        "2026-03",
        "test",
        1,
        IdHash.textHash("cfg")
      )
      val result = SourceNormalizeJob.run(spec, conf)
      assert(SourceNormalizeJob.run(spec, conf).skipped)
      println(s"J02 sample $source/$mode ${result.jobDir} ${result.counters}")
      result
    def rows[T](result: SourceNormalizeJob.Result, name: String)(using
        scholarchain.core.wire.RecordCodec[T],
        scholarchain.core.validation.Validator[T]
    ): Vector[T] =
      partLines(Paths.get(result.jobDir.toUri).resolve(name)).map(s =>
        Wire.readValidated[T](s).fold(e => fail(e.message), identity)
      )
    val ow = job("datasets/samples/openalex/openalex-works.jsonl", "openalex", "work")
    val written = ow.counters.toMap - "REJECTS_WRITTEN"
    assertEquals(
      written.filter((name, _) => name.endsWith("_WRITTEN")),
      Map(
        "AFFILIATIONS_WRITTEN" -> 61L,
        "INSTITUTIONS_WRITTEN" -> 34L,
        "MENTIONS_WRITTEN" -> 61L,
        "METADATA_WRITTEN" -> 20L,
        "TOPICS_WRITTEN" -> 60L,
        "WORKS_WRITTEN" -> 20L
      )
    )
    val affiliation = rows[SourceWorkAffiliation](ow, "affiliations")
      .find(x => x.sourceRecordId == "W2143114052" && x.position == 0)
      .get
    assertEquals(
      affiliation.affiliationNames,
      Vector(
        "University of Illinois at Urbana-Champaign",
        "Dept. of Electrical and Computer Engineering, University of Illinois at Urbana Champaign"
      )
    )
    val openalex = job("datasets/samples/openalex/openalex-authors.jsonl", "openalex", "author")
    val openalexAuthor = rows[SourceAuthorObservation](openalex, "authors")
      .find(_.sourceRecordId == "A5062800747")
      .get
    assert(
      openalexAuthor.identifiers.exists(i =>
        i.kind == "orcid" && i.value.contains("0000-0001-7348-5625")
      )
    )
    val orcid = job("datasets/samples/orcid", "orcid", "author")
    val traced = rows[SourceAuthorObservation](orcid, "authors")
      .find(_.sourceRecordId == "0000-0001-7348-5625")
      .get
    assertEquals(traced.provenance.sourceRecordIds, Vector("0000-0001-7348-5625"))
    assertEquals(traced.provenance.runId, orcid.runId)
    val assertion = rows[OrcidWorkAssertion](orcid, "assertions")
      .find(a =>
        a.orcid == traced.sourceRecordId && a.identifiers.exists(i =>
          i.kind.equalsIgnoreCase("doi") && i.value.equalsIgnoreCase("10.1145/2463209.2488788")
        )
      )
      .get
    assert(
      assertion.identifiers.exists(i =>
        i.value.equalsIgnoreCase("10.1145/2463209.2488788") && i.relationship.contains("self")
      )
    )
    assertEquals(assertion.provenance.sourceRecordIds, Vector(traced.sourceRecordId))
    val author = rows[SourceAuthorObservation](orcid, "authors")
      .find(_.sourceRecordId == "0000-0001-8274-9688")
      .get
    assert(author.institutionIds.contains("institution:ror:0145fw131"))
    assert(author.institutionIds.contains("institution:ror:00hj54h04"))
    val ringgold = rows[SourceAuthorObservation](orcid, "authors")
      .find(_.sourceRecordId == "0000-0002-0564-5719")
      .get
    assert(
      ringgold.identifiers.exists(i => i.kind == "organization:ringgold" && i.value == "33561")
    )
    val crossref = job("datasets/samples/crossref/crossref-works.jsonl", "crossref", "work")
    val metadata = rows[SourceWorkMetadata](crossref, "metadata")
      .find(_.sourceRecordId == "10.1145/1837274.1837289")
      .get
    assert(
      metadata.identifiers.exists(i => i.kind == "alternative-id" && i.value == "10.1145/1837274")
    )
  }

  test("J02 reads a real compressed ORCID profile with source provenance") {
    val input = tempDir("j02-truncated")
    val bytes = new java.io.ByteArrayOutputStream()
    val gzip = new java.util.zip.GZIPOutputStream(bytes)
    val sample = repoRoot.resolve("datasets/samples/orcid")
    val profiles = Files.list(sample)
    val profile = try profiles.filter(_.toString.contains("0000-0001-8274-9688")).findFirst().get()
    finally profiles.close()
    gzip.write(Files.readAllBytes(profile))
    gzip.close()
    Files.write(input.resolve("bad.xml.gz"), bytes.toByteArray)
    val spec = SourceNormalizeJob.Spec(
      new Path(input.toUri),
      new Path(tempDir("j02-bad-out").toUri),
      "orcid",
      "author",
      "2026-03",
      "test",
      1,
      IdHash.textHash("cfg")
    )
    val result = SourceNormalizeJob.run(spec, localConf(tempDir("j02-bad-work")))
    val authors = partLines(Paths.get(result.jobDir.toUri).resolve("authors"))
    val author = Wire.readValidated[SourceAuthorObservation](authors.head).toOption.get
    assertEquals(author.sourceRecordId, "0000-0001-8274-9688")
    assert(author.provenance.sourceRecordIds.contains(author.sourceRecordId))
    assertEquals(author.provenance.runId, result.runId)
    assertEquals(result.counters.toMap.apply("ACCEPTED_RECORDS"), 1L)
    assertEquals(result.counters.toMap.apply("REJECTED_RECORDS"), 0L)
  }

  test("plain XML source equal to the old reader markers is not treated as reader status") {
    val input = tempDir("j02-marker")
    val marker = "SCHOLARCHAIN_UNSUPPORTED_COMPRESSED_PROFILE"
    Files.writeString(input.resolve("marker.xml"), marker)
    val spec = SourceNormalizeJob.Spec(
      new Path(input.toUri),
      new Path(tempDir("j02-marker-out").toUri),
      "orcid",
      "author",
      "2026-03",
      "test",
      1,
      IdHash.textHash("cfg")
    )
    val result = SourceNormalizeJob.run(spec, localConf(tempDir("j02-marker-work")))
    val lines = partLines(Paths.get(result.jobDir.toUri).resolve("rejects"))
    val reject = Wire.readValidated[RejectRecord](lines.head).toOption.get
    assertEquals(reject.reason, scholarchain.core.model.RejectReason.MalformedRecord)
    assertEquals(reject.rawExcerpt, Some(marker))
  }

  test("oversize plain profiles retain a real source excerpt") {
    val input = tempDir("j02-oversize")
    Files.writeString(input.resolve("large.xml"), "<record>sample content</record>")
    val spec = SourceNormalizeJob.Spec(
      new Path(input.toUri),
      new Path(tempDir("j02-oversize-out").toUri),
      "orcid",
      "author",
      "2026-03",
      "test",
      1,
      IdHash.textHash("cfg"),
      maxFileBytes = 10
    )
    val result = SourceNormalizeJob.run(spec, localConf(tempDir("j02-oversize-work")))
    val lines = partLines(Paths.get(result.jobDir.toUri).resolve("rejects"))
    val reject = Wire.readValidated[RejectRecord](lines.head).toOption.get
    assertEquals(reject.reason, scholarchain.core.model.RejectReason.ContractViolation)
    assert(reject.rawExcerpt.exists(_.startsWith("<record>")))
  }

  test("unrepresentable byte limits fail configuration before any job starts") {
    val input = tempDir("j02-max-limit")
    val xml =
      """<record:record xmlns:record="http://www.orcid.org/ns/record" xmlns:common="http://www.orcid.org/ns/common"><common:orcid-identifier><common:path>0000-0002-1825-0097</common:path></common:orcid-identifier></record:record>"""
    Files.writeString(input.resolve("profile.xml"), xml)
    val spec = SourceNormalizeJob.Spec(
      new Path(input.toUri),
      new Path(tempDir("j02-max-out").toUri),
      "orcid",
      "author",
      "2026-03",
      "test",
      1,
      IdHash.textHash("cfg"),
      maxFileBytes = Int.MaxValue
    )
    val error = intercept[IllegalArgumentException] {
      SourceNormalizeJob.run(spec, localConf(tempDir("j02-max-work")))
    }
    assert(error.getMessage.contains("maxFileBytes must be between"))
  }

  test("P04-B2 corrupt gzip CRC is rejected as malformed") {
    val input = tempDir("j02-crc")
    val bytes = new java.io.ByteArrayOutputStream()
    val gzip = new java.util.zip.GZIPOutputStream(bytes)
    gzip.write("<record/>".getBytes(java.nio.charset.StandardCharsets.UTF_8))
    gzip.close()
    val corrupted = bytes.toByteArray
    corrupted(corrupted.length - 8) = (corrupted(corrupted.length - 8) ^ 1).toByte
    Files.write(input.resolve("bad.xml.gz"), corrupted)
    val spec = SourceNormalizeJob.Spec(
      new Path(input.toUri),
      new Path(tempDir("j02-crc-out").toUri),
      "orcid",
      "author",
      "2026-03",
      "test",
      1,
      IdHash.textHash("cfg")
    )
    val result = SourceNormalizeJob.run(spec, localConf(tempDir("j02-crc-work")))
    val rejects = partLines(Paths.get(result.jobDir.toUri).resolve("rejects"))
    val reject = Wire.readValidated[RejectRecord](rejects.head).toOption.get
    assertEquals(reject.reason, scholarchain.core.model.RejectReason.MalformedRecord)
    assertEquals(result.counters.toMap.apply("INPUT_RECORDS"), 1L)
    assertEquals(result.counters.toMap.apply("REJECTED_RECORDS"), 1L)
    assertEquals(reject.rawExcerpt, None)
  }

  test("decompressed gzip profile above the byte limit is rejected") {
    val input = tempDir("j02-large-gzip")
    val bytes = new java.io.ByteArrayOutputStream()
    val gzip = new java.util.zip.GZIPOutputStream(bytes)
    gzip.write("<record>sample content</record>".getBytes(java.nio.charset.StandardCharsets.UTF_8))
    gzip.close()
    Files.write(input.resolve("large.xml.gz"), bytes.toByteArray)
    val spec = SourceNormalizeJob.Spec(
      new Path(input.toUri),
      new Path(tempDir("j02-large-gzip-out").toUri),
      "orcid",
      "author",
      "2026-03",
      "test",
      1,
      IdHash.textHash("cfg"),
      maxFileBytes = 10
    )
    val result = SourceNormalizeJob.run(spec, localConf(tempDir("j02-large-gzip-work")))
    val reject = Wire
      .readValidated[RejectRecord](
        partLines(Paths.get(result.jobDir.toUri).resolve("rejects")).head
      )
      .toOption
      .get
    assertEquals(reject.reason, scholarchain.core.model.RejectReason.ContractViolation)
    assertEquals(result.counters.toMap.apply("REJECTED_RECORDS"), 1L)
  }
