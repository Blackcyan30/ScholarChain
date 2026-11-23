package scholarchain.core

import scala.io.Source

import munit.FunSuite

import scholarchain.core.Fixtures.*
import scholarchain.core.ids.{ExternalIds, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.{Rule, Validation, Validator}
import scholarchain.core.wire.{RecordCodec, Wire}

/** P04-T1: MatchCandidate, ExactIdentifierKey, RejectRecord, and the settled DBLP key and OpenAlex
  * leading-zero rules.
  */
class PipelineRecordsSuite extends FunSuite:

  private def assertRule[T: Validator](t: T, path: String, rule: Rule)(using munit.Location) =
    val es = Validation.errors(t)
    assert(
      es.exists(e => e.path == path && e.rule == rule),
      s"expected $rule at $path, got: ${es.map(_.render).mkString("; ")}"
    )

  // MatchCandidate -------------------------------------------------------------------------

  test("candidate ID is pair-order independent, deterministic and block and policy sensitive") {
    val (l, r) = (matchCandidate.leftId, matchCandidate.rightId)
    def id(a: String, b: String, block: String, pv: String) =
      StableIds.matchCandidateId(CandidateKind.Researcher, a, b, block, pv)
    assertEquals(id(l, r, "carberry j", "block-v1"), matchCandidate.candidateId)
    assertEquals(id(r, l, "carberry j", "block-v1"), matchCandidate.candidateId)
    assertNotEquals(id(l, r, "carberry", "block-v1"), matchCandidate.candidateId)
    assertNotEquals(id(l, r, "carberry j", "block-v2"), matchCandidate.candidateId)
    assertNotEquals(
      StableIds.matchCandidateId(CandidateKind.Work, l, r, "carberry j", "block-v1"),
      matchCandidate.candidateId
    )
    assert(StableIds.isMatchCandidateId(matchCandidate.candidateId))
    assert(StableIds.isStableId(matchCandidate.candidateId))
    intercept[IllegalArgumentException](id(l, l, "b", "p"))
  }

  test("candidate validation: pair order, kind of IDs, features, provenance, ID formula") {
    val m = matchCandidate
    assertRule(m.copy(leftId = m.rightId, rightId = m.leftId), "leftId", Rule.PairOrder)
    assertRule(m.copy(rightId = m.leftId), "leftId", Rule.PairOrder)
    assertRule(m.copy(kind = CandidateKind.Work), "leftId", Rule.MalformedId)
    assertRule(m.copy(blockKey = " "), "blockKey", Rule.Required)
    assertRule(m.copy(candidateId = "candidate:00"), "candidateId", Rule.MalformedId)
    assertRule(m.copy(blockKey = "other"), "candidateId", Rule.IdMismatch)
    assertRule(m.copy(leftSourceRecordId = ""), "leftSourceRecordId", Rule.Required)
    val fs = m.features
    assertRule(m.copy(features = fs.reverse), "features", Rule.Consistency)
    assertRule(m.copy(features = fs :+ fs.last), "features", Rule.Consistency)
    assertRule(
      m.copy(features = Vector(MatchFeature("a", Double.NaN))),
      "features[0].value",
      Rule.Range
    )
    assertRule(
      m.copy(features = Vector(MatchFeature("Name Similarity", 1.0))),
      "features[0].name",
      Rule.MalformedId
    )
    val noPolicy = m.provenance.copy(policyVersion = None)
    assertRule(m.copy(provenance = noPolicy), "provenance.policyVersion", Rule.MissingProvenance)
    val noRun = m.provenance.copy(sourceRecordIds = Vector.empty)
    assertRule(m.copy(provenance = noRun), "provenance.sourceRecordIds", Rule.MissingProvenance)
    assertRule(
      m.copy(provenance = m.provenance.copy(sourceRecordIds = Vector(m.leftId))),
      "provenance.sourceRecordIds",
      Rule.Consistency
    )
  }

  test("candidate with work IDs validates; empty features are allowed") {
    val (l, r) = StableIds.canonicalPair(workId, workId2)
    val m = matchCandidate.copy(
      candidateId = StableIds.matchCandidateId(CandidateKind.Work, l, r, "t:2019", "block-v1"),
      kind = CandidateKind.Work,
      leftId = l,
      rightId = r,
      blockKey = "t:2019",
      blockSource = BlockSource.TitleYear,
      features = Vector.empty,
      provenance = derived(Vector(l, r), "block-v1")
    )
    assertEquals(Validation.errors(m), Vector.empty)
  }

  test("candidate bytes are stable: equal inputs encode to equal text") {
    import RecordCodec.given
    assertEquals(Wire.write(matchCandidate), Wire.write(matchCandidate.copy()))
  }

  // ExactIdentifierKey ---------------------------------------------------------------------

  test("exact identifier key: value normal form per type, subject kind per type") {
    val k = exactIdentifierKey
    assertEquals(Validation.errors(k), Vector.empty)
    assertRule(k.copy(idValue = "https://doi.org/10.1234/X"), "idValue", Rule.MalformedId)
    assertRule(k.copy(subjectId = mention0.mentionId), "subjectId", Rule.MalformedId)
    val o = k.copy(idType = ExactIdType.Orcid, idValue = orcid, subjectId = mention0.mentionId)
    assertEquals(Validation.errors(o), Vector.empty)
    assertRule(o.copy(subjectId = workId), "subjectId", Rule.MalformedId)
    assertRule(o.copy(idValue = "0000-0002-1825-0098"), "idValue", Rule.MalformedId)
    val oa = o.copy(idType = ExactIdType.OpenAlexAuthor, idValue = "A1000000001")
    assertEquals(Validation.errors(oa), Vector.empty)
    assertRule(oa.copy(idValue = "W1000000001"), "idValue", Rule.MalformedId)
    assertRule(
      k.copy(provenance = k.provenance.copy(sourceRecordIds = Vector.empty)),
      "provenance.sourceRecordIds",
      Rule.MissingProvenance
    )
  }

  // RejectRecord ---------------------------------------------------------------------------

  test("reject record: ID formula, required fields, excerpt bound, provenance") {
    val r = rejectRecord
    assertEquals(Validation.errors(r), Vector.empty)
    assertRule(r.copy(inputLocation = "other"), "rejectId", Rule.IdMismatch)
    assertRule(r.copy(reason = RejectReason.MalformedRecord), "rejectId", Rule.IdMismatch)
    assertRule(r.copy(rejectId = "reject:1"), "rejectId", Rule.MalformedId)
    assertRule(r.copy(detail = ""), "detail", Rule.Required)
    assertRule(r.copy(rawExcerpt = Some("x" * 1001)), "rawExcerpt", Rule.Range)
    assertEquals(Validation.errors(r.copy(rawExcerpt = Some("x" * 1000))), Vector.empty)
    assertRule(
      r.copy(provenance = r.provenance.copy(snapshotId = None)),
      "provenance.snapshotId",
      Rule.MissingProvenance
    )
  }

  test("reject ID is deterministic and run sensitive") {
    val args = ("dblp-extract", SourceType.Dblp, "loc", RejectReason.MalformedRecord)
    def id(run: String) = StableIds.rejectId(args._1, args._2, args._3, args._4, run)
    assertEquals(id(runId), id(runId))
    assertNotEquals(id(runId), id(workId))
  }

  // Settled key rules ----------------------------------------------------------------------

  test("DBLP record key rule accepts every key of the DBLP sample and real key shapes") {
    val xml = Source.fromFile("datasets/samples/dblp/dblp-sample.xml", "UTF-8").mkString
    val keys = "key=\"([^\"]+)\"".r.findAllMatchIn(xml).map(_.group(1)).toVector.distinct
    assert(keys.nonEmpty)
    keys.foreach(k => assert(ExternalIds.isDblpRecordKey(k), k))
    val real = Seq(
      "journals/corr/abs-1706-03762",
      "conf/nips/Smith:J01",
      "books/sp/Doe_Roe10",
      "series/lncs/X.Y12",
      "tr/ibm/RC12345",
      "phd/Ley2006",
      "conf/dac/TsengLHS15"
    )
    real.foreach(k => assert(ExternalIds.isDblpRecordKey(k), k))
    for bad <- Seq(
        "homepages/00/0001",
        "Conf/dac/X",
        "conf",
        "conf//x",
        "conf/da c/x",
        "/conf/x",
        ""
      )
    do assert(!ExternalIds.isDblpRecordKey(bad), bad)
  }

  test("OpenAlex IDs: a leading zero is rejected, never stripped") {
    val all = Set('W', 'A')
    for bad <- Seq("W0123", "A0", "https://openalex.org/W0123", "W") do
      assert(ExternalIds.normalizeOpenAlex(bad, all).isLeft, bad)
    assertEquals(ExternalIds.normalizeOpenAlex("w2064053341", all), Right("W2064053341"))
    assertEquals(
      ExternalIds.normalizeOpenAlex("https://openalex.org/works/W10", all),
      Right("W10")
    )
  }
