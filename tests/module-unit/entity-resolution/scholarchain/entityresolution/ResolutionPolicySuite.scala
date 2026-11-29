package scholarchain.entityresolution

import java.time.Instant
import munit.FunSuite
import scholarchain.core.config.EntityResolutionConfig
import scholarchain.core.ids.{Normalization, StableIds}
import scholarchain.core.model.*
import scholarchain.core.wire.Wire

class ResolutionPolicySuite extends FunSuite:
  private val inputRun = "run:0123456789abcdef0123456789abcdef"
  private val run = ResolutionRun(
    "run:fedcba9876543210fedcba9876543210",
    Instant.parse("2026-11-22T14:00:00Z")
  )
  private val config = EntityResolutionConfig("er-test-v1", 0.80, 0.25, 0.40, 0.70)
  private val policy = ResolutionPolicy(config)

  private def work(
      key: String,
      source: SourceType = SourceType.Dblp,
      title: String = "Graph Methods for Collaboration",
      names: Vector[String] = Vector("Sofia García", "Sam Lee"),
      year: Option[Int] = Some(2020),
      doi: Option[String] = None,
      orcid: Option[String] = None
  ): WorkRecord =
    val id = StableIds.workId(source, key).toOption.get
    val dataset = source.wire.toLowerCase(java.util.Locale.ROOT).replace('_', '-')
    val provenance =
      Provenance(
        source,
        Vector(key),
        Some(s"snapshot:$dataset:sample"),
        inputRun,
        Some("fixture"),
        None
      )
    val authors = names.zipWithIndex.map { (name, pos) =>
      AuthorMention(
        StableIds.mentionId(source, key, pos),
        id,
        pos,
        name,
        Normalization.name(name),
        Option.when(pos == 0)(orcid).flatten,
        None,
        None,
        Vector.empty,
        provenance
      )
    }
    WorkRecord(
      id,
      source,
      key,
      title,
      Normalization.title(title),
      year,
      None,
      doi,
      None,
      authors,
      None,
      provenance
    )

  private def candidate(
      first: WorkRecord,
      second: WorkRecord,
      kind: CandidateKind = CandidateKind.Work,
      exact: Option[String] = None,
      features: Vector[MatchFeature] = Vector.empty,
      positions: (Int, Int) = (0, 0)
  ): MatchCandidate =
    def subject(work: WorkRecord, position: Int) =
      if kind == CandidateKind.Work then work.workId else work.authors(position).mentionId
    val Vector((left, a), (right, b)) = Vector(
      first -> subject(first, positions._1),
      second -> subject(second, positions._2)
    ).sortBy(_._2): @unchecked
    val block = exact.getOrElse("fixture-block")
    val version = if exact.isDefined then "exact-join-v3" else "candidate-features-v1"
    MatchCandidate(
      StableIds.matchCandidateId(kind, a, b, block, version),
      kind,
      a,
      b,
      left.source,
      right.source,
      left.sourceRecordId,
      right.sourceRecordId,
      block,
      if exact.isDefined then BlockSource.ExactIdentifier else BlockSource.TitleToken,
      if exact.isDefined then Vector(MatchFeature("exactIdentifier", 1)) else features,
      Provenance(SourceType.ScholarChain, Vector(a, b), None, inputRun, Some(version), None)
    )

  private val a = work("conf/test/A")
  private val b = work("conf/test/B")

  private def score(pair: MatchCandidate, evidence: SubjectEvidence*): ResolutionResult =
    policy.evaluate(pair, run, evidence.toVector).fold(error => fail(error), identity)

  private def key(work: WorkRecord, family: ExactIdType, value: String): ExactIdentifierKey =
    ExactIdentifierKey(family, value, work.workId, work.provenance)

  test("validated J04 DOI, arXiv, OpenAlex and Semantic Scholar exact blocks preserve audit data") {
    val ids = Vector(
      "DOI:10.1234/test:a",
      "ARXIV:1706.03762",
      "OPENALEX_WORK:W42",
      "S2_PAPER:" + "a" * 40
    )
    ids.foreach { id =>
      val input = candidate(a, b, exact = Some(s"exact:$id"))
      val wire = Wire.write(input)
      val Array(family, value) = id.split(":", 2): @unchecked
      val idType = ExactIdType.values.find(_.wire == family).get
      val keys = Vector(key(a, idType, value), key(b, idType, value)).map(Wire.write(_))
      val evidence = ExactWorkEvidence.read(keys).toOption.get
      val decoded = Wire.readValidated[MatchCandidate](wire).toOption.get
      assertEquals(score(decoded).decision.decision, MatchOutcome.Unresolved)
      val result = policy.evaluate(decoded, run, exactWork = evidence).toOption.get
      val d = result.decision
      assertEquals(result.path, MatchPath.ExactId)
      assertEquals(d.decision, MatchOutcome.Accepted)
      assertEquals(d.decidedAt, run.decidedAt)
      assertEquals(d.provenance.runId, run.runId)
      assertEquals(d.provenance.policyVersion, Some(config.policyVersion))
      assertEquals(d.modelId, None)
      assert(d.provenance.sourceRecordIds.contains(input.candidateId))
      assert(d.rulesFired.nonEmpty && d.reasonCodes.nonEmpty)
      assertEquals(Wire.readValidated[MatchDecision](Wire.write(d)), Right(d))
      val replay = ExactWorkEvidence.read(keys.reverse ++ keys).toOption.get
      assertEquals(
        Wire.write(policy.evaluate(decoded, run, exactWork = replay).toOption.get.decision),
        Wire.write(d)
      )
    }
  }

  test("an alternate authoritative disagreement overrides an exact J04 match") {
    val x = a.copy(doi = Some("10.1234/left"))
    val y = b.copy(doi = Some("10.1234/right"))
    val c = candidate(x, y, exact = Some("exact:ARXIV:1706.03762"))
    val result = score(c, SubjectEvidence(x), SubjectEvidence(y))
    assertEquals(result.decision.decision, MatchOutcome.Conflict)
    assert(result.decision.reasonCodes.contains("CONFLICT_DOI"))
    assert(!result.adjudicationEligible)
  }

  test("an exact work block cannot override a disagreeing native ID") {
    val x = work("W1", SourceType.OpenAlex)
    val c = candidate(x, a, exact = Some("exact:OPENALEX_WORK:W42"))
    assertEquals(score(c).decision.decision, MatchOutcome.Unresolved)
    val evidence = ExactWorkEvidence
      .fromKeys(
        Vector(key(x, ExactIdType.OpenAlexWork, "W42"), key(a, ExactIdType.OpenAlexWork, "W42"))
      )
      .toOption
      .get
    val result = policy.evaluate(c, run, exactWork = evidence).toOption.get
    assertEquals(result.decision.decision, MatchOutcome.Conflict)
  }

  test("only source-bound author mentions supply ORCID and other researcher identity evidence") {
    val orcid = Some("0000-0002-1825-0097")
    val x = a.copy(authors = a.authors.updated(0, a.authors.head.copy(orcid = orcid)))
    val y = b.copy(authors = b.authors.updated(0, b.authors.head.copy(orcid = orcid)))
    val c = candidate(x, y, CandidateKind.Researcher)
    assertEquals(score(c).decision.decision, MatchOutcome.Unresolved)
    assertEquals(score(c, SubjectEvidence(x), SubjectEvidence(y)).path, MatchPath.ExactId)
    val forged =
      x.copy(authors = x.authors.updated(0, x.authors.head.copy(provenance = y.provenance)))
    assert(policy.evaluate(c, run, Vector(SubjectEvidence(forged), SubjectEvidence(y))).isLeft)
    val forgedBlock = candidate(x, y, CandidateKind.Researcher, Some(s"exact:ORCID:${orcid.get}"))
    assertEquals(score(forgedBlock).decision.decision, MatchOutcome.Unresolved)

    val x2 =
      x.copy(authors = x.authors.updated(0, x.authors.head.copy(openAlexAuthorId = Some("A1"))))
    val y2 =
      y.copy(authors = y.authors.updated(0, y.authors.head.copy(openAlexAuthorId = Some("A2"))))
    assertEquals(
      score(c, SubjectEvidence(x2), SubjectEvidence(y2)).decision.decision,
      MatchOutcome.Conflict
    )

    val s2Keys = Vector(a, b).map { w =>
      SubjectEvidence(
        w,
        identifiers = Vector(
          ExactIdentifierKey(ExactIdType.S2Author, "12345", w.authors.head.mentionId, w.provenance)
        )
      )
    }
    assert(policy.evaluate(candidate(a, b, CandidateKind.Researcher), run, s2Keys).isLeft)
  }

  test("a v1 ORCID assertion cannot be retargeted to a different slot on the same work") {
    val orcid = "0000-0002-1825-0097"
    val multi = work("conf/test/AdaSam", names = Vector("Ada Wu", "Sam Lee"))
    val ada = work("conf/test/AdaOnly", names = Vector("Ada Wu"), orcid = Some(orcid))
    val original = ExactIdentifierKey(
      ExactIdType.Orcid,
      orcid,
      multi.authors.head.mentionId,
      multi.provenance
    )
    val forged = original.copy(subjectId = multi.authors(1).mentionId)
    val pair = candidate(multi, ada, CandidateKind.Researcher, positions = (1, 0))
    val result = policy.evaluate(
      pair,
      run,
      Vector(SubjectEvidence(multi, identifiers = Vector(forged)), SubjectEvidence(ada))
    )
    assert(
      result.isLeft,
      s"slot-retargeted assertion was consumed: ${result.toOption.map(_.decision.decision)}"
    )
  }

  test("repository exact evidence requires an explicit stable item URL and source binding") {
    def evidence(work: WorkRecord, url: String, kind: String = "repository_url") =
      SubjectEvidence(
        work,
        metadata = Some(
          SourceWorkMetadata(
            work.workId,
            work.source,
            work.sourceRecordId,
            Vector(SourceIdentifier(kind, url)),
            Vector.empty,
            None,
            work.provenance
          )
        )
      )
    val c = candidate(a, b)
    val x = evidence(a, "https://ZENODO.org/record/12345/")
    val y = evidence(b, "https://zenodo.org/records/12345")
    val result = score(c, x, y)
    assertEquals(result.path, MatchPath.ExactId)
    assert(result.decision.reasonCodes.contains("MATCH_REPOSITORY_URL"))
    assertEquals(
      score(c, evidence(a, "https://zenodo.org/"), evidence(b, "https://zenodo.org/")).path,
      MatchPath.DeterministicBibliographic
    )
    assertEquals(
      score(c, evidence(a, "https://zenodo.org/records/12345", "url"), y).path,
      MatchPath.DeterministicBibliographic
    )
    assert(policy.evaluate(c, run, Vector(x.copy(metadata = y.metadata), y)).isLeft)
  }

  test("verified shared work assertions reveal conflicts across blocking paths") {
    val keys = Vector(
      key(a, ExactIdType.Arxiv, "1706.03762"),
      key(b, ExactIdType.Arxiv, "1706.03762"),
      key(a, ExactIdType.Doi, "10.1234/a"),
      key(b, ExactIdType.Doi, "10.1234/b")
    )
    val exact = ExactWorkEvidence.read(keys.map(Wire.write(_))).toOption.get
    val c = candidate(a, b)
    val d = policy
      .evaluate(c, run, Vector(SubjectEvidence(a), SubjectEvidence(b)), exact)
      .toOption
      .get
      .decision
    assertEquals(d.decision, MatchOutcome.Conflict)
    assertEquals(d.reasonCodes, Vector("CONFLICT_DOI"))
    assert(ExactWorkEvidence.fromKeys(Vector(keys.head.copy(provenance = b.provenance))).isLeft)
  }

  test("Unicode, title markup, initials, punctuation and explicit surname order normalize") {
    assertEquals(
      MatchNormalization.title("  CAFE\u0301 <i>and</i> Graphs &amp;  Systems "),
      "cafe and graphs systems"
    )
    assertEquals(MatchNormalization.name("García,  Sofia A."), "sofia a garcia")
    assert(MatchNormalization.compatibleName("García, Sofia A.", "S. A. Garcia"))
    assert(!MatchNormalization.compatibleName("John Lee", "Jane Lee"))
    assertEquals(MatchNormalization.repositoryUrl("https://zenodo.org.evil/records/123"), None)
    assertEquals(MatchNormalization.repositoryUrl("https://zenodo.org@other.org/records/123"), None)
    assertEquals(MatchNormalization.repositoryUrl("https://zenodo.org/records/123?other=456"), None)
  }

  test("exact bibliography uses compatible author sequence and observed equal years") {
    val x = a.copy(
      title = "Graph <i>Methods</i> for Collaboration",
      normalizedTitle = "graph i methods i for collaboration"
    )
    val y = work("conf/test/C", names = Vector("García, Sofia", "S. Lee"))
    assertEquals(
      score(candidate(x, y), SubjectEvidence(x), SubjectEvidence(y)).path,
      MatchPath.DeterministicBibliographic
    )
    val reversed = work("conf/test/D", names = Vector("Sam Lee", "Sofia García"))
    assertEquals(
      score(candidate(a, reversed), SubjectEvidence(a), SubjectEvidence(reversed)).path,
      MatchPath.Probabilistic
    )
    val noYear = b.copy(year = None)
    assertEquals(
      score(candidate(a, noYear), SubjectEvidence(a), SubjectEvidence(noYear)).path,
      MatchPath.Probabilistic
    )
  }

  test("features distinguish missing observations and include source-bound citation context") {
    val x = a.copy(authors =
      a.authors.updated(0, a.authors.head.copy(institutionIds = Vector("institution:openalex:I42")))
    )
    val y = b.copy(
      authors = b.authors
        .updated(0, b.authors.head.copy(institutionIds = Vector("institution:openalex:I42"))),
      year = Some(2021)
    )
    val c =
      candidate(x, y, CandidateKind.Researcher, features = Vector(MatchFeature("venueEqual", 0)))
    val d = score(
      c,
      SubjectEvidence(x, citations = Some(Set(a.workId, b.workId))),
      SubjectEvidence(y, citations = Some(Set(b.workId)))
    ).decision
    assertEquals(d.features("nameSimilarity"), 1.0)
    assertEquals(d.features("initialsCompatible"), 1.0)
    assertEquals(d.features("coauthorOverlap"), 1.0)
    assertEquals(d.features("affiliationCompatibility"), 1.0)
    assertEquals(d.features("yearDistance"), 1.0)
    assertEquals(d.features("citationOverlap"), 0.5)
    assert(!d.features.contains("venueCompatibility"))
    assert(d.features.contains("sourceReliability"))
  }

  test("configured bands have inclusive accept and exclusive reject and LLM upper bounds") {
    assertEquals(policy.scoreOutcome(0.249), MatchOutcome.Rejected)
    assertEquals(policy.scoreOutcome(0.25), MatchOutcome.Unresolved)
    assertEquals(policy.scoreOutcome(0.799), MatchOutcome.Unresolved)
    assertEquals(policy.scoreOutcome(0.80), MatchOutcome.Accepted)
    assert(policy.inAdjudicationBand(0.40))
    assert(!policy.inAdjudicationBand(0.70))
    assert(!policy.inAdjudicationBand(0.80))
    intercept[IllegalArgumentException](ResolutionPolicy(config.copy(llmBandMin = Double.NaN)))
  }

  test(
    "same-name candidates abstain, dissimilar observed work rejects, and score is deterministic"
  ) {
    val researcher =
      candidate(a, b, CandidateKind.Researcher, features = Vector(MatchFeature("nameEqual", 1)))
    assertEquals(score(researcher).decision.decision, MatchOutcome.Unresolved)
    val odd = work(
      "conf/test/Odd",
      title = "Calcium metabolism",
      names = Vector("Rachel Jones"),
      year = Some(1980)
    )
    val input = candidate(a, odd)
    val result = score(input, SubjectEvidence(a), SubjectEvidence(odd))
    assertEquals(result.decision.decision, MatchOutcome.Rejected)
    assertEquals(result, score(input, SubjectEvidence(odd), SubjectEvidence(a)))
  }

  test("same-work author slots require independent exact identity evidence") {
    val x = work("conf/test/Team", names = Vector("Sam Lee", "Sam Lee"))
    val c = candidate(x, x.copy(authors = x.authors.reverse), CandidateKind.Researcher)
    val low = ResolutionPolicy(config.copy(acceptThreshold = 0.60, llmBandMax = 0.55))
    val unresolved = low.evaluate(c, run, Vector(SubjectEvidence(x))).toOption.get
    assertEquals(unresolved.decision.decision, MatchOutcome.Unresolved)
    assert(!unresolved.adjudicationEligible)

    val featureOnly = candidate(
      a,
      b,
      CandidateKind.Researcher,
      features = Vector(
        MatchFeature("affiliationOverlap", 1),
        MatchFeature("coauthorOverlap", 1),
        MatchFeature("nameEqual", 1)
      )
    )
    assertEquals(
      low.evaluate(featureOnly, run).toOption.get.decision.decision,
      MatchOutcome.Unresolved
    )

    val bound = x.copy(authors = x.authors.map(_.copy(orcid = Some("0000-0002-1825-0097"))))
    val agreed =
      low.evaluate(c, run, Vector(SubjectEvidence(bound))).toOption.get
    assertEquals(agreed.path, MatchPath.ExactId)
    assertEquals(agreed.decision.decision, MatchOutcome.Accepted)

    val third = work(x.sourceRecordId, names = Vector("Sam Lee", "Sam Lee", "Ada Wu")).authors(2)
    val crowded =
      bound.copy(authors = bound.authors :+ third.copy(orcid = bound.authors.head.orcid))
    val ambiguous = low.evaluate(c, run, Vector(SubjectEvidence(crowded))).fold(fail(_), identity)
    assertEquals(ambiguous.decision.decision, MatchOutcome.Unresolved)
    assert(!ambiguous.adjudicationEligible)
  }

  test("probabilistic work acceptance requires contextual corroboration") {
    val venue = Some("venue:dblp:conf/test")
    val x =
      work("conf/test/GraphA", title = "Query paths on temporal weighted collaboration graphs")
        .copy(venueId = venue)
    val y = work(
      "conf/test/GraphB",
      title = "Query paths on temporal weighted collaboration graphs today"
    ).copy(venueId = venue)
    val result = score(candidate(x, y), SubjectEvidence(x), SubjectEvidence(y))
    assertEquals(result.path, MatchPath.Probabilistic)
    assertEquals(result.decision.decision, MatchOutcome.Accepted)
    assertEquals(result.decision.features("venueCompatibility"), 1.0)
    assertEquals(result.decision.features("authorOverlap"), 1.0)
  }

  test("cross-source copies of one publication do not corroborate a homonym match") {
    val names = Vector("Sam Lee", "Sam Lee", "Ada Wu")
    val doi = "10.1234/a"
    val dblp = work("conf/test/Homonyms", names = names, doi = Some(doi))
    val crossref = work(doi, SourceType.Crossref, names = names, doi = Some(doi))
    val citations = Some(Set(a.workId, b.workId))
    val x = SubjectEvidence(dblp, citations = citations)
    val y = SubjectEvidence(crossref, citations = citations)
    val pair = candidate(dblp, crossref, CandidateKind.Researcher, positions = (0, 1))
    val result = score(pair, x, y)
    assertEqualsDouble(result.decision.features("matchScore"), 0.8785, 0.000001)
    assertEquals(result.decision.decision, MatchOutcome.Unresolved)
    assertEquals(
      result.decision.reasonCodes,
      Vector("RESEARCHER_ACCEPTANCE_PARKED", "SAME_PUBLICATION_CONTEXT")
    )
    assert(!result.adjudicationEligible)
    val broaderBand =
      ResolutionPolicy(config.copy(acceptThreshold = 0.95, llmBandMin = 0.80, llmBandMax = 0.90))
    assert(broaderBand.inAdjudicationBand(0.8785))
    assert(!broaderBand.evaluate(pair, run, Vector(x, y)).toOption.get.adjudicationEligible)

    val separate = work(
      "10.1234/separate",
      SourceType.Crossref,
      title = "Independent study of scholarly graphs",
      names = names
    )
    val separatePair = candidate(dblp, separate, CandidateKind.Researcher, positions = (0, 1))
    val separateResult = score(separatePair, x, SubjectEvidence(separate, citations = citations))
    assertEquals(separateResult.path, MatchPath.Probabilistic)
    assertEqualsDouble(separateResult.decision.features("matchScore"), 0.8785, 0.000001)
    assertEquals(separateResult.decision.decision, MatchOutcome.Unresolved)
    assertEquals(
      separateResult.decision.reasonCodes,
      Vector("RESEARCHER_ACCEPTANCE_PARKED", "INSUFFICIENT_EVIDENCE")
    )
    assert(!separateResult.adjudicationEligible)

    def withOrcid(evidence: SubjectEvidence, position: Int, orcid: String): SubjectEvidence =
      val work = evidence.work
      val author = work.authors(position).copy(orcid = Some(orcid))
      evidence.copy(work = work.copy(authors = work.authors.updated(position, author)))
    val authorA = withOrcid(x, 0, "0000-0002-1825-0097")
    val equal = score(pair, authorA, withOrcid(y, 1, "0000-0002-1825-0097"))
    assertEquals(equal.path, MatchPath.ExactId)
    assertEquals(equal.decision.decision, MatchOutcome.Accepted)
    val conflicting = score(pair, authorA, withOrcid(y, 1, "0000-0002-0564-5719"))
    assertEquals(conflicting.decision.decision, MatchOutcome.Conflict)

    val workKey = key(dblp, ExactIdType.Doi, doi)
    val exactWork = ExactWorkEvidence.fromKeys(Vector(workKey)).toOption.get
    val fromSharedWorkKey = policy
      .evaluate(
        pair,
        run,
        Vector(
          x.copy(work = dblp.copy(doi = None)),
          y.copy(work = crossref.copy(doi = None))
        ),
        exactWork
      )
      .toOption
      .get
    assertEquals(fromSharedWorkKey.decision.decision, MatchOutcome.Unresolved)
  }

  test("DOI prefixes and resolver escaping normalize before exact matching") {
    def sourceDoi(work: WorkRecord, doi: String): SubjectEvidence = SubjectEvidence(
      work,
      metadata = Some(
        SourceWorkMetadata(
          work.workId,
          work.source,
          work.sourceRecordId,
          Vector(SourceIdentifier("doi", doi)),
          Vector.empty,
          None,
          work.provenance
        )
      )
    )
    val result = score(
      candidate(a, b),
      sourceDoi(a, "https://dx.doi.org/10.1234/%41BC"),
      sourceDoi(b, " doi:10.1234/abc ")
    )
    assertEquals(result.path, MatchPath.ExactId)
    assertEquals(result.decision.reasonCodes, Vector("MATCH_DOI"))
  }

  test("P05-B3 binds same-publication context for bibliographic copies without a shared ID") {
    val names = Vector("Sam Lee", "Sam Lee", "Ada Wu")
    val doi = "10.1234/a"
    val dblp = work("conf/test/Homonyms", names = names)
    val crossref = work(doi, SourceType.Crossref, names = names, doi = Some(doi))
    val citations = Some(Set(a.workId, b.workId))
    val x = SubjectEvidence(dblp, citations = citations)
    val y = SubjectEvidence(crossref, citations = citations)
    val workResult = score(candidate(dblp, crossref), x, y)
    assertEquals(workResult.path, MatchPath.DeterministicBibliographic)
    assertEquals(workResult.decision.decision, MatchOutcome.Accepted)
    val pair = candidate(dblp, crossref, CandidateKind.Researcher, positions = (0, 1))
    val researcherResult = score(pair, x, y)
    assertEqualsDouble(researcherResult.decision.features("matchScore"), 0.8785, 0.000001)
    assertEquals(researcherResult.decision.decision, MatchOutcome.Unresolved)
    assertEquals(
      researcherResult.decision.reasonCodes,
      Vector("RESEARCHER_ACCEPTANCE_PARKED", "SAME_PUBLICATION_CONTEXT")
    )

    val broaderBand =
      ResolutionPolicy(config.copy(acceptThreshold = 0.95, llmBandMin = 0.80, llmBandMax = 0.90))
    val inBand = broaderBand.evaluate(pair, run, Vector(x, y)).toOption.get
    assert(broaderBand.inAdjudicationBand(inBand.decision.features("matchScore")))
    assert(!inBand.adjudicationEligible)
  }

  test("P05-B3 accepts or adjudicates corroborated researcher identity on separate works") {
    val x = work("conf/test/A", doi = Some("10.1234/study-a"))
    val y =
      work("10.1234/study-b", SourceType.Crossref, title = "Independent study of scholarly graphs")
    val citations = Some(Set(a.workId, b.workId))
    val pair = candidate(x, y, CandidateKind.Researcher)
    val result = score(
      pair,
      SubjectEvidence(x, citations = citations),
      SubjectEvidence(y, citations = citations)
    )
    assertEquals(result.path, MatchPath.Probabilistic)
    assertEquals(result.decision.decision, MatchOutcome.Accepted)
    val broaderBand =
      ResolutionPolicy(config.copy(acceptThreshold = 0.95, llmBandMin = 0.80, llmBandMax = 0.90))
    val bound =
      Vector(SubjectEvidence(x, citations = citations), SubjectEvidence(y, citations = citations))
    val unresolved = broaderBand.evaluate(pair, run, bound).toOption.get
    assertEquals(unresolved.decision.decision, MatchOutcome.Unresolved)
    assert(unresolved.adjudicationEligible)

    val unverified = bound.updated(0, bound.head.copy(work = x.copy(doi = None)))
    val ambiguous = policy.evaluate(pair, run, unverified).toOption.get
    assertEquals(ambiguous.decision.decision, MatchOutcome.Unresolved)
    assert(!broaderBand.evaluate(pair, run, unverified).toOption.get.adjudicationEligible)
  }

  test("P05-B3 coauthor corroboration requires compatible and unambiguous source slots") {
    val x = work("conf/test/PeerA", doi = Some("10.1234/study-a"))
    val y = work(
      "10.1234/study-b",
      SourceType.Crossref,
      title = "Independent study of scholarly graphs"
    )
    val citations = Some(Set(a.workId, b.workId))
    def subject(w: WorkRecord, orcid: String, peerName: String = "Sam Lee"): SubjectEvidence =
      val peer = w
        .authors(1)
        .copy(
          rawName = peerName,
          normalizedName = Normalization.name(peerName),
          orcid = Some(orcid),
          openAlexAuthorId = Some("A42")
        )
      SubjectEvidence(w.copy(authors = w.authors.updated(1, peer)), citations = citations)
    val c = candidate(
      x,
      y,
      CandidateKind.Researcher,
      features = Vector(MatchFeature("coauthorOverlap", 1))
    )
    val first = subject(x, "0000-0002-1825-0097")
    val conflicted = subject(y, "0000-0002-0564-5719")
    val result = score(c, first, conflicted)
    assertEquals(result.decision.decision, MatchOutcome.Unresolved)
    assertEquals(result.decision.features("coauthorOverlap"), 0.0)
    assertEquals(result.decision.features("input.coauthorOverlap"), 1.0)
    val band =
      ResolutionPolicy(config.copy(acceptThreshold = 0.95, llmBandMin = 0.60, llmBandMax = 0.90))
    assert(!band.evaluate(c, run, Vector(first, conflicted)).toOption.get.adjudicationEligible)

    val confirmed = score(c, first, subject(y, "0000-0002-1825-0097", "Samuel Lee"))
    assertEquals(confirmed.decision.features("coauthorOverlap"), 1.0)
    assertEquals(confirmed.decision.decision, MatchOutcome.Accepted)

    val repeated =
      work("conf/test/PeerA", names = Vector("Sofia García", "Sam Lee", "Sam Lee"), doi = x.doi)
    val ambiguous = score(
      c,
      SubjectEvidence(repeated, citations = citations),
      SubjectEvidence(y, citations = citations)
    )
    assertEquals(ambiguous.decision.features("coauthorOverlap"), 0.0)
    assertEquals(ambiguous.decision.decision, MatchOutcome.Unresolved)
  }

  test("a selected researcher identifier on an opposite coauthor cannot corroborate a match") {
    val orcid = "0000-0002-1825-0097"
    val x = work("conf/test/SlotA", doi = Some("10.1234/study-a"), orcid = Some(orcid))
    val y =
      work("10.1234/study-b", SourceType.Crossref, title = "Independent study of scholarly graphs")
    val wrongSlot = y.copy(authors = y.authors.updated(1, y.authors(1).copy(orcid = Some(orcid))))
    val citations = Some(Set(a.workId, b.workId))
    val pair = candidate(x, y, CandidateKind.Researcher)
    val subjects = Vector(
      SubjectEvidence(x, citations = citations),
      SubjectEvidence(wrongSlot, citations = citations)
    )
    val default = policy.evaluate(pair, run, subjects).fold(fail(_), identity)
    val band =
      ResolutionPolicy(config.copy(acceptThreshold = 0.95, llmBandMin = 0.60, llmBandMax = 0.90))
    val wide = band.evaluate(pair, run, subjects).fold(fail(_), identity)
    var calls = 0
    val port: AdjudicationPort = (_, _) =>
      calls += 1
      Left("unexpected researcher adjudication")
    val adjudicator =
      Adjudicator(AdjudicationPrompt.bundled, "test-model", port, AdjudicationCache.inMemory())
    val adjudicated = adjudicator.resolve(band, pair, run, subjects).fold(fail(_), identity)
    assert(band.inAdjudicationBand(wide.decision.features("matchScore")))
    assertEquals(
      (default.decision.decision, wide.adjudicationEligible, calls),
      (MatchOutcome.Unresolved, false, 0)
    )
    assertEquals(adjudicated, wide)
    assertEquals(default.decision.features("coauthorOverlap"), 0.0)
    assert(default.decision.reasonCodes.contains("AUTHOR_IDENTIFIER_BOUND_TO_OTHER_SLOT"))

    val noConflict = subjects.updated(1, subjects(1).copy(work = y))
    val plausible = policy.evaluate(pair, run, noConflict).fold(fail(_), identity)
    assertEquals(plausible.path, MatchPath.Probabilistic)
    assertEquals(plausible.decision.decision, MatchOutcome.Accepted)

    val sameSlot = y.copy(authors = y.authors.updated(0, y.authors(0).copy(orcid = Some(orcid))))
    val exact = policy
      .evaluate(pair, run, subjects.updated(1, subjects(1).copy(work = sameSlot)))
      .fold(fail(_), identity)
    assertEquals(exact.path, MatchPath.ExactId)
    assertEquals(exact.decision.decision, MatchOutcome.Accepted)

    val names = Vector("Sofia García", "Sam Lee", "Ada Wu")
    def withIndependentContext(w: WorkRecord, peerOrcid: Option[String]): WorkRecord =
      val mentions = work(w.sourceRecordId, w.source, w.title, names, doi = w.doi).authors
      val selected = w.authors(0).copy(institutionIds = Vector("institution:openalex:I42"))
      val peer = mentions(1).copy(orcid = peerOrcid, openAlexAuthorId = Some("A42"))
      w.copy(authors = Vector(selected, peer, mentions(2)))
    val richContext = Vector(
      SubjectEvidence(withIndependentContext(x, None), citations = citations),
      SubjectEvidence(withIndependentContext(y, Some(orcid)), citations = citations)
    )
    val high = policy.evaluate(pair, run, richContext).fold(fail(_), identity)
    assertEqualsDouble(high.decision.features("coauthorOverlap"), 1.0 / 3.0, 0.000001)
    assert(high.decision.features("matchScore") >= config.acceptThreshold)
    assertEquals(high.decision.decision, MatchOutcome.Unresolved)
    assert(!high.adjudicationEligible)
  }

  test("a shared ORCID on two source byline slots cannot accept a researcher pair") {
    val orcid = "0000-0002-1825-0097"
    val x = work("conf/test/DuplicateOrcidA", orcid = Some(orcid))
    val y = work("10.1234/study-b", SourceType.Crossref, orcid = Some(orcid))
    val ambiguous = y.copy(authors = y.authors.updated(1, y.authors(1).copy(orcid = Some(orcid))))
    val pair = candidate(x, y, CandidateKind.Researcher)
    var calls = 0
    val port: AdjudicationPort = (_, _) =>
      calls += 1
      Left("unexpected researcher adjudication")
    val adjudicator =
      Adjudicator(AdjudicationPrompt.bundled, "test-model", port, AdjudicationCache.inMemory())

    def predict(right: WorkRecord): BatchPrediction =
      ResolutionBatch
        .run(
          policy,
          run,
          Vector(x, right),
          Vector(pair),
          adjudicator = Some(adjudicator),
          adjudicationEnabled = true
        )
        .fold(fail(_), _.predictions.head)

    val result = predict(ambiguous)
    assertEquals(result.decision.decision, MatchOutcome.Unresolved)
    assertEquals(result.path, PredictionPath.ExactId)
    assert(result.decision.reasonCodes.contains("AUTHOR_IDENTIFIER_BOUND_TO_OTHER_SLOT"))
    assert(!result.adjudicationEligible)

    val clean = predict(y)
    assertEquals(clean.decision.decision, MatchOutcome.Accepted)
    assertEquals(clean.path, PredictionPath.ExactId)
    assertEquals(calls, 0)
  }
