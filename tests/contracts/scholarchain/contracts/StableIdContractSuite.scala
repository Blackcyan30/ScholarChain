package scholarchain.contracts

import java.text.Normalizer

import scala.util.Try

import scholarchain.contracts.ContractSupport.*
import scholarchain.core.ids.{ExternalIds, IdHash, Normalization, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.Validation

/** Stable IDs (spec "Required stable ID principles", MODULE.md "Stable ID formulas"): determinism,
  * pair-order independence, no clock dependence, and independent recomputation of hashed IDs from
  * the documented formula, in Scala here and in Python (tests/contracts/fixtures-gen).
  */
class StableIdContractSuite extends munit.FunSuite {

  private val resA = "researcher:orcid:0000-0002-1825-0097"
  private val resB = expectedId("researcherB")
  private val dblpKey = "conf/kdd/SmithJ19"
  private val workId = "work:dblp:" + dblpKey
  private val digest = expectedId("configDigest")

  private def runIdOf(
      attempt: Int = 1,
      snapshots: Seq[String] = Seq("snapshot:dblp:2024-06-01"),
      params: Map[String, String] = Map("subset" -> "kdd", "maxRecords" -> "1000")
  ): String =
    StableIds.runId("hadoop-dblp-ingest", "0.1.0", 1, digest, attempt, snapshots, Seq.empty, params)

  // The hash itself ------------------------------------------------------------------

  test("IdHash.digest is the documented H, recomputed independently") {
    val fields = Seq("contract-request-0001")
    assertEquals(IdHash.digest("scholarchain/query/v1", fields), h("scholarchain/query/v1", fields))
    assertEquals(IdHash.HexLength, 32)
    assert(IdHash.isHex32(h("d", Seq("x"))))
    assert(!IdHash.isHex32(h("d", Seq("x")).toUpperCase))
  }

  test("textHash is sha256 of the NFC form, so NFD and NFC text hash the same") {
    val nfc = "José Müller"
    val nfd = Normalizer.normalize(nfc, Normalizer.Form.NFD)
    assertNotEquals(nfc, nfd)
    assertEquals(IdHash.textHash(nfc), textHashOf(nfc))
    assertEquals(IdHash.textHash(nfd), IdHash.textHash(nfc))
    assert(IdHash.textHash(nfc).matches("^sha256:[0-9a-f]{64}$"))
  }

  test("field boundaries matter: (ab, c) and (a, bc) hash differently") {
    assertNotEquals(IdHash.digest("d", Seq("ab", "c")), IdHash.digest("d", Seq("a", "bc")))
  }

  test("a field containing U+001F is refused, never silently hashed") {
    val r = Try(StableIds.coauthorEdgeId(resA, resB, 2010, 2024, "graph\u001fv1"))
    assert(r.isFailure, s"got $r")
    assert(r.failed.get.isInstanceOf[IllegalArgumentException], r.failed.get.toString)
  }

  // Coauthor edge ID ---------------------------------------------------------------

  test("coauthor edge ID: deterministic, pair-order independent, documented formula") {
    val ab = StableIds.coauthorEdgeId(resA, resB, 2010, 2024, "graph-v1")
    val ba = StableIds.coauthorEdgeId(resB, resA, 2010, 2024, "graph-v1")
    assertEquals(ab, ba)
    assertEquals(
      (1 to 50).map(_ => StableIds.coauthorEdgeId(resB, resA, 2010, 2024, "graph-v1")).toSet,
      Set(ab)
    )
    val independent =
      "coauthor:" + h("scholarchain/coauthor-edge/v1", Seq(resA, resB, "2010", "2024", "graph-v1"))
    assertEquals(ab, independent)
    assertEquals(ab, expectedId("coauthorEdge"))
    assert(StableIds.isCoauthorEdgeId(ab))
  }

  test("coauthor edge ID changes with the window and with the policy version") {
    val base = StableIds.coauthorEdgeId(resA, resB, 2010, 2024, "graph-v1")
    assertNotEquals(StableIds.coauthorEdgeId(resA, resB, 2011, 2024, "graph-v1"), base)
    assertNotEquals(StableIds.coauthorEdgeId(resA, resB, 2010, 2023, "graph-v1"), base)
    assertNotEquals(StableIds.coauthorEdgeId(resA, resB, 2010, 2024, "graph-v2"), base)
  }

  test("coauthor edge ID refuses a self pair") {
    intercept[IllegalArgumentException](
      StableIds.coauthorEdgeId(resA, resA, 2010, 2024, "graph-v1")
    )
  }

  // Pair helpers --------------------------------------------------------------------

  test("canonicalPair sorts ascending by String.compareTo and refuses a self pair") {
    assertEquals(StableIds.canonicalPair(resB, resA), (resA, resB))
    assertEquals(StableIds.canonicalPair(resA, resB), (resA, resB))
    assert(StableIds.isCanonicalPair(resA, resB))
    assert(!StableIds.isCanonicalPair(resB, resA))
    assert(!StableIds.isCanonicalPair(resA, resA))
    intercept[IllegalArgumentException](StableIds.canonicalPair(resA, resA))
  }

  test("canonicalPair orders by code unit, so an uppercase ID sorts before a lowercase one") {
    // 'Z' (0x5A) < 'a' (0x61): ordinal, not locale or case-insensitive order.
    assertEquals(StableIds.canonicalPair("x:a", "x:Z"), ("x:Z", "x:a"))
  }

  test("canonicalEndpoints sorts only COAUTHORED_WITH; every other edge class keeps direction") {
    assertEquals(
      StableIds.canonicalEndpoints(edgeClass("COAUTHORED_WITH"), resB, resA),
      (resA, resB)
    )
    EdgeClass.values.filterNot(_ == edgeClass("COAUTHORED_WITH")).foreach { ec =>
      assertEquals(StableIds.canonicalEndpoints(ec, workId, resA), (workId, resA), ec.toString)
    }
    assertEquals(
      EdgeClass.values.filter(_.undirected).toVector,
      Vector(edgeClass("COAUTHORED_WITH"))
    )
  }

  // Graph edge ID -------------------------------------------------------------------

  test("graph edge ID: documented formula, evidence distinct and sorted") {
    val id = StableIds.graphEdgeId(edgeClass("AUTHORED"), resA, workId, "graph-v1", Seq(dblpKey))
    assertEquals(id, expectedId("authoredEdge"))
    assertEquals(
      id,
      "edge:" + h(
        "scholarchain/graph-edge/v1",
        Seq("AUTHORED", resA, workId, "graph-v1", "1", dblpKey)
      )
    )
    val ev = Seq("b-rec", "a-rec", "b-rec")
    assertEquals(
      StableIds.graphEdgeId(edgeClass("AUTHORED"), resA, workId, "graph-v1", ev),
      StableIds.graphEdgeId(edgeClass("AUTHORED"), resA, workId, "graph-v1", Seq("a-rec", "b-rec"))
    )
  }

  test("graph edge ID: COAUTHORED_WITH is order independent, a directed edge is not") {
    val ev = Seq(dblpKey)
    assertEquals(
      StableIds.graphEdgeId(edgeClass("COAUTHORED_WITH"), resA, resB, "graph-v1", ev),
      StableIds.graphEdgeId(edgeClass("COAUTHORED_WITH"), resB, resA, "graph-v1", ev)
    )
    assertNotEquals(
      StableIds.graphEdgeId(edgeClass("DERIVED_FROM"), resA, resB, "graph-v1", ev),
      StableIds.graphEdgeId(edgeClass("DERIVED_FROM"), resB, resA, "graph-v1", ev)
    )
  }

  // Run ID --------------------------------------------------------------------------

  test("run ID: documented formula, recomputed independently") {
    val fields = Seq(
      "hadoop-dblp-ingest",
      "0.1.0",
      "1",
      digest,
      "1",
      "1",
      "snapshot:dblp:2024-06-01",
      "0",
      "2",
      "maxRecords",
      "1000",
      "subset",
      "kdd"
    )
    assertEquals(runIdOf(), "run:" + h("scholarchain/run/v1", fields))
    assertEquals(runIdOf(), expectedId("runId"))
    assert(StableIds.isRunId(runIdOf()))
  }

  test("run ID has no clock dependence: equal across time, and equal to the clock-free formula") {
    val first = runIdOf()
    Thread.sleep(1100) // cross at least one wall-clock second
    val second = runIdOf()
    assertEquals(second, first)
    assertEquals(second, expectedId("runId")) // computed in Python on another day
  }

  test("run ID ignores input order of snapshots and parameters, and changes with attempt") {
    val s = Seq("snapshot:dblp:2024-06-01", "snapshot:openalex:2024-05-30")
    assertEquals(runIdOf(snapshots = s), runIdOf(snapshots = s.reverse))
    val p1 = scala.collection.immutable.ListMap("a" -> "1", "b" -> "2", "c" -> "3")
    val p2 = scala.collection.immutable.ListMap("c" -> "3", "a" -> "1", "b" -> "2")
    assertEquals(runIdOf(params = p1), runIdOf(params = p2))
    assertNotEquals(runIdOf(attempt = 2), runIdOf(attempt = 1))
    assertNotEquals(runIdOf(params = Map("subset" -> "kdd")), runIdOf())
  }

  // Other hashed IDs ----------------------------------------------------------------

  test("mention ID: documented formula, position from 0") {
    val m0 = StableIds.mentionId(sourceType("DBLP"), dblpKey, 0)
    assertEquals(m0, expectedId("mention0"))
    assertEquals(m0, "mention:" + h("scholarchain/mention/v1", Seq("DBLP", dblpKey, "0")))
    assertEquals(StableIds.mentionId(sourceType("DBLP"), dblpKey, 1), expectedId("mention1"))
    assert(StableIds.isMentionId(m0))
  }

  test("researcher ID: ORCID when validated, otherwise the versioned sc1 identity hash") {
    assertEquals(
      StableIds.researcherIdFromOrcid("https://orcid.org/0000-0002-1825-0097"),
      Right(resA)
    )
    val anchor = StableIds.Anchor.dblpPerson("homepages/m/JoseMuller")
    assertEquals(anchor, Right("dblp-person:homepages/m/JoseMuller"))
    val id = anchor.flatMap(StableIds.scholarChainResearcherId)
    assertEquals(id, Right(expectedId("researcherB")))
    assertEquals(
      id,
      Right(
        "researcher:sc1:" + h(
          "scholarchain/researcher/v1",
          Seq("dblp-person:homepages/m/JoseMuller")
        )
      )
    )
    assert(StableIds.isResearcherId(resA) && StableIds.isResearcherId(resB))
  }

  test("fallback work ID: documented formula; a missing year or author is the empty field") {
    assertEquals(
      StableIds.scholarChainWorkId("graph mining at scale", Some(2019), Some("jane smith")),
      expectedId("scWork")
    )
    assertEquals(
      StableIds.scholarChainWorkId("graph mining at scale", None, None),
      expectedId("scWorkNoYear")
    )
  }

  test("fallback work ID never lets a present empty author collide with a missing one") {
    val none = StableIds.scholarChainWorkId("graph mining at scale", None, None)
    val empty = Try(StableIds.scholarChainWorkId("graph mining at scale", None, Some("")))
    assert(empty.isFailure || empty.get != none, s"Some(\"\") gave the None ID $none")
  }

  test("institution and topic sc1 IDs: documented formula") {
    assertEquals(
      StableIds.scholarChainInstitutionId("harvard university", Some("US")),
      expectedId("institution")
    )
    assertEquals(StableIds.scholarChainTopicId("graph mining"), expectedId("topic"))
  }

  test("chunk ID: documented formula with textHash and empty ordinal") {
    val th = IdHash.textHash("Jane Smith works on graph mining.")
    assertEquals(
      StableIds.chunkId(resA, "v1", documentType("RESEARCHER_PROFILE"), None, th),
      expectedId("chunk")
    )
    assertNotEquals(
      StableIds.chunkId(resA, "v1", documentType("RESEARCHER_PROFILE"), Some(0), th),
      expectedId("chunk")
    )
  }

  test("evidence, query, bundle and claim IDs: documented formulas") {
    val path = Vector(resA, workId, resB)
    val uri = "graph://coauthor-path/" + expectedId("coauthorEdge")
    val ev = StableIds.evidenceId(evidenceType("GRAPH_PATH"), None, uri, None, Some(path))
    assertEquals(ev, expectedId("evidence"))
    val q = StableIds.queryId("contract-request-0001")
    assertEquals(q, expectedId("query"))
    assertEquals(StableIds.evidenceBundleId(q, Seq(ev)), expectedId("bundle"))
    assertEquals(StableIds.evidenceBundleId(q, Seq(ev, ev)), expectedId("bundle"))
    val text = "Jane Smith coauthored with José Müller in 2019."
    assertEquals(StableIds.claimId(q, 0, text), expectedId("claim"))
    assertEquals(
      StableIds.claimId(q, 0, Normalizer.normalize(text, Normalizer.Form.NFD)),
      expectedId("claim")
    )
  }

  test("evidence ID: an accepted empty graph path never collides with no graph path") {
    // "A missing optional field is the empty string, so a present optional value is never
    // empty": None and Some(Vector()) are different inputs. Either the empty path is
    // rejected by validation, or the two IDs differ.
    val item = decoded[EvidenceItem]("EvidenceItem")
    def withPath(p: Option[Vector[String]]) = item.copy(
      graphPath = p,
      evidenceId =
        StableIds.evidenceId(item.evidenceType, item.workId, item.sourceUri, item.chunkId, p)
    )
    val none = withPath(None)
    val empty = withPath(Some(Vector.empty))
    val bothValid = Validation.errors(none).isEmpty && Validation.errors(empty).isEmpty
    assert(
      !bothValid || none.evidenceId != empty.evidenceId,
      s"both valid with ID ${none.evidenceId}"
    )
  }

  test("evidence bundle ID ignores evidence order") {
    val q = StableIds.queryId("r")
    val a = StableIds.evidenceId(evidenceType("METRIC"), None, "u1", None, None)
    val b = StableIds.evidenceId(evidenceType("METRIC"), None, "u2", None, None)
    assertEquals(StableIds.evidenceBundleId(q, Seq(a, b)), StableIds.evidenceBundleId(q, Seq(b, a)))
  }

  // Namespaced IDs and external identifiers ------------------------------------------

  test("work IDs are namespace plus the authoritative source ID") {
    assertEquals(StableIds.workId(sourceType("DBLP"), dblpKey), Right(workId))
    assertEquals(
      StableIds.workId(sourceType("DBLP"), "https://dblp.org/rec/conf/kdd/SmithJ19.html"),
      Right(workId)
    )
    assertEquals(
      StableIds.workId(sourceType("OPENALEX"), "https://openalex.org/works/W2741809807"),
      Right("work:openalex:W2741809807")
    )
    assertEquals(
      StableIds.workId(sourceType("CROSSREF"), "https://doi.org/10.1109/DAC18072.2020.9218722"),
      Right("work:doi:10.1109/dac18072.2020.9218722")
    )
    assert(StableIds.workId(sourceType("ORCID"), "x").isLeft)
    assert(StableIds.workId(sourceType("SCHOLARCHAIN"), "x").isLeft)
    assertEquals(StableIds.workNamespace(sourceType("ORCID")), None)
  }

  test("a DBLP key starting with homepages/ is not a record key, and gives no work ID") {
    assert(!ExternalIds.isDblpRecordKey("homepages/12/3456"))
    assert(ExternalIds.normalizeDblpRecordKey("homepages/12/3456").isLeft)
    assert(StableIds.workId(sourceType("DBLP"), "homepages/12/3456").isLeft)
    assert(ExternalIds.isDblpPersonKey("homepages/12/3456"))
  }

  test("DBLP record keys are verbatim and case-sensitive with 2 or more segments") {
    assertEquals(ExternalIds.normalizeDblpRecordKey(dblpKey), Right(dblpKey))
    assert(ExternalIds.isDblpRecordKey("ms/Ley2006"))
    Seq("conf", "Conf/kdd/X", "conf/kdd/Smith J19", "conf//x", "", " conf/kdd/X", "conf/kdd/")
      .foreach(k => assert(!ExternalIds.isDblpRecordKey(k), k))
    assertNotEquals(StableIds.workId(sourceType("DBLP"), "conf/kdd/smithj19"), Right(workId))
  }

  test("DBLP stream and venue: first 2 segments, none for a 2-segment key") {
    assertEquals(ExternalIds.dblpStreamKeyOf(dblpKey), Right(Some("conf/kdd")))
    assertEquals(ExternalIds.dblpStreamKeyOf("ms/Ley2006"), Right(None))
    assertEquals(StableIds.venueIdFromDblpRecordKey(dblpKey), Right(Some("venue:dblp:conf/kdd")))
    assertEquals(StableIds.venueIdFromDblpRecordKey("ms/Ley2006"), Right(None))
  }

  test("DBLP person key: PID URL maps to homepages/, a bare PID is rejected") {
    assertEquals(
      ExternalIds.normalizeDblpPersonKey("https://dblp.org/pid/12/3456"),
      Right("homepages/12/3456")
    )
    assert(ExternalIds.normalizeDblpPersonKey("12/3456").isLeft)
    assert(!ExternalIds.isDblpPersonKey("homepages/x"))
  }

  test("ORCID: a bad check digit is rejected; X is the check value 10") {
    assert(ExternalIds.isOrcid("0000-0002-1825-0097"))
    assert(!ExternalIds.isOrcid("0000-0002-1825-0098"))
    assert(StableIds.researcherIdFromOrcid("0000-0002-1825-0098").isLeft)
    assertEquals(ExternalIds.normalizeOrcid("0000-0002-1694-233x"), Right("0000-0002-1694-233X"))
    assert(ExternalIds.normalizeOrcid("0000-0002-1694-2330").isLeft)
    assert(ExternalIds.normalizeOrcid("0000000218250097").isLeft) // not repaired
    assert(ExternalIds.normalizeOrcid("0000-0002-1825-009").isLeft)
    assertEquals(
      ExternalIds.normalizeOrcid(" http://orcid.org/0000-0002-1825-0097 "),
      Right("0000-0002-1825-0097")
    )
  }

  test("ORCID check character matches an independent ISO 7064 MOD 11-2") {
    Seq(
      "000000021825009",
      "000000021694233",
      "000000034567890",
      "123456789012345",
      "999999999999999"
    )
      .foreach(p => assertEquals(ExternalIds.orcidCheckCharacter(p), mod11_2(p), p))
  }

  test("DOI: the documented example, prefix handling and percent decoding") {
    assertEquals(
      ExternalIds.normalizeDoi("https://doi.org/10.1109/DAC18072.2020.9218722"),
      Right("10.1109/dac18072.2020.9218722")
    )
    assertEquals(ExternalIds.normalizeDoi("HTTPS://DX.DOI.ORG/10.1000/ABC"), Right("10.1000/abc"))
    assertEquals(ExternalIds.normalizeDoi("https://doi.org/10.1000/a%2Bb"), Right("10.1000/a+b"))
    assertEquals(ExternalIds.normalizeDoi("https://doi.org/10.1000/a+b"), Right("10.1000/a+b"))
    assertEquals(ExternalIds.normalizeDoi("doi:10.1000/a%2Bb"), Right("10.1000/a%2bb"))
    assert(ExternalIds.normalizeDoi("https://doi.org/10.1000/a%zz").isLeft)
    Seq("10.1000/", "11.1000/x", "10.12/x", "10.1000 /x", "").foreach(d =>
      assert(ExternalIds.normalizeDoi(d).isLeft, d)
    )
  }

  test("DOI case folding is ASCII only: non-ASCII letters keep their case") {
    assertEquals(ExternalIds.normalizeDoi("10.1000/ÄBC"), Right("10.1000/Äbc"))
    assertEquals(ExternalIds.normalizeDoi("https://doi.org/10.1000/%C3%84BC"), Right("10.1000/Äbc"))
    // KELVIN SIGN and dotted capital I lowercase to ASCII or two chars under full Unicode rules.
    assertEquals(ExternalIds.normalizeDoi("10.1000/K"), Right("10.1000/K"))
    assertEquals(ExternalIds.normalizeDoi("10.1000/İX"), Right("10.1000/İx"))
  }

  test("OpenAlex IDs: prefix and entity path removed, letter checked, no leading zero") {
    val works = Set(ExternalIds.OpenAlexWork)
    assertEquals(
      ExternalIds.normalizeOpenAlex("https://openalex.org/works/W2741809807", works),
      Right("W2741809807")
    )
    assertEquals(ExternalIds.normalizeOpenAlex("w2741809807", works), Right("W2741809807"))
    assert(ExternalIds.normalizeOpenAlex("W0123", works).isLeft)
    assert(ExternalIds.normalizeOpenAlex("A5023888391", works).isLeft)
  }

  test("text normalization: NFKD, marks removed, lowercase, separators collapsed") {
    assertEquals(Normalization.name("José Müller"), "jose muller")
    assertEquals(
      Normalization.name(Normalizer.normalize("José Müller", Normalizer.Form.NFD)),
      "jose muller"
    )
    assertEquals(Normalization.text("Ｊｏｓé"), "jose") // fullwidth letters
    assertEquals(Normalization.title("  Graph--Mining,   at Scale. "), "graph mining at scale")
    assertEquals(Normalization.text("İstanbul"), "istanbul")
  }

  test("recognizers accept the frozen IDs and refuse near misses") {
    assert(StableIds.isStableId(expectedId("coauthorEdge")))
    assert(StableIds.isEvidenceId(expectedId("evidence")))
    assert(StableIds.isBundleId(expectedId("bundle")))
    assert(StableIds.isClaimId(expectedId("claim")))
    assert(StableIds.isQueryId(expectedId("query")))
    assert(StableIds.isChunkId(expectedId("chunk")))
    assert(StableIds.isGraphEdgeId(expectedId("authoredEdge")))
    assertEquals(StableIds.nodeClassOf(resA), Some(nodeClass("Researcher")))
    assertEquals(StableIds.nodeClassOf(workId), Some(nodeClass("Work")))
    assert(!StableIds.isCoauthorEdgeId(expectedId("evidence")))
    assert(!StableIds.isRunId("run:" + "0" * 31))
    assert(!StableIds.isStableId("researcher:orcid:0000-0002-1825-0098"))
  }
}
