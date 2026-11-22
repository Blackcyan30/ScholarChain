package scholarchain.core.ids

import munit.FunSuite

import scholarchain.core.Fixtures
import scholarchain.core.model.{DocumentType, EdgeClass, EvidenceType, NodeClass, SourceType}

/** Frozen expected IDs were computed independently (Python hashlib, the formulas as written in
  * StableIds), so a change to any formula fails here.
  */
class StableIdsSuite extends FunSuite:
  import StableIds.*

  private val ra = "researcher:orcid:0000-0002-1825-0097"
  private val rb = "researcher:sc1:780ed6f4b0f3df6b9390e18ed5f98b4a"
  private val ce = "coauthor:6bd61c0e955965379cc1d40a2a7be586"
  private val q = "query:c52c59df8f4391dfc6c11ba7275a8e1f"

  test("IdHash.digest: domain + U+001F-joined fields, SHA-256, 32 lowercase hex") {
    // Python: hashlib.sha256("d\x1fa\x1fb".encode()).hexdigest()[:32]
    assertEquals(IdHash.digest("d", Seq("a", "b")), IdHash.sha256Hex("d\u001fa\u001fb").take(32))
    assertEquals(IdHash.digest("d", Seq("a", "b")).length, 32)
    intercept[IllegalArgumentException](IdHash.digest("d", Seq("a\u001fb")))
  }

  test("textHash is SHA-256 of the NFC form") {
    assertEquals(IdHash.textHash("é"), IdHash.textHash("é"))
    assert(IdHash.TextHashPattern.matches(IdHash.textHash("x")))
  }

  test("frozen: run ID") {
    assertEquals(Fixtures.runId, "run:866b57475e14f1b8ca5dec038a049749")
  }

  test("frozen: mention, researcher, coauthor edge, graph edge IDs") {
    assertEquals(
      mentionId(SourceType.Dblp, "conf/example/DoeR19", 0),
      "mention:4693acc9ea2ae0ff3ee3016c57851853"
    )
    assertEquals(scholarChainResearcherId("dblp-person:homepages/00/0001"), Right(rb))
    assertEquals(coauthorEdgeId(ra, rb, 2015, 2026, "graph-v1"), ce)
    assertEquals(
      graphEdgeId(EdgeClass.CoauthoredWith, ra, rb, "graph-v1", Seq(ce)),
      "edge:e952ba63df4f141bd8b6b48f45718c6d"
    )
  }

  test("frozen: query, evidence, bundle, claim, chunk IDs") {
    assertEquals(queryId("fixture-request-1"), q)
    val ev = evidenceId(
      EvidenceType.GraphPath,
      None,
      "neptune://graph/coauthored-with",
      None,
      Some(Vector(ra, rb))
    )
    assertEquals(ev, "evidence:4dfafd79585fb48cfa69375d82a72601")
    assertEquals(evidenceBundleId(q, Seq(ev)), "bundle:8c826f0bec9167d1c6c785ca6e68fbfd")
    assertEquals(
      claimId(q, 0, "Josiah Carberry has 1 distinct coauthor in the 2015 to 2026 window."),
      "claim:80f181a8b2138e16d05f00b53a9988a9"
    )
    assertEquals(
      chunkId(
        ra,
        "profile-v1",
        DocumentType.ResearcherProfile,
        None,
        IdHash.textHash("Josiah Carberry studies graphs.")
      ),
      "chunk:c74637905f98ea686bba0b76ec028db8"
    )
  }

  test("frozen: ScholarChain fallback work, topic and institution IDs") {
    assertEquals(
      scholarChainWorkId("graph processing at scale", Some(2019), Some("josiah carberry")),
      "work:sc1:ccdb9a1cc15b970b4bb4b9543465be73"
    )
    assertEquals(
      scholarChainTopicId("distributed systems"),
      "topic:sc1:c9336047ee1e38cae12a0ca3595e3bcf"
    )
    assertEquals(
      scholarChainInstitutionId("example university", Some("US")),
      "institution:sc1:66dbc47437bb3d78bdd7c8e033db38bb"
    )
    intercept[IllegalArgumentException](scholarChainWorkId("Not Normalized", None, None))
  }

  test("work ID: namespace plus normalized authoritative source ID") {
    assertEquals(workId(SourceType.Dblp, "conf/kdd/SmithJ19"), Right("work:dblp:conf/kdd/SmithJ19"))
    assertEquals(
      workId(SourceType.Crossref, "https://doi.org/10.1234/ABC"),
      Right("work:doi:10.1234/abc")
    )
    assertEquals(workId(SourceType.OpenAlex, "w123"), Right("work:openalex:W123"))
    assertEquals(workId(SourceType.Arxiv, "arXiv:1706.03762v5"), Right("work:arxiv:1706.03762"))
    assertEquals(
      workId(SourceType.SemanticScholar, "649def34f8be52c8b66281af98ae884c09aef38b"),
      Right("work:s2:649def34f8be52c8b66281af98ae884c09aef38b")
    )
    assert(workId(SourceType.Orcid, "x").isLeft)
    assert(workId(SourceType.ScholarChain, "x").isLeft)
    assert(workId(SourceType.OpenAlex, "A123").isLeft)
  }

  test("researcher ID: ORCID when it validates, otherwise a versioned sc1 identity ID") {
    assertEquals(researcherIdFromOrcid("https://orcid.org/0000-0002-1825-0097"), Right(ra))
    assert(researcherIdFromOrcid("0000-0002-1825-0098").isLeft)
    assert(scholarChainResearcherId("homepages/00/0001").isLeft, "anchor needs its namespace")
    val m = mentionId(SourceType.Dblp, "conf/x/Y19", 3)
    assert(scholarChainResearcherId(m).isRight)
    assertEquals(
      Anchor.dblpPerson("https://dblp.org/pid/00/0001"),
      Right("dblp-person:homepages/00/0001")
    )
    assertEquals(Anchor.openAlexAuthor("a42"), Right("openalex-author:A42"))
    assertEquals(Anchor.s2Author("1741101"), Right("s2-author:1741101"))
  }

  test("pair canonicalization: ascending String order, self-pairs rejected") {
    assertEquals(canonicalPair(rb, ra), (ra, rb))
    assertEquals(canonicalPair(ra, rb), (ra, rb))
    assert(isCanonicalPair(ra, rb))
    assert(!isCanonicalPair(rb, ra))
    assert(!isCanonicalPair(ra, ra))
    intercept[IllegalArgumentException](canonicalPair(ra, ra))
  }

  test("coauthor edge ID: order-insensitive, sensitive to window and policy") {
    assertEquals(coauthorEdgeId(rb, ra, 2015, 2026, "graph-v1"), ce)
    assertNotEquals(coauthorEdgeId(ra, rb, 2016, 2026, "graph-v1"), ce)
    assertNotEquals(coauthorEdgeId(ra, rb, 2015, 2025, "graph-v1"), ce)
    assertNotEquals(coauthorEdgeId(ra, rb, 2015, 2026, "graph-v2"), ce)
    intercept[IllegalArgumentException](coauthorEdgeId(ra, rb, 2027, 2026, "graph-v1"))
    intercept[IllegalArgumentException](coauthorEdgeId(ra, ra, 2015, 2026, "graph-v1"))
    intercept[IllegalArgumentException](coauthorEdgeId(ra, "work:dblp:a/b/c", 2015, 2026, "g"))
  }

  test("graph edge ID: undirected order-insensitive, directed order-sensitive, evidence a set") {
    val w = "work:dblp:conf/x/Y19"
    assertEquals(
      graphEdgeId(EdgeClass.CoauthoredWith, rb, ra, "g", Seq(ce)),
      graphEdgeId(EdgeClass.CoauthoredWith, ra, rb, "g", Seq(ce))
    )
    assertNotEquals(
      graphEdgeId(EdgeClass.DerivedFrom, w, ra, "g", Seq("x")),
      graphEdgeId(EdgeClass.DerivedFrom, ra, w, "g", Seq("x"))
    )
    assertEquals(
      graphEdgeId(EdgeClass.Authored, ra, w, "g", Seq("b", "a", "b")),
      graphEdgeId(EdgeClass.Authored, ra, w, "g", Seq("a", "b"))
    )
    assertNotEquals(
      graphEdgeId(EdgeClass.Authored, ra, w, "g", Seq("a")),
      graphEdgeId(EdgeClass.Authored, ra, w, "g", Seq("a", "b"))
    )
  }

  test("run ID: timestamp-independent, parameter order irrelevant, attempt distinguishes reruns") {
    def run(attempt: Int, params: Map[String, String]) =
      runId("job", "git:abc", 1, IdHash.textHash("c"), attempt, Seq("snapshot:dblp:x"), Nil, params)
    val p1 = Map("a" -> "1", "b" -> "2")
    val p2 = Map("b" -> "2", "a" -> "1")
    assertEquals(run(1, p1), run(1, p2))
    assertEquals(run(1, p1), run(1, p1), "deterministic")
    assertNotEquals(run(1, p1), run(2, p1))
    assertNotEquals(run(1, Map("a" -> "12")), run(1, Map("a1" -> "2")), "no key=value ambiguity")
    intercept[IllegalArgumentException](run(0, p1))
  }

  test("snapshot IDs") {
    assertEquals(snapshotId("dblp", "2026-11-01"), Right("snapshot:dblp:2026-11-01"))
    assert(snapshotId("DBLP", "x").isLeft)
    assert(snapshotId("dblp", "a b").isLeft)
  }

  test("recognizers accept normal forms and reject everything else") {
    assert(isWorkId("work:dblp:conf/kdd/SmithJ19"))
    assert(isWorkId("work:doi:10.1234/abc"))
    assert(!isWorkId("work:doi:10.1234/ABC"))
    assert(!isWorkId("work:dblp:conf"))
    assert(isWorkId("work:dblp:ms/Brown92"))
    assert(!isWorkId("dblp:conf/kdd/SmithJ19"))
    assert(!isWorkId("work:isbn:123"))
    assert(isResearcherId(ra) && isResearcherId(rb))
    assert(!isResearcherId("researcher:orcid:0000-0002-1825-0098"))
    assert(!isResearcherId("researcher:sc1:ABC"))
    assert(!isResearcherId("researcher:sc2:780ed6f4b0f3df6b9390e18ed5f98b4a"))
    assert(isCoauthorEdgeId(ce) && !isCoauthorEdgeId("coauthor:" + "0" * 31))
    assert(!isRunId("run:" + "G" * 32))
    assert(isVenueId("venue:dblp:conf/kdd") && !isVenueId("venue:dblp:conf/kdd/x"))
    assert(isInstitutionId("institution:ror:05abcde12"))
    assert(isTopicId("topic:openalex:T10001") && !isTopicId("topic:openalex:C41008148"))
    assertEquals(nodeClassOf(ra), Some(NodeClass.Researcher))
    assertEquals(nodeClassOf(ce), None)
    assert(isStableId(ce) && isStableId(q) && !isStableId("") && !isStableId("nothing"))
  }

  test("venue ID from a DBLP record key is optional for two-segment keys") {
    assertEquals(
      venueIdFromDblpRecordKey("conf/kdd/SmithJ19"),
      Right(Some("venue:dblp:conf/kdd"))
    )
    for k <- Seq("ms/Ley2006", "ms/Brown92", "dblpnote/error", "dblpnote/neverpublished") do
      assertEquals(venueIdFromDblpRecordKey(k), Right(None))
    assert(venueIdFromDblpRecordKey("homepages/80/1234").isLeft)
  }
