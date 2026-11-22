package scholarchain.core.validation

import munit.FunSuite

import scholarchain.core.Fixtures.*
import scholarchain.core.ids.StableIds
import scholarchain.core.model.*

class ValidationSuite extends FunSuite:

  private def errs[T: Validator](t: T): Vector[ValidationError] = Validation.errors(t)

  private def assertRule[T: Validator](t: T, path: String, rule: Rule)(using munit.Location) =
    val es = errs(t)
    assert(
      es.exists(e => e.path == path && e.rule == rule),
      s"expected $rule at $path, got: ${es.map(_.render).mkString("; ")}"
    )

  test("valid fixtures pass") {
    assertEquals(errs(work), Vector.empty)
    assertEquals(errs(coauthorEdge), Vector.empty)
    assertEquals(Validation.validate(response), Right(response))
  }

  // Missing provenance ---------------------------------------------------------------------

  test("missing provenance: no source record") {
    val p = dblpProvenance.copy(sourceRecordIds = Vector.empty)
    assertRule(venue.copy(provenance = p), "provenance.sourceRecordIds", Rule.MissingProvenance)
    val blank = dblpProvenance.copy(sourceRecordIds = Vector(" "))
    assertRule(
      venue.copy(provenance = blank),
      "provenance.sourceRecordIds[0]",
      Rule.MissingProvenance
    )
  }

  test("missing provenance: no run ID, or a malformed one") {
    assertRule(
      venue.copy(provenance = dblpProvenance.copy(runId = "")),
      "provenance.runId",
      Rule.MissingProvenance
    )
    assertRule(
      venue.copy(provenance = dblpProvenance.copy(runId = "run-123")),
      "provenance.runId",
      Rule.MalformedId
    )
  }

  test("missing provenance: an external source needs a snapshot; a derived record does not") {
    assertRule(
      venue.copy(provenance = dblpProvenance.copy(snapshotId = None)),
      "provenance.snapshotId",
      Rule.MissingProvenance
    )
    assertEquals(errs(coauthorEdge.provenance), Vector.empty)
    assertRule(
      venue.copy(provenance = dblpProvenance.copy(snapshotId = Some("2026-11-01"))),
      "provenance.snapshotId",
      Rule.MalformedId
    )
  }

  test("missing provenance: neither policy nor prompt version") {
    val p = dblpProvenance.copy(policyVersion = None, promptVersion = None)
    assertRule(venue.copy(provenance = p), "provenance.policyVersion", Rule.MissingProvenance)
    val promptOnly = dblpProvenance.copy(policyVersion = None, promptVersion = Some("p-v1"))
    assertEquals(errs(promptOnly), Vector.empty)
    val blank = dblpProvenance.copy(policyVersion = Some(" "))
    assertRule(venue.copy(provenance = blank), "provenance.policyVersion", Rule.MissingProvenance)
  }

  test("missing provenance: derived records point at stable IDs") {
    val p = coauthorEdge.provenance.copy(sourceRecordIds = Vector("conf/example/DoeR19"))
    assertRule(
      pairCandidate.copy(provenance = p),
      "provenance.sourceRecordIds[0]",
      Rule.MalformedId
    )
  }

  test("nested provenance errors carry their path") {
    val bad = mention1.copy(provenance = dblpProvenance.copy(runId = ""))
    assertRule(
      work.copy(authors = Vector(mention0, bad)),
      "authors[1].provenance.runId",
      Rule.MissingProvenance
    )
  }

  // Confidence -----------------------------------------------------------------------------

  test("confidence outside [0, 1] or NaN is rejected; the bounds are accepted") {
    for c <- List(-0.0001, 1.0001, Double.NaN, Double.PositiveInfinity) do
      assertRule(matchDecision.copy(confidence = c), "confidence", Rule.ConfidenceOutOfRange)
      assertRule(authorship.copy(matchConfidence = c), "matchConfidence", Rule.ConfidenceOutOfRange)
    for c <- List(0.0, 1.0) do assertEquals(errs(matchDecision.copy(confidence = c)), Vector.empty)
  }

  // Malformed stable IDs -------------------------------------------------------------------

  test("malformed stable IDs are rejected per field") {
    assertRule(work.copy(venueId = Some("conf/example")), "venueId", Rule.MalformedId)
    assertRule(work.copy(doi = Some("https://doi.org/10.1234/x")), "doi", Rule.MalformedId)
    assertRule(
      authorship.copy(researcherId = "orcid:0000-0002-1825-0097"),
      "researcherId",
      Rule.MalformedId
    )
    assertRule(authorship.copy(mentionId = "mention:xyz"), "mentionId", Rule.MalformedId)
    assertRule(coauthorEdge.copy(edgeId = "edge-1"), "edgeId", Rule.MalformedId)
    assertRule(
      coauthorEdge.copy(representativeWorkIds = Vector("work:dblp:bad")),
      "representativeWorkIds[0]",
      Rule.MalformedId
    )
    assertRule(researcherNode.copy(nodeClass = NodeClass.Work), "nodeId", Rule.MalformedId)
    assertRule(claim.copy(evidenceIds = Vector("ev-1")), "evidenceIds[0]", Rule.MalformedId)
    assertRule(mention0.copy(orcid = Some("0000-0002-1825-0098")), "orcid", Rule.MalformedId)
  }

  test("IDs that do not match their formula are rejected") {
    val other = StableIds.coauthorEdgeId(pairA, pairB, 2015, 2026, "graph-v2")
    assertRule(coauthorEdge.copy(edgeId = other), "edgeId", Rule.IdMismatch)
    assertRule(work.copy(workId = workId2, authors = Vector.empty), "workId", Rule.IdMismatch)
    val wrongEdge = coauthorGraphEdge.copy(provenance =
      coauthorGraphEdge.provenance.copy(policyVersion = Some("x"))
    )
    assertRule(wrongEdge, "edgeId", Rule.IdMismatch)
    assertRule(
      evidence.copy(score = 0.1, sourceUri = "neptune://other"),
      "evidenceId",
      Rule.IdMismatch
    )
    assertRule(bundle.copy(items = Vector.empty), "bundleId", Rule.IdMismatch)
    assertRule(manifest.copy(attempt = 2), "runId", Rule.IdMismatch)
  }

  test("a source record ID not in normal form is rejected") {
    assertRule(
      work.copy(sourceRecordId = "https://dblp.org/rec/conf/example/DoeR19"),
      "sourceRecordId",
      Rule.MalformedId
    )
  }

  // Pair ordering --------------------------------------------------------------------------

  test("undirected pairs must be in ascending order and distinct") {
    val swapped = pairCandidate.copy(researcherA = pairB, researcherB = pairA)
    assertRule(swapped, "researcherA", Rule.PairOrder)
    val self = pairCandidate.copy(researcherB = pairA)
    assertRule(self, "researcherA", Rule.PairOrder)
    val edge = coauthorEdge.copy(researcherA = pairB, researcherB = pairA)
    assertRule(edge, "researcherA", Rule.PairOrder)
    val gEdge = coauthorGraphEdge.copy(fromId = pairB, toId = pairA)
    assertRule(gEdge, "fromId", Rule.PairOrder)
  }

  test("pair candidate: mentions and positions are typed, valid and distinct") {
    assertEquals(errs(pairCandidate), Vector.empty)
    assertRule(pairCandidate.copy(positionA = -1), "positionA", Rule.Range)
    assertRule(pairCandidate.copy(positionB = -3), "positionB", Rule.Range)
    assertRule(pairCandidate.copy(mentionIdA = "mention:x"), "mentionIdA", Rule.MalformedId)
    assertRule(pairCandidate.copy(mentionIdB = workId), "mentionIdB", Rule.MalformedId)
    assertRule(
      pairCandidate.copy(mentionIdB = pairCandidate.mentionIdA),
      "mentionIdB",
      Rule.Consistency
    )
    assertRule(
      pairCandidate.copy(positionB = pairCandidate.positionA),
      "positionB",
      Rule.Consistency
    )
  }

  test("publication team: mentions and positions align, ascend and are distinct") {
    assertEquals(errs(team), Vector.empty)
    assertRule(team.copy(mentionIds = Vector(mention0.mentionId)), "mentionIds", Rule.Consistency)
    assertRule(team.copy(positions = Vector(0)), "positions", Rule.Consistency)
    assertRule(team.copy(positions = Vector(1, 0)), "positions", Rule.Consistency)
    assertRule(team.copy(positions = Vector(-1, 1)), "positions[0]", Rule.Range)
    val dup = Vector(mention0.mentionId, mention0.mentionId)
    assertRule(team.copy(mentionIds = dup), "mentionIds", Rule.Consistency)
    assertRule(
      team.copy(mentionIds = Vector("x", mention1.mentionId)),
      "mentionIds[0]",
      Rule.MalformedId
    )
  }

  test("directed graph edges keep their direction and endpoint classes") {
    val authored = GraphEdge(
      edgeId = StableIds.graphEdgeId(EdgeClass.Authored, workId, researcherA, "g", Vector(workId)),
      fromId = workId,
      edgeType = EdgeClass.Authored,
      toId = researcherA,
      properties = Map.empty,
      provenance = derived(Vector(workId), "g")
    )
    assertRule(authored, "fromId", Rule.MalformedId)
    assertRule(authored, "toId", Rule.MalformedId)
    assert(errs(authored).forall(_.rule != Rule.PairOrder))
  }

  test("COAUTHORED_WITH edges carry their required properties") {
    val noCount =
      coauthorGraphEdge.copy(properties = coauthorGraphEdge.properties - "jointPublicationCount")
    assertRule(noCount, "properties.jointPublicationCount", Rule.Required)
    val noPointer =
      coauthorGraphEdge.copy(properties = coauthorGraphEdge.properties - "coauthorEdgeId")
    assertRule(noPointer, "properties.coauthorEdgeId", Rule.Required)
  }

  // Time windows ---------------------------------------------------------------------------

  test("time window: start year after end year is rejected; equal years are accepted") {
    val e = coauthorEdge
    val inverted = e.copy(windowStartYear = 2027, windowEndYear = 2026)
    assertRule(inverted, "windowStartYear", Rule.TimeWindow)
    assertRule(
      metrics.copy(windowStartYear = 2027, windowEndYear = 2026),
      "windowStartYear",
      Rule.TimeWindow
    )
    assertRule(
      plan.copy(windowStartYear = Some(2027), windowEndYear = Some(2026)),
      "windowStartYear",
      Rule.TimeWindow
    )
    assertEquals(errs(metrics.copy(windowStartYear = 2020, windowEndYear = 2020)), Vector.empty)
  }

  test("time window: collaboration years must be ordered and inside the window") {
    assertRule(
      coauthorEdge.copy(firstCollaborationYear = 2022, lastCollaborationYear = 2021),
      "firstCollaborationYear",
      Rule.TimeWindow
    )
    assertRule(
      coauthorEdge.copy(firstCollaborationYear = 2014),
      "firstCollaborationYear",
      Rule.TimeWindow
    )
    val props = coauthorGraphEdge.properties.updated("firstCollaborationYear", "2022")
    assertRule(
      coauthorGraphEdge.copy(properties = props),
      "properties.firstCollaborationYear",
      Rule.TimeWindow
    )
  }

  test("time window: a plan window has both years or neither") {
    assertRule(plan.copy(windowEndYear = None), "windowStartYear", Rule.TimeWindow)
    assertEquals(errs(plan.copy(windowStartYear = None, windowEndYear = None)), Vector.empty)
  }

  // Record consistency ---------------------------------------------------------------------

  test("record-level consistency rules") {
    assertRule(team.copy(teamSize = 3), "teamSize", Rule.Consistency)
    assertRule(
      team.copy(researcherIds = Vector(researcherA, researcherA), teamSize = 2),
      "researcherIds",
      Rule.Consistency
    )
    assertRule(work.copy(normalizedTitle = "Graph"), "normalizedTitle", Rule.Consistency)
    assertRule(work.copy(authors = Vector(mention1)), "authors[0].position", Rule.Consistency)
    assertRule(work.copy(source = SourceType.OpenAlex), "source", Rule.Consistency)
    assertRule(
      coauthorEdge.copy(jointPublicationCount = 1),
      "representativeWorkIds",
      Rule.Consistency
    )
    assertRule(claim.copy(evidenceIds = Vector.empty), "evidenceIds", Rule.Consistency)
    assertEquals(
      errs(
        claim.copy(evidenceIds = Vector.empty, verificationStatus = VerificationStatus.Unsupported)
      ),
      Vector.empty
    )
    val stray = claim.copy(evidenceIds =
      Vector(StableIds.evidenceId(EvidenceType.Metric, None, "m://x", None, None))
    )
    assertRule(response.copy(claims = Vector(stray)), "claims[0].evidenceIds", Rule.Consistency)
    assertRule(response.copy(abstained = true), "uncertainty", Rule.Required)
    val llm = matchDecision.copy(modelId = Some("model-x"))
    assertRule(llm, "modelId", Rule.Consistency)
    assertRule(matchDecision.copy(reasonCodes = Vector.empty), "reasonCodes", Rule.Required)
    assertRule(
      plan.copy(operations = Vector(QueryOperation.ResearcherRanking)),
      "rankingMetric",
      Rule.Required
    )
    assertRule(researcher.copy(orcid = None), "orcid", Rule.Consistency)
    assertRule(evidence.copy(evidenceType = EvidenceType.TextChunk), "chunkId", Rule.Required)
  }

  test("ValidationError renders path, rule and message") {
    val e = ValidationError("a.b", Rule.PairOrder, "msg")
    assertEquals(e.render, "a.b [PairOrder]: msg")
  }
