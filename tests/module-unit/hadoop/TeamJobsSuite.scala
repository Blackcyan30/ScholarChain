package scholarchain.hadoop

import java.nio.file.{Files, Path as JPath}
import org.apache.hadoop.fs.Path
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.wire.Wire
import scholarchain.hadoop.common.{JobCounter, JobSupport, OutputLayout, RunContext}
import scholarchain.hadoop.dblp.DblpExtractJob
import scholarchain.hadoop.team.{
  CoauthorPairExpansionJob as J08,
  PublicationTeamJob as J07,
  TeamBuilder
}

class TeamJobsSuite extends munit.FunSuite:
  import HadoopTestSupport.*

  private val digest = IdHash.textHash("cfg")
  private def p(j: JPath) = new Path(j.toUri)
  private def jp(x: Path) = java.nio.file.Paths.get(x.toUri)

  private def article(key: String, year: Int, authors: Seq[String]): String =
    val as = authors.map(a => s"<author>$a</author>").mkString
    s"""<inproceedings key="conf/x/$key" mdate="2020-01-01">$as<title>Title $key.</title><year>$year</year></inproceedings>"""

  private val xml =
    s"""<?xml version="1.0" encoding="ISO-8859-1"?>
<dblp>
${article("P1", 2019, Seq("Ann One"))}
${article("P2", 2019, Seq("Ann One", "Bob Two"))}
${article("P3", 2020, Seq("Ann One", "Bob Two", "Cy Three"))}
${article("P4", 2020, Seq("A1 Aa", "B2 Bb", "C3 Cc", "D4 Dd", "E5 Ee"))}
${article("P5", 2021, Seq("Xe Ye", "Zo Wu", "Xe Ye"))}
${article("P6", 2021, Seq("F1 Ff", "G2 Gg", "H3 Hh", "I4 Ii", "J5 Jj", "K6 Kk"))}
<inproceedings key="conf/x/P7" mdate="2020-01-01"><title>No authors.</title><year>2021</year></inproceedings>
<inproceedings key="conf/x/P8" mdate="2020-01-01"><author orcid="0000-0002-1825-0097">Josiah Carberry</author><author>Qu Rr</author><title>Orcid.</title><year>2022</year></inproceedings>
</dblp>
"""

  private def j01(xmlText: Option[String], out: JPath): DblpExtractJob.Result =
    val in = tempDir("tj-in")
    xmlText match
      case Some(x) => Files.write(in.resolve("dblp.xml"), x.getBytes("ISO-8859-1"))
      case None    => Files.copy(sampleXml, in.resolve("dblp.xml"))
    DblpExtractJob.run(
      DblpExtractJob.Spec(p(in), p(out), "dblp", "2026-11-01", "test", 1, digest, reducers = 2),
      localConf(tempDir("tj-w"))
    )

  private final case class Chain(j1: DblpExtractJob.Result, j7: J07.Result, j8: J08.Result)

  private def chain(xmlText: Option[String], max: Int, r7: Int = 2): Chain =
    val out = tempDir("tj-out")
    val a = j01(xmlText, out)
    val b = J07.run(
      J07.Spec(
        new Path(a.jobDir, "works"),
        p(out),
        "dblp",
        "2026-11-01",
        "test",
        1,
        digest,
        inputRunIds = Vector(a.runId),
        reducers = r7
      ),
      localConf(tempDir("tj-w7"))
    )
    val c = J08.run(
      J08.Spec(
        new Path(b.jobDir, "teams"),
        p(out),
        "dblp",
        "2026-11-01",
        "test",
        1,
        digest,
        inputRunIds = Vector(b.runId),
        maxTeamSize = max
      ),
      localConf(tempDir("tj-w8"))
    )
    Chain(a, b, c)

  private def read[T](dir: Path, name: String)(using
      c: scholarchain.core.wire.RecordCodec[T],
      v: scholarchain.core.validation.Validator[T]
  ): Vector[T] =
    sortedPartLines(jp(dir).resolve(name)).map(l =>
      Wire.readValidated[T](l).fold(e => fail(e.message), identity)
    )

  private lazy val small = chain(Some(xml), max = 5)

  test("J07 collapses canonically equivalent names and preserves suffix distinctions") {
    val names =
      Seq("Jos&#233; Garc&#237;a", "Jose&#769; Garci&#769;a", "Bing Li 0001", "Bing Li 0002")
    val result = chain(Some("<dblp>" + article("Unicode", 2022, names) + "</dblp>"), 5)
    val team = read[PublicationTeam](result.j7.jobDir, "teams").head
    assertEquals(team.teamSize, 3)
    assertEquals(read[CoauthorPairCandidateV3](result.j8.jobDir, "pairs").size, 3)
  }

  test("J07 policy revision changes the previous run identity") {
    val root = tempDir("prior-team-policy")
    val extracted = j01(
      Some("<dblp>" + article("Policy", 2022, Seq("Bing Li 0001", "Bing Li 0002")) + "</dblp>"),
      root
    )
    val spec = J07.Spec(
      new Path(extracted.jobDir, "works"),
      p(root),
      "dblp",
      "sample",
      "0.1.0-SNAPSHOT",
      1,
      digest
    )
    val previous = StableIds.runId(
      J07.JobName,
      spec.codeVersion,
      spec.configVersion,
      spec.configDigest,
      spec.attempt,
      Seq(spec.snapshotId),
      spec.inputRunIds,
      Map("policyVersion" -> "publication-team-v1")
    )
    assertNotEquals(spec.runId, previous)
    val conf = localConf(tempDir("prior-team-job"))
    val oldDir = OutputLayout(spec.outputBase, spec.snapshotId, previous).jobDir(J07.JobName)
    val fs = oldDir.getFileSystem(conf)
    fs.mkdirs(oldDir)
    JobSupport.writeText(fs, new Path(oldDir, JobSupport.SuccessFile), "")
    JobSupport.writeText(fs, new Path(oldDir, JobSupport.CountersFile), "{}")
    JobSupport.writeManifest(
      fs,
      oldDir,
      RunManifest(
        previous,
        J07.JobName,
        spec.codeVersion,
        spec.configVersion,
        spec.configDigest,
        spec.attempt,
        Vector(spec.snapshotId),
        spec.inputRunIds,
        Map("policyVersion" -> "publication-team-v1")
      )
    )
    val current = J07.run(spec, conf)
    assert(!current.skipped)
    assertEquals(read[PublicationTeam](current.jobDir, "teams").head.teamSize, 2)
    assert(fs.exists(new Path(oldDir, JobSupport.ManifestFile)))
  }

  test("J08 membership validation has a new run identity") {
    val spec = J08.Spec(
      new Path("/input"),
      new Path("/output"),
      "dblp",
      "sample",
      "0.1.0-SNAPSHOT",
      1,
      digest
    )
    val previous = StableIds.runId(
      J08.JobName,
      spec.codeVersion,
      spec.configVersion,
      spec.configDigest,
      spec.attempt,
      Seq(spec.snapshotId),
      spec.inputRunIds,
      spec.parameters.updated("policyVersion", "coauthor-pair-expansion-v2")
    )
    assertNotEquals(spec.runId, previous)
  }

  test("J07 preserves distinct DBLP disambiguation suffixes and J08 rejects swapped mentions") {
    val result = chain(
      Some("<dblp>" + article("P9", 2022, Seq("Bing Li 0001", "Bing Li 0002")) + "</dblp>"),
      max = 5
    )
    val team = read[PublicationTeam](result.j7.jobDir, "teams").head
    assertEquals(team.teamSize, 2)
    assertEquals(read[CoauthorPairCandidateV3](result.j8.jobDir, "pairs").size, 1)
    val dir = tempDir("swapped-members")
    val input = dir.resolve("team.jsonl")
    Files.writeString(input, Wire.write(team.copy(mentionIds = team.mentionIds.reverse)) + "\n")
    val rejected = J08.run(
      J08.Spec(p(input), p(dir.resolve("out")), "dblp", "sample", "test", 1, digest),
      localConf(tempDir("swap-job"))
    )
    assertEquals(sortedPartLines(jp(rejected.jobDir).resolve("pairs")).size, 0)
    assertEquals(sortedPartLines(jp(rejected.jobDir).resolve("rejects")).size, 1)
  }

  test("J07 teams: 1, 2, 3, 5 authors, repeated author, orcid author, no authors") {
    val teams = read[PublicationTeam](small.j7.jobDir, "teams").map(t => t.workId -> t).toMap
    def w(k: String) = s"work:dblp:conf/x/$k"
    assertEquals(
      Seq("P1", "P2", "P3", "P4", "P5", "P6", "P8").map(k => teams(w(k)).teamSize),
      Seq(1, 2, 3, 5, 2, 6, 2)
    )
    assert(!teams.contains(w("P7")), "a work without authors has no team")
    assertEquals(teams(w("P3")).year, Some(2020))
    // Typed team fields: mention IDs and positions parallel to the researchers.
    val t3 = teams(w("P3"))
    assertEquals(t3.positions, Vector(0, 1, 2))
    assertEquals(
      t3.mentionIds,
      (0 to 2).toVector.map(StableIds.mentionId(SourceType.Dblp, "conf/x/P3", _))
    )
    assertEquals(t3.provenance.sourceRecordIds, Vector(w("P3")))
    assertEquals(t3.provenance.runId, small.j7.runId)
    // ORCID gives the final researcher ID.
    assertEquals(teams(w("P8")).researcherIds.head, "researcher:orcid:0000-0002-1825-0097")
    // Repeated author: three mentions, two researchers; both Xe Ye mentions name the first.
    val auth = read[AuthorshipRecord](small.j7.jobDir, "authorship").filter(_.workId == w("P5"))
    assertEquals(auth.size, 3)
    val byPos = auth.sortBy(_.position)
    assertEquals(byPos(0).researcherId, byPos(2).researcherId)
    assertNotEquals(byPos(0).researcherId, byPos(1).researcherId)
    assertEquals(byPos.map(_.mentionId).distinct.size, 3)
    assertEquals(
      byPos(0).researcherId,
      StableIds
        .scholarChainResearcherId(StableIds.mentionId(SourceType.Dblp, "conf/x/P5", 0))
        .toOption
        .get
    )
    assertEquals(byPos(0).matchConfidence, TeamBuilder.ProvisionalConfidence)
    assert(byPos.forall(_.year.contains(2021)))
    // The same name on two works is two provisional researchers (resolution is phase 5).
    val ann = read[AuthorshipRecord](small.j7.jobDir, "authorship").filter(_.position == 0)
    assertEquals(
      ann.filter(a => a.workId == w("P1") || a.workId == w("P2")).map(_.researcherId).distinct.size,
      2
    )
  }

  test("J07 counters and reconciliation") {
    val c = small.j7.counters.toMap
    assertEquals(c("INPUT_RECORDS"), 8L)
    assertEquals(c("ACCEPTED_RECORDS"), 8L)
    assertEquals(c.getOrElse("REJECTED_RECORDS", 0L), 0L)
    assertEquals(c("TEAMS_WRITTEN"), 7L)
    assertEquals(c("WORKS_WITHOUT_AUTHORS"), 1L)
    assertEquals(c("AUTHORSHIP_WRITTEN"), 1L + 2 + 3 + 5 + 3 + 6 + 2)
    assertEquals(c("COLLAPSED_AUTHORS"), 1L)
    assertEquals(c("ScholarChain.TeamSizes.le_0001"), 1L)
    assertEquals(c("ScholarChain.TeamSizes.le_0008"), 2L) // 5 and 6 authors
  }

  test("J08 pairs: n*(n-1)/2 per team, canonical order, work, year, positions, provenance") {
    val teams = read[PublicationTeam](small.j7.jobDir, "teams").map(t => t.workId -> t).toMap
    val pairs = read[CoauthorPairCandidateV3](small.j8.jobDir, "pairs")
    val byWork = pairs.groupBy(_.workId)
    def n(k: String) = teams(s"work:dblp:conf/x/$k").teamSize
    Seq("P1", "P2", "P3", "P4", "P5", "P6", "P8").foreach { k =>
      val t = teams(s"work:dblp:conf/x/$k")
      assertEquals(byWork.get(t.workId).fold(0)(_.size), n(k) * (n(k) - 1) / 2, k)
    }
    assertEquals(
      Seq("P1", "P2", "P3", "P4").map(k => byWork.get(s"work:dblp:conf/x/$k").fold(0)(_.size)),
      Seq(0, 1, 3, 10)
    )
    assertEquals(pairs.size, 31)
    pairs.foreach { x =>
      assert(StableIds.isCanonicalPair(x.researcherA, x.researcherB), x.toString)
      val t = teams(x.workId)
      assertEquals(x.teamSize, t.teamSize)
      assertEquals(x.provenance.policyVersion, Some(J08.PolicyVersion))
      assertEquals(x.year, t.year)
      assertEquals(x.provenance.runId, small.j8.runId)
      assertEquals(x.provenance.snapshotId, Some("snapshot:dblp:2026-11-01"))
      assertEquals(x.provenance.sourceType, SourceType.Dblp)
      // mention and position follow their researcher in canonical order.
      val idxA = t.researcherIds.indexOf(x.researcherA)
      val idxB = t.researcherIds.indexOf(x.researcherB)
      assertEquals((x.mentionIdA, x.positionA), (t.mentionIds(idxA), t.positions(idxA)))
      assertEquals((x.mentionIdB, x.positionB), (t.mentionIds(idxB), t.positions(idxB)))
      assertEquals(x.provenance.sourceRecordIds, Vector(x.workId))
    }
    // Hand check P3: researchers 0,1,2 give pairs (0,1), (0,2), (1,2) as unordered sets.
    val t3 = teams("work:dblp:conf/x/P3")
    val expected = (for i <- 0 until 3; j <- i + 1 until 3
    yield StableIds.canonicalPair(t3.researcherIds(i), t3.researcherIds(j))).toSet
    assertEquals(
      byWork("work:dblp:conf/x/P3").map(x => (x.researcherA, x.researcherB)).toSet,
      expected
    )
    // Repeated author collapsed: P5 has one pair and never a self-pair.
    assertEquals(byWork("work:dblp:conf/x/P5").size, 1)
  }

  test("J08 oversize policy and counters") {
    val c = small.j8.counters.toMap
    assertEquals(c("INPUT_RECORDS"), 7L)
    assertEquals(c("ACCEPTED_RECORDS"), 7L)
    assertEquals(c("OVERSIZE_AUTHOR_TEAMS"), 1L)
    assertEquals(c("OVERSIZE_TEAMS_WRITTEN"), 1L)
    assertEquals(c.getOrElse("PAIRS_SKIPPED_OVERSIZE", 0L), 0L)
    assertEquals(c("EMITTED_PAIRS"), 31L)
    assertEquals(c("TEAMS_WITHOUT_PAIRS"), 1L)
    val over = read[PublicationTeam](small.j8.jobDir, "oversize-teams")
    assertEquals(over.map(_.workId), Vector("work:dblp:conf/x/P6"))
    assertEquals(c("ScholarChain.TeamSizes.le_0008"), 2L)
    // Raising the threshold changes reporting, not expansion.
    val all = chain(Some(xml), max = 500)
    assertEquals(all.j8.counters.toMap.apply("EMITTED_PAIRS"), 31L)
    assertEquals(all.j8.counters.toMap.getOrElse("OVERSIZE_AUTHOR_TEAMS", 0L), 0L)
    assertNotEquals(all.j8.runId, small.j8.runId)
  }

  test("J08 streams all pairs of a 501-author team at the default threshold") {
    val run = RunContext(small.j8.runId, "snapshot:dblp:2026-11-01", "fixture", J08.JobName)
    val work = "work:dblp:conf/x/large"
    val mentions =
      (0 until 501).toVector.map(StableIds.mentionId(SourceType.Dblp, "conf/x/large", _))
    val ids = mentions.map(m => StableIds.scholarChainResearcherId(m).toOption.get)
    val team = PublicationTeam(
      work,
      Some(2020),
      ids,
      mentions,
      (0 until 501).toVector,
      501,
      Provenance(
        SourceType.Dblp,
        Vector(work),
        Some(run.snapshotId),
        run.runId,
        Some("fixture"),
        None
      )
    )
    val in = tempDir("large-team-in")
    Files.writeString(in.resolve("team.jsonl"), Wire.write(team) + "\n")
    val result = J08.run(
      J08.Spec(p(in), p(tempDir("large-team-out")), "dblp", "2026-11-01", "test", 1, digest),
      localConf(tempDir("large-team-work"))
    )
    val counters = result.counters.toMap
    assertEquals(counters("EMITTED_PAIRS"), 125250L)
    assertEquals(counters("OVERSIZE_AUTHOR_TEAMS"), 1L)
    assertEquals(counters("OVERSIZE_TEAMS_WRITTEN"), 1L)
    assertEquals(read[PublicationTeam](result.jobDir, "oversize-teams"), Vector(team))
    val paths = Files.list(jp(result.jobDir).resolve("pairs"))
    var count = 0L
    try
      val it = paths.iterator()
      while it.hasNext do
        val file = it.next()
        if file.toString.endsWith(".gz") then
          val reader = new java.io.BufferedReader(
            new java.io.InputStreamReader(
              new java.util.zip.GZIPInputStream(Files.newInputStream(file)),
              java.nio.charset.StandardCharsets.UTF_8
            )
          )
          try
            var line = reader.readLine()
            while line != null do
              val pair = Wire
                .readValidated[CoauthorPairCandidateV3](line)
                .fold(e => fail(e.message), identity)
              assertEquals(pair.teamSize, 501)
              assertEquals(pair.workId, work)
              assertEquals(pair.provenance.runId, result.runId)
              count += 1
              line = reader.readLine()
          finally reader.close()
    finally paths.close()
    assertEquals(count, 125250L)
    println(s"large team: size=501 pairs=$count oversize=${counters("OVERSIZE_AUTHOR_TEAMS")}")
  }

  test("J07 and J08 are deterministic: equal logical output for any reducer count") {
    val again = chain(Some(xml), max = 5, r7 = 1)
    assertEquals(again.j7.runId, small.j7.runId)
    assertEquals(again.j8.runId, small.j8.runId)
    Seq("authorship", "teams", "rejects").foreach(n =>
      assertEquals(
        sortedPartLines(jp(again.j7.jobDir).resolve(n)),
        sortedPartLines(jp(small.j7.jobDir).resolve(n)),
        n
      )
    )
    Seq("pairs", "oversize-teams").foreach(n =>
      assertEquals(
        sortedPartLines(jp(again.j8.jobDir).resolve(n)),
        sortedPartLines(jp(small.j8.jobDir).resolve(n)),
        n
      )
    )
    assertEquals(again.j8.counters.toMap, small.j8.counters.toMap)
  }

  test("paths hold snapshot and run ID, outputs are gzip, rerun is skipped") {
    assert(
      small.j7.jobDir.toString
        .contains("snapshot=dblp.2026-11-01/run_id=" + small.j7.runId.stripPrefix("run:"))
    )
    assert(small.j8.jobDir.toString.endsWith("J08-coauthor-pair-expansion"))
    assert(
      Files.list(jp(small.j8.jobDir).resolve("pairs")).toArray.exists(_.toString.endsWith(".gz"))
    )
    assert(Files.exists(jp(small.j8.jobDir).resolve("_run-manifest.json")))
    val again = J08.run(
      J08.Spec(
        new Path(small.j7.jobDir, "teams"),
        new Path(small.j8.jobDir.getParent.getParent.getParent.toUri),
        "dblp",
        "2026-11-01",
        "test",
        1,
        digest,
        inputRunIds = Vector(small.j7.runId),
        maxTeamSize = 5
      ),
      localConf(tempDir("tj-w9"))
    )
    assert(again.skipped)
  }

  test("J07 and J08 reject malformed, invalid and duplicate input into the reject output") {
    val goodWork = read[WorkRecord](small.j1.jobDir, "works").find(_.workId.endsWith("P3")).get
    val line = Wire.write(goodWork)
    val in7 = tempDir("rej7")
    Files.write(
      in7.resolve("works.jsonl"),
      Seq(line, line, "not json", """{"recordType":"WorkRecord","schemaVersion":1}""")
        .mkString("\n")
        .getBytes("UTF-8")
    )
    val out = tempDir("rej-out")
    val r7 = J07.run(
      J07.Spec(p(in7), p(out), "dblp", "2026-11-01", "test", 1, digest, reducers = 2),
      localConf(tempDir("rej7w"))
    )
    val c7 = r7.counters.toMap
    assertEquals(c7("INPUT_RECORDS"), 4L)
    assertEquals(c7("ACCEPTED_RECORDS"), 1L)
    assertEquals(c7("REJECTED_RECORDS"), 3L)
    assertEquals(c7("DUPLICATE_RECORDS"), 1L)
    assertEquals(c7("MALFORMED_RECORDS"), 1L)
    assertEquals(c7("SCHEMA_FAILURE_RECORDS"), 1L)
    assertEquals(c7("REJECTS_WRITTEN"), 3L)
    assertEquals(read[RejectRecord](r7.jobDir, "rejects").size, 3)

    val team = read[PublicationTeam](small.j7.jobDir, "teams").find(_.workId.endsWith("P3")).get
    val badProv = team.copy(mentionIds = team.mentionIds.dropRight(1))
    val in8 = tempDir("rej8")
    Files.write(
      in8.resolve("teams.jsonl"),
      Seq(
        Wire.write(team),
        Wire.write(badProv),
        "{",
        """{"recordType":"PublicationTeam","schemaVersion":1}"""
      )
        .mkString("\n")
        .getBytes("UTF-8")
    )
    val r8 = J08.run(
      J08.Spec(p(in8), p(out), "dblp", "2026-11-01", "test", 1, digest),
      localConf(tempDir("rej8w"))
    )
    val c8 = r8.counters.toMap
    assertEquals(c8("INPUT_RECORDS"), 4L)
    assertEquals(c8("ACCEPTED_RECORDS"), 1L)
    assertEquals(c8("REJECTED_RECORDS"), 3L)
    assertEquals(c8("MALFORMED_RECORDS"), 1L)
    assertEquals(c8("SCHEMA_FAILURE_RECORDS"), 2L)
    assertEquals(c8("EMITTED_PAIRS"), 3L)
    assertEquals(read[RejectRecord](r8.jobDir, "rejects").size, 3)
  }

  test("expand: pair order follows the core rule whatever the team order") {
    val run = RunContext(small.j8.runId, "snapshot:dblp:2026-11-01", J08.PolicyVersion, J08.JobName)
    val ids = Vector("mention:" + "c" * 32, "mention:" + "a" * 32, "mention:" + "b" * 32).map(m =>
      StableIds.scholarChainResearcherId(m).toOption.get
    )
    val prov = Provenance(
      SourceType.Dblp,
      Vector("work:dblp:conf/x/T"),
      Some(run.snapshotId),
      run.runId,
      Some("p"),
      None
    )
    val mentions = Vector(0, 1, 2).map(StableIds.mentionId(SourceType.Dblp, "conf/x/T", _))
    val team =
      PublicationTeam("work:dblp:conf/x/T", Some(2020), ids, mentions, Vector(0, 1, 2), 3, prov)
    assertEquals(Validation.validate(team).isRight, true)
    val pairs = J08.expand(team, run).toVector
    assertEquals(pairs.size, 3)
    val byResearcher = ids.zip(mentions.zip(Vector(0, 1, 2))).toMap
    pairs.foreach { x =>
      assert(StableIds.isCanonicalPair(x.researcherA, x.researcherB))
      assertEquals(Validation.validate(x).isRight, true)
      assertEquals((x.mentionIdA, x.positionA), byResearcher(x.researcherA))
      assertEquals((x.mentionIdB, x.positionB), byResearcher(x.researcherB))
    }
    // Swap case: author order and canonical order differ for at least one pair.
    assert(pairs.exists(x => x.positionA > x.positionB), pairs.toString)
    assert(pairs.exists(x => x.positionA < x.positionB), pairs.toString)
  }

  test("sample: J01 into J07 into J08, largest team and pair expansion") {
    val s = chain(None, max = 500)
    val teams = read[PublicationTeam](s.j7.jobDir, "teams")
    val pairs = read[CoauthorPairCandidateV3](s.j8.jobDir, "pairs")
    val c7 = s.j7.counters.toMap
    val c8 = s.j8.counters.toMap
    assertEquals(c7("INPUT_RECORDS"), 24L)
    assertEquals(c7("AUTHORSHIP_WRITTEN"), 59L)
    assertEquals(teams.size.toLong, 15L)
    assertEquals(c7("WORKS_WITHOUT_AUTHORS"), 9L)
    assertEquals(teams.map(_.teamSize).max, 8)
    assertEquals(pairs.size.toLong, teams.map(t => t.teamSize.toLong * (t.teamSize - 1) / 2).sum)
    assertEquals(c8("EMITTED_PAIRS"), pairs.size.toLong)
    assertEquals(c8("INPUT_RECORDS"), 15L)
    assertEquals(pairs.groupBy(_.workId).values.map(_.size).max, 28)
    println(s"sample: teams=${teams.size} maxTeam=8 largestExpansion=28 pairs=${pairs.size}")
  }
