package scholarchain.adversarial

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}
import java.util.zip.GZIPInputStream

import scala.collection.mutable
import scala.io.Source
import scala.jdk.CollectionConverters.*
import scala.util.Using

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{Path as HadoopPath}

import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.Validator
import scholarchain.core.wire.{RecordCodec, Wire}
import scholarchain.hadoop.dblp.DblpExtractJob
import scholarchain.hadoop.link.{
  BlockingKeyJob,
  CandidateJoinJob,
  ExactIdentifierIndexJob,
  ExactIdentifierJoinJob,
  LinkJobSupport
}
import scholarchain.hadoop.team.{CoauthorPairExpansionJob, PublicationTeamJob}

class Phase4HadoopSuite extends munit.FunSuite {
  private val label = "adversarial"
  private val codeVersion = "p04-t11"
  private val configVersion = 1
  private val configDigest = fingerprint("phase 4 adversarial fixtures")
  private val dblp = SourceType.Dblp
  private val openAlex = WireEnum.fromWire(SourceType.values, "OPENALEX").get

  private def fingerprint(input: String): String = s"sha256:${IdHash.sha256Hex(input)}"

  private def workspace(test: Path => Unit): Unit = {
    val root = Files.createTempDirectory("scholarchain-phase4-")
    try test(root)
    finally
      Using.resource(Files.walk(root)) { files =>
        files.iterator().asScala.toVector.reverse.foreach(Files.deleteIfExists)
      }
  }

  private def localConf(root: Path): Configuration = {
    val conf = new Configuration()
    conf.set("fs.defaultFS", "file:///")
    conf.set("mapreduce.framework.name", "local")
    conf.set("hadoop.tmp.dir", root.resolve("hadoop-tmp").toString)
    conf.set("mapreduce.cluster.local.dir", root.resolve("hadoop-local").toString)
    conf.set("yarn.app.mapreduce.am.staging-dir", root.resolve("hadoop-staging").toString)
    conf.setInt("mapreduce.client.completion.pollinterval", 50)
    conf.setInt("mapreduce.task.io.sort.mb", 8)
    conf
  }

  private def hadoop(path: Path): HadoopPath = new HadoopPath(path.toUri)
  private def local(path: HadoopPath): Path = Paths.get(path.toUri)

  private def foreachLine(dir: Path)(consume: String => Unit): Unit = {
    if (Files.isDirectory(dir)) {
      Using.resource(Files.list(dir)) { files =>
        files.iterator().asScala.filter(_.getFileName.toString.endsWith(".gz")).foreach { part =>
          Using.resource(Files.newInputStream(part)) { in =>
            Using.resource(Source.fromInputStream(new GZIPInputStream(in), UTF_8.name())) {
              source =>
                source.getLines().foreach(consume)
            }
          }
        }
      }
    }
  }

  private def lines(dir: Path): Vector[String] = {
    val rows = Vector.newBuilder[String]
    foreachLine(dir)(rows += _)
    rows.result()
  }

  private def decode[T: RecordCodec: Validator](line: String): T =
    Wire.readValidated[T](line).fold(error => fail(error.message), identity)

  private def records[T: RecordCodec: Validator](dir: Path): Vector[T] =
    lines(dir).map(decode[T])

  private def writeLines(path: Path, rows: Vector[String]): String = {
    val text = rows.mkString("", "\n", "\n")
    Files.writeString(path, text, UTF_8)
    fingerprint(text)
  }

  private def extract(
      root: Path,
      input: Path,
      output: String = "extracted",
      split: Long = 1024L
  ): DblpExtractJob.Result = {
    val conf = localConf(root)
    conf.setLong("mapreduce.input.fileinputformat.split.maxsize", split)
    DblpExtractJob.run(
      DblpExtractJob.Spec(
        hadoop(input),
        hadoop(root.resolve(output)),
        "dblp",
        label,
        codeVersion,
        configVersion,
        configDigest,
        reducers = 1,
        charset = "UTF-8"
      ),
      conf
    )
  }

  private def publication(key: String, title: String, body: String = ""): String =
    s"""<article key="$key"><title>$title</title>$body</article>"""

  test("malformed and truncated XML are rejected across input splits, preserving valid records") {
    workspace { root =>
      val input = Files.writeString(
        root.resolve("broken.xml"),
        "<dblp>\n" + publication("conf/adversarial/First", "A valid first record") + "\n" +
          """<article key="conf/adversarial/Broken"><title>Bad nesting</author></article>""" +
          "\n" + publication("conf/adversarial/Next", "A valid record after the error") +
          "\n" + """<article key="conf/adversarial/Truncated"><title>Ends here""",
        UTF_8
      )
      val narrow = extract(root, input, "narrow", split = 61)
      val wide = extract(root, input, "wide")
      val rerun = extract(root, input, "narrow", split = 61)
      assert(!narrow.skipped && !wide.skipped && rerun.skipped)
      assertEquals(narrow.runId, wide.runId)
      assertEquals(narrow.runId, rerun.runId)

      val output = local(narrow.jobDir)
      val works = records[WorkRecord](output.resolve("works"))
      val rejects = records[RejectRecord](output.resolve("rejects"))
      assertEquals(
        works.map(_.sourceRecordId).sorted,
        Vector("conf/adversarial/First", "conf/adversarial/Next")
      )
      assertEquals(rejects.map(_.reason.wire), Vector.fill(2)("MALFORMED_RECORD"))
      assertEquals(rejects.map(_.inputLocation).distinct.size, 2)
      assert(rejects.forall(_.provenance.runId == narrow.runId))
      assertEquals(works.toSet, records[WorkRecord](local(wide.jobDir).resolve("works")).toSet)
      assertEquals(
        rejects.toSet,
        records[RejectRecord](local(wide.jobDir).resolve("rejects")).toSet
      )
      val counters = narrow.counters.toMap
      assertEquals(counters("INPUT_RECORDS"), 4L)
      assertEquals(counters("REJECTED_RECORDS"), 2L)
    }
  }

  test(
    "UTF-8 XML preserves author order, normalizes accents and keeps cross-script names distinct"
  ) {
    workspace { root =>
      val body =
        "<author>Zoë 0001</author><author>Zoe\u0308 0002</author>" +
          "<author>Ana Kim</author><author>\u0410na Kim</author><author>王 小明</author>"
      val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
        "<!DOCTYPE dblp SYSTEM \"absent-for-this-test.dtd\">\n<dblp>" +
        publication("conf/adversarial/Unicode", " Caf&eacute; <i>Graph</i>\n ＡＢＣ ", body) +
        "</dblp>"
      val input = Files.writeString(root.resolve("unicode.xml"), xml, UTF_8)
      val result = extract(root, input, split = 73)
      val output = local(result.jobDir)
      val works = records[WorkRecord](output.resolve("works"))
      assertEquals(works.size, 1)
      val work = works.head
      assertEquals(work.title, "Café Graph ＡＢＣ")
      assertEquals(work.normalizedTitle, "cafe graph abc")
      assertEquals(
        work.authors.map(_.rawName),
        Vector("Zoë 0001", "Zoe\u0308 0002", "Ana Kim", "\u0410na Kim", "王 小明")
      )
      assertEquals(
        work.authors.map(_.normalizedName),
        Vector("zoe", "zoe", "ana kim", "\u0430na kim", "王 小明")
      )
      assertEquals(work.authors.map(_.position), Vector(0, 1, 2, 3, 4))
      assertEquals(work.authors.map(_.mentionId).distinct.size, 5)
      assertEquals(records[RejectRecord](output.resolve("rejects")), Vector.empty[RejectRecord])
    }
  }

  test(
    "J01 rejects missing required fields and retains papers with absent or invalid optional data"
  ) {
    workspace { root =>
      val xml = "<dblp><article><title>Missing key</title></article>" +
        """<article key="conf/adversarial/NoTitle"><author>Test Author</author></article>""" +
        publication("ms/Optional", "Missing optional data") +
        publication(
          "ms/Dropped",
          "Invalid optional data",
          """<year>20X5</year><author orcid="0000-0002-1825-0098">Test Author</author>"""
        ) + "</dblp>"
      val input = Files.writeString(root.resolve("missing.xml"), xml, UTF_8)
      val result = extract(root, input)
      val output = local(result.jobDir)
      val works = records[WorkRecord](output.resolve("works")).map(w => w.sourceRecordId -> w).toMap
      assertEquals(works.keySet, Set("ms/Optional", "ms/Dropped"))
      assert(works.values.forall(w => w.year.isEmpty && w.venueId.isEmpty && w.doi.isEmpty))
      assertEquals(works("ms/Optional").authors, Vector.empty[AuthorMention])
      assertEquals(works("ms/Dropped").authors.map(_.orcid), Vector(None))

      val rejects = records[RejectRecord](output.resolve("rejects"))
      assertEquals(rejects.size, 4)
      assert(rejects.forall(_.provenance.runId == result.runId))
      val counters = result.counters.toMap
      assertEquals(counters("INPUT_RECORDS"), 4L)
      assertEquals(counters("ACCEPTED_RECORDS"), 2L)
      assertEquals(counters("REJECTED_RECORDS"), 2L)
      assertEquals(counters("MISSING_KEY_RECORDS"), 1L)
      assertEquals(counters("FIELD_DROPS"), 2L)
      assertEquals(counters("REJECTS_WRITTEN"), 4L)
    }
  }

  private def syntheticWork(
      source: SourceType,
      sourceId: String,
      author: String,
      doi: Option[String] = None,
      arxiv: Option[String] = None,
      orcid: Option[String] = None
  ): WorkRecord = {
    val dataset = if (source == dblp) "dblp" else "openalex"
    val snapshot = s"snapshot:$dataset:$label"
    val runId = StableIds.runId(
      "fixture",
      codeVersion,
      configVersion,
      configDigest,
      1,
      Vector(snapshot),
      Vector.empty,
      Map.empty
    )
    val provenance =
      Provenance(source, Vector(sourceId), Some(snapshot), runId, Some("fixture-v1"), None)
    val workId = StableIds.workId(source, sourceId).fold(error => fail(error.message), identity)
    val mention = AuthorMention(
      StableIds.mentionId(source, sourceId, 0),
      workId,
      0,
      author,
      author.toLowerCase(java.util.Locale.ROOT),
      orcid,
      None,
      None,
      Vector.empty,
      provenance
    )
    WorkRecord(
      workId,
      source,
      sourceId,
      "Shared Fixture",
      "shared fixture",
      Some(2023),
      None,
      doi,
      arxiv,
      Vector(mention),
      None,
      provenance
    )
  }

  private def linkSpec(input: Path, output: Path, digest: String): LinkJobSupport.Spec =
    LinkJobSupport.Spec(
      hadoop(input),
      hadoop(output),
      "dblp",
      label,
      codeVersion,
      configVersion,
      configDigest,
      reducers = 1,
      maxBlockSize = 3,
      inputFingerprint = digest
    )

  private def index(root: Path, dataset: String, works: Vector[WorkRecord]): Vector[String] = {
    val input = root.resolve(s"$dataset.jsonl")
    val digest = writeLines(input, works.map(Wire.write(_)))
    val spec = ExactIdentifierIndexJob.Spec(
      hadoop(input),
      hadoop(root.resolve("indexed")),
      dataset,
      label,
      codeVersion,
      configVersion,
      configDigest,
      inputFingerprint = digest
    )
    val result = ExactIdentifierIndexJob.run(spec, localConf(root))
    lines(local(result.jobDir).resolve("index"))
  }

  test("duplicate DOI evidence cannot multiply matches, and conflicting work IDs stay in review") {
    workspace { root =>
      val left =
        syntheticWork(dblp, "conf/adversarial/Replay", "Replay Author", Some("10.4242/replay"))
      val right = syntheticWork(openAlex, "W101", "Replay Author", Some("10.4242/replay"))
      val conflictA = syntheticWork(
        dblp,
        "conf/adversarial/Conflict",
        "Conflict Author",
        Some("10.4242/conflict"),
        Some("2407.01234"),
        Some("0000-0002-1825-0097")
      )
      val conflictB = syntheticWork(
        openAlex,
        "W202",
        "Conflict Author",
        Some("10.4242/conflict"),
        Some("2407.01235")
      )
      val assertions = index(root, "dblp", Vector(left, left, conflictA)) ++
        index(root, "openalex", Vector(right, conflictB))
      val keys = assertions.map(decode[ExactIdentifierKey])
      assertEquals(keys.count(k => k.subjectId == left.workId && k.idValue == "10.4242/replay"), 2)
      val mentionKeys = keys.filter(_.idType.wire == "ORCID")
      assertEquals(mentionKeys.map(_.subjectId), Vector(conflictA.authors.head.mentionId))

      val input = root.resolve("assertions.jsonl")
      val digest = writeLines(input, assertions)
      val base = root.resolve("joined")
      val result = ExactIdentifierJoinJob.run(linkSpec(input, base, digest), localConf(root))
      val output = local(result.jobDir)
      val matches = records[MatchCandidate](output.resolve("matches"))
      assertEquals(
        matches.map(c => Set(c.leftId, c.rightId)),
        Vector(Set(left.workId, right.workId))
      )
      assertEquals(matches.head.blockSource.wire, "EXACT_IDENTIFIER")
      assert(matches.head.features.exists(f => f.name == "exactIdentifier" && f.value == 1.0))
      assertEquals(matches.head.provenance.runId, result.runId)
      assertEquals(result.counters.toMap.apply("CONFLICT_RECORDS"), 1L)
      val conflicts = lines(output.resolve("conflicts")).map(ujson.read(_))
      assertEquals(conflicts.map(_("recordType").str), Vector("ExactPairConflict"))
      assertEquals(conflicts.map(_("schemaVersion").num), Vector(1.0))

      val subjectStages = Using.resource(Files.walk(base)) { paths =>
        paths.iterator().asScala.filter(_.getFileName.toString == "J04-subject-conflicts").toVector
      }
      assertEquals(subjectStages.size, 1)
      val subjectStage = subjectStages.head
      val counters = ujson.read(Files.readString(subjectStage.resolve("_counters.json"), UTF_8))
      assertEquals(counters("DUPLICATE_RECORDS").num, 1.0)
      assertEquals(records[ExactIdentifierKey](subjectStage.resolve("deferred")), mentionKeys)
    }
  }

  test(
    "common-name blocks over the cap go to review in full, while bounded controls yield candidates"
  ) {
    workspace { root =>
      val common = Vector.tabulate(12) { position =>
        if (position % 2 == 0)
          syntheticWork(dblp, s"conf/adversarial/Common$position", "Wei Wang")
        else syntheticWork(openAlex, s"W${300 + position}", "Wei Wang")
      }
      val control = Vector(
        syntheticWork(dblp, "conf/adversarial/ControlA", "Mira Qadir"),
        syntheticWork(openAlex, "W999", "Mira Qadir")
      )
      val input = root.resolve("names.jsonl")
      val digest = writeLines(input, (common ++ control).map(Wire.write(_)))
      val blocked =
        BlockingKeyJob.run(linkSpec(input, root.resolve("blocked"), digest), localConf(root))
      val blockInput = local(blocked.jobDir).resolve("blocks")
      val rows = lines(blockInput).map(ujson.read(_))
      val commonIds = common.map(_.authors.head.mentionId).toSet
      val controlIds = control.map(_.authors.head.mentionId).toSet
      val fullName = rows.filter(_("blockSource").str == "NAME_FULL")
      val commonFullName = fullName.filter(row => commonIds(row("subjectId").str))
      assertEquals(commonFullName.map(_("subjectId").str).toSet, commonIds)
      val fullNameKeys = commonFullName.map(_("blockKey").str).distinct
      assertEquals(fullNameKeys.size, 1)
      val overloaded = fullNameKeys.head
      val fallbackIds =
        rows.filter(_("blockSource").str == "NAME_INITIAL").map(_("subjectId").str).toSet
      assert(commonIds.subsetOf(fallbackIds))

      val result = CandidateJoinJob.run(
        linkSpec(blockInput, root.resolve("candidates"), fingerprint(s"${blocked.runId}/blocks")),
        localConf(root)
      )
      val output = local(result.jobDir)
      val reviewRows = lines(output.resolve("oversize")).map(ujson.read(_))
      val reviewed = reviewRows.filter(_("blockKey").str == overloaded)
      assertEquals(reviewed.map(_("subjectId").str).sorted, commonIds.toVector.sorted)
      assert(result.counters.toMap.apply("OVERSIZE_BLOCKS") >= 1L)

      val candidates = records[MatchCandidate](output.resolve("candidates"))
      assert(candidates.forall(_.blockKey != overloaded))
      val bounded =
        candidates.filter(c => c.blockSource.wire == "NAME_FULL" && c.kind.wire == "RESEARCHER")
      assertEquals(bounded.map(c => Set(c.leftId, c.rightId)), Vector(controlIds))
      assertEquals(bounded.head.provenance.runId, result.runId)
    }
  }

  test("J07 and J08 expand every team, including all 125250 unique pairs for 501 authors") {
    workspace { root =>
      val expectedCounts = Map(1 -> 0, 2 -> 1, 3 -> 3, 7 -> 21, 501 -> 125250)
      val xml = expectedCounts.keys.toVector.sorted
        .map { size =>
          val authors =
            (1 to size).reverseIterator.map(n => s"<author>Author $n Example</author>").mkString
          publication(s"conf/adversarial/Team$size", s"Team $size", s"<year>2023</year>$authors")
        }
        .mkString("<dblp>", "\n", "</dblp>")
      val input = Files.writeString(root.resolve("teams.xml"), xml, UTF_8)
      val extracted = extract(root, input, split = 65536)
      val teamResult = PublicationTeamJob.run(
        PublicationTeamJob.Spec(
          hadoop(local(extracted.jobDir).resolve("works")),
          hadoop(root.resolve("team-output")),
          "dblp",
          label,
          codeVersion,
          configVersion,
          configDigest,
          inputRunIds = Vector(extracted.runId),
          reducers = 1
        ),
        localConf(root)
      )
      val teamInput = local(teamResult.jobDir).resolve("teams")
      val teams = records[PublicationTeam](teamInput)
      assertEquals(teams.map(_.teamSize).sorted, expectedCounts.keys.toVector.sorted)
      teams.foreach { team =>
        val sourceId = s"conf/adversarial/Team${team.teamSize}"
        assertEquals(team.workId, s"work:dblp:$sourceId")
        assertEquals(team.positions, (0 until team.teamSize).toVector)
        assertEquals(team.mentionIds, team.positions.map(StableIds.mentionId(dblp, sourceId, _)))
        assertEquals(team.provenance.runId, teamResult.runId)
      }

      val result = CoauthorPairExpansionJob.run(
        CoauthorPairExpansionJob.Spec(
          hadoop(teamInput),
          hadoop(root.resolve("pair-output")),
          "dblp",
          label,
          codeVersion,
          configVersion,
          configDigest,
          inputRunIds = Vector(teamResult.runId),
          maxTeamSize = 500
        ),
        localConf(root)
      )
      val output = local(result.jobDir)
      val teamByWork = teams.map(t => t.workId -> t).toMap
      val positionsSeen = teams.map(t => t.workId -> mutable.BitSet.empty).toMap
      foreachLine(output.resolve("pairs")) { line =>
        val pair = decode[CoauthorPairCandidateV3](line)
        val team = teamByWork(pair.workId)
        assertEquals(pair.teamSize, team.teamSize)
        assertEquals(pair.year, Some(2023))
        assert(pair.researcherA.compareTo(pair.researcherB) < 0)
        assertEquals(pair.researcherA, team.researcherIds(pair.positionA))
        assertEquals(pair.researcherB, team.researcherIds(pair.positionB))
        assertEquals(pair.mentionIdA, team.mentionIds(pair.positionA))
        assertEquals(pair.mentionIdB, team.mentionIds(pair.positionB))
        assertEquals(pair.provenance.sourceRecordIds, Vector(pair.workId))
        assertEquals(pair.provenance.runId, result.runId)
        val low = math.min(pair.positionA, pair.positionB)
        val high = math.max(pair.positionA, pair.positionB)
        assert(positionsSeen(pair.workId).add(low * team.teamSize + high), s"duplicate pair $pair")
      }
      val counts = teams.map(t => t.teamSize -> positionsSeen(t.workId).size).toMap
      assertEquals(counts, expectedCounts)
      assertEquals(
        records[PublicationTeam](output.resolve("oversize-teams")),
        teams.filter(_.teamSize == 501)
      )
      val counters = result.counters.toMap
      assertEquals(counters("EMITTED_PAIRS"), 125275L)
      assertEquals(counters("TEAMS_WITHOUT_PAIRS"), 1L)
      assertEquals(counters("OVERSIZE_AUTHOR_TEAMS"), 1L)
      assertEquals(counters("OVERSIZE_TEAMS_WRITTEN"), 1L)
    }
  }
}
