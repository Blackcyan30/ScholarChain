package scholarchain.core

import java.time.Instant

import scholarchain.core.ids.{IdHash, Normalization, StableIds}
import scholarchain.core.model.*

/** One valid instance of every record type. All identifiers are fictional fixture values that only
  * satisfy the normal forms (the ORCID is ORCID's documented example iD).
  */
object Fixtures:
  private def right[A](e: Either[?, A]): A = e.fold(l => sys.error(s"fixture: $l"), identity)

  val dblpSnapshot: String = right(StableIds.snapshotId("dblp", "2026-11-01"))
  val openAlexSnapshot: String = right(StableIds.snapshotId("openalex", "2026-10-28"))
  val configDigest: String = IdHash.textHash("fixture configuration")

  val manifest: RunManifest =
    val params = Map("subset" -> "sample")
    RunManifest(
      runId = StableIds.runId(
        "hadoop-parse-dblp",
        "git:3c00e13",
        1,
        configDigest,
        1,
        Vector(dblpSnapshot),
        Vector.empty,
        params
      ),
      jobName = "hadoop-parse-dblp",
      codeVersion = "git:3c00e13",
      configVersion = 1,
      configDigest = configDigest,
      attempt = 1,
      inputSnapshotIds = Vector(dblpSnapshot),
      inputRunIds = Vector.empty,
      parameters = params
    )

  val runId: String = manifest.runId

  val dblpKey = "conf/example/DoeR19"
  val workId: String = right(StableIds.workId(SourceType.Dblp, dblpKey))
  val workId2: String = right(StableIds.workId(SourceType.Dblp, "journals/example/RoeD21"))
  val venueId: String = right(StableIds.venueIdFromDblpStream("conf/example"))
  val institutionId: String = right(StableIds.institutionIdFromRor("05abcde12"))
  val topicId: String = right(StableIds.topicIdFromOpenAlex("T10001"))
  val orcid = "0000-0002-1825-0097"
  val researcherA: String = right(StableIds.researcherIdFromOrcid(orcid))
  val researcherB: String =
    right(
      StableIds.Anchor.dblpPerson("homepages/00/0001").flatMap(StableIds.scholarChainResearcherId)
    )
  // canonical order: "researcher:orcid:..." < "researcher:sc1:..."
  val (pairA, pairB) = StableIds.canonicalPair(researcherA, researcherB)

  val dblpProvenance: Provenance = Provenance(
    sourceType = SourceType.Dblp,
    sourceRecordIds = Vector(dblpKey),
    snapshotId = Some(dblpSnapshot),
    runId = runId,
    policyVersion = Some("dblp-parse-v1"),
    promptVersion = None
  )

  def derived(sources: Vector[String], policy: String): Provenance = Provenance(
    sourceType = SourceType.ScholarChain,
    sourceRecordIds = sources,
    snapshotId = None,
    runId = runId,
    policyVersion = Some(policy),
    promptVersion = None
  )

  val mention0: AuthorMention = AuthorMention(
    mentionId = StableIds.mentionId(SourceType.Dblp, dblpKey, 0),
    workId = workId,
    position = 0,
    rawName = "Josiah Carberry",
    normalizedName = Normalization.name("Josiah Carberry"),
    orcid = Some(orcid),
    dblpPersonKey = None,
    openAlexAuthorId = None,
    institutionIds = Vector(institutionId),
    provenance = dblpProvenance
  )

  val mention1: AuthorMention = AuthorMention(
    mentionId = StableIds.mentionId(SourceType.Dblp, dblpKey, 1),
    workId = workId,
    position = 1,
    rawName = "Renée Doe 0001",
    normalizedName = Normalization.name("Renée Doe"),
    orcid = None,
    dblpPersonKey = Some("homepages/00/0001"),
    openAlexAuthorId = None,
    institutionIds = Vector.empty,
    provenance = dblpProvenance
  )

  val title = "Graph-Processing at Scale: An Example!"

  val work: WorkRecord = WorkRecord(
    workId = workId,
    source = SourceType.Dblp,
    sourceRecordId = dblpKey,
    title = title,
    normalizedTitle = Normalization.title(title),
    year = Some(2019),
    venueId = Some(venueId),
    doi = Some("10.1234/example.2019.001"),
    arxivId = None,
    authors = Vector(mention0, mention1),
    abstractTextRef = None,
    provenance = dblpProvenance
  )

  val researcher: CanonicalResearcher = CanonicalResearcher(
    researcherId = researcherA,
    displayName = "Josiah Carberry",
    normalizedName = "josiah carberry",
    orcid = Some(orcid),
    dblpPersonKeys = Vector.empty,
    openAlexAuthorIds = Vector("A1000000001"),
    mentionIds = Vector(mention0.mentionId),
    institutionIds = Vector(institutionId),
    provenance = derived(Vector(mention0.mentionId), "er-v1")
  )

  val authorship: AuthorshipRecord = AuthorshipRecord(
    researcherId = researcherA,
    workId = workId,
    mentionId = mention0.mentionId,
    position = 0,
    year = Some(2019),
    matchConfidence = 0.97,
    provenance = derived(Vector(mention0.mentionId), "er-v1")
  )

  val team: PublicationTeam = PublicationTeam(
    workId = workId,
    year = Some(2019),
    researcherIds = Vector(researcherA, researcherB),
    mentionIds = Vector(mention0.mentionId, mention1.mentionId),
    positions = Vector(0, 1),
    teamSize = 2,
    provenance = derived(Vector(workId), "team-v1")
  )

  val pairCandidate: CoauthorPairCandidate = CoauthorPairCandidate(
    researcherA = pairA,
    researcherB = pairB,
    workId = workId,
    year = Some(2019),
    mentionIdA = mention0.mentionId,
    positionA = 0,
    mentionIdB = mention1.mentionId,
    positionB = 1,
    provenance = derived(Vector(workId), "pairs-v1")
  )

  val coauthorEdge: CoauthorEdge = CoauthorEdge(
    edgeId = StableIds.coauthorEdgeId(pairA, pairB, 2015, 2026, "graph-v1"),
    researcherA = pairA,
    researcherB = pairB,
    jointPublicationCount = 2,
    firstCollaborationYear = 2019,
    lastCollaborationYear = 2021,
    representativeWorkIds = Vector(workId, workId2),
    windowStartYear = 2015,
    windowEndYear = 2026,
    provenance = derived(Vector(workId, workId2), "graph-v1")
  )

  val metrics: ResearcherMetrics = ResearcherMetrics(
    researcherId = researcherA,
    publicationCount = 2,
    distinctCoauthorCount = 1,
    totalCoauthorOccurrences = 2,
    averageCoauthorsPerPaper = 1.0,
    maximumCoauthorsOnOnePaper = 1,
    maximumTeamWorkIds = Vector(workId, workId2),
    weightedDegree = 2.0,
    componentId = "cc-1",
    componentSize = 2,
    communityId = Some("community-17"),
    bridgeScore = Some(0.25),
    coreness = Some(1),
    windowStartYear = 2015,
    windowEndYear = 2026,
    provenance = derived(Vector(coauthorEdge.edgeId), "graph-v1")
  )

  val venue: Venue = Venue(venueId, "Example Conference on Graphs", Some("ECG"), dblpProvenance)

  val institution: Institution = Institution(
    institutionId = institutionId,
    name = "Example University",
    rorId = Some("05abcde12"),
    countryCode = Some("US"),
    provenance = Provenance(
      SourceType.OpenAlex,
      Vector("I1000000001"),
      Some(openAlexSnapshot),
      runId,
      Some("openalex-parse-v1"),
      None
    )
  )

  val topic: Topic = Topic(
    topicId = topicId,
    label = "Distributed Systems",
    normalizedLabel = "distributed systems",
    parentTopicId = None,
    provenance = Provenance(
      SourceType.OpenAlex,
      Vector("T10001"),
      Some(openAlexSnapshot),
      runId,
      Some("openalex-parse-v1"),
      None
    )
  )

  val matchDecision: MatchDecision = MatchDecision(
    sourceId = mention1.mentionId,
    targetId = researcherB,
    features = Map("nameSimilarity" -> 0.91, "coauthorOverlap" -> 0.5),
    rulesFired = Vector("dblp-person-key-exact"),
    decision = MatchOutcome.Accepted,
    confidence = 0.99,
    reasonCodes = Vector("EXACT_DBLP_PERSON_KEY"),
    modelId = None,
    decidedAt = Instant.parse("2026-11-20T12:00:00Z"),
    provenance = derived(Vector(mention1.mentionId), "er-v1")
  )

  val matchCandidate: MatchCandidate =
    val (l, r) = StableIds.canonicalPair(mention0.mentionId, mention1.mentionId)
    val block = "carberry j"
    MatchCandidate(
      candidateId = StableIds.matchCandidateId(CandidateKind.Researcher, l, r, block, "block-v1"),
      kind = CandidateKind.Researcher,
      leftId = l,
      rightId = r,
      leftSource = SourceType.Dblp,
      rightSource = SourceType.OpenAlex,
      leftSourceRecordId = dblpKey,
      rightSourceRecordId = "W2064053341",
      blockKey = block,
      blockSource = BlockSource.NameInitial,
      features = Vector(
        MatchFeature("coauthorOverlap", 0.5),
        MatchFeature("nameSimilarity", 0.91),
        MatchFeature("yearDistance", 2.0)
      ),
      provenance = derived(Vector(l, r), "block-v1")
    )

  val exactIdentifierKey: ExactIdentifierKey = ExactIdentifierKey(
    idType = ExactIdType.Doi,
    idValue = "10.1234/example.2019.001",
    subjectId = workId,
    provenance = dblpProvenance
  )

  val rejectRecord: RejectRecord =
    val loc = "dblp.xml.gz@byte=1048576"
    RejectRecord(
      rejectId = StableIds.rejectId(
        "dblp-extract",
        SourceType.Dblp,
        loc,
        RejectReason.MissingRequiredField,
        runId
      ),
      stage = "dblp-extract",
      inputLocation = loc,
      reason = RejectReason.MissingRequiredField,
      detail = "record has no title",
      rawExcerpt = Some("<article key=\"journals/example/NoTitle19\"></article>"),
      provenance = dblpProvenance.copy(sourceRecordIds = Vector("journals/example/NoTitle19"))
    )

  val researcherNode: GraphNode = GraphNode(
    nodeId = researcherA,
    nodeClass = NodeClass.Researcher,
    label = "Josiah Carberry",
    properties = Map("orcid" -> orcid),
    provenance = derived(Vector(researcherA), "graph-v1")
  )

  val coauthorGraphEdge: GraphEdge =
    val prov = derived(Vector(coauthorEdge.edgeId), "graph-v1")
    GraphEdge(
      edgeId = StableIds.graphEdgeId(
        EdgeClass.CoauthoredWith,
        pairA,
        pairB,
        "graph-v1",
        prov.sourceRecordIds
      ),
      fromId = pairA,
      edgeType = EdgeClass.CoauthoredWith,
      toId = pairB,
      properties = Map(
        "jointPublicationCount" -> "2",
        "firstCollaborationYear" -> "2019",
        "lastCollaborationYear" -> "2021",
        "coauthorEdgeId" -> coauthorEdge.edgeId
      ),
      provenance = prov
    )

  val queryId: String = StableIds.queryId("fixture-request-1")

  val evidence: EvidenceItem =
    val path = Some(Vector(pairA, pairB))
    val uri = "neptune://graph/coauthored-with"
    EvidenceItem(
      evidenceId = StableIds.evidenceId(EvidenceType.GraphPath, None, uri, None, path),
      evidenceType = EvidenceType.GraphPath,
      workId = None,
      subjectIds = Vector(pairA, pairB),
      sourceUri = uri,
      chunkId = None,
      graphPath = path,
      score = 0.842,
      text = Some("Josiah Carberry coauthored 2 works with Renee Doe between 2019 and 2021."),
      provenance = derived(Vector(coauthorGraphEdge.edgeId), "fusion-v1")
    )

  val bundle: EvidenceBundle = EvidenceBundle(
    bundleId = StableIds.evidenceBundleId(queryId, Vector(evidence.evidenceId)),
    queryId = queryId,
    items = Vector(evidence),
    provenance = derived(Vector(queryId), "fusion-v1")
  )

  val plan: QueryPlan = QueryPlan(
    queryId = queryId,
    question = "Who are the direct coauthors of Josiah Carberry since 2015?",
    operations = Vector(QueryOperation.ResolveResearcher, QueryOperation.DirectCoauthors),
    seedEntityIds = Vector(researcherA),
    rankingMetric = None,
    windowStartYear = Some(2015),
    windowEndYear = Some(2026),
    parameters = Map("limit" -> "10"),
    provenance = Provenance(
      SourceType.ScholarChain,
      Vector(queryId),
      None,
      runId,
      None,
      Some("planner-prompt-v1")
    )
  )

  val claimText = "Josiah Carberry has 1 distinct coauthor in the 2015 to 2026 window."

  val claim: AnswerClaim = AnswerClaim(
    claimId = StableIds.claimId(queryId, 0, claimText),
    text = claimText,
    evidenceIds = Vector(evidence.evidenceId),
    verificationStatus = VerificationStatus.Verified,
    uncertainty = Some("Depends on the er-v1 identity resolution policy."),
    provenance = Provenance(
      SourceType.ScholarChain,
      Vector(evidence.evidenceId),
      None,
      runId,
      Some("verify-v1"),
      Some("verifier-prompt-v1")
    )
  )

  val response: AnswerResponse = AnswerResponse(
    queryId = queryId,
    answer = "Josiah Carberry has one direct coauthor in the selected window.",
    claims = Vector(claim),
    evidenceIds = Vector(evidence.evidenceId),
    abstained = false,
    uncertainty = None,
    provenance = Provenance(
      SourceType.ScholarChain,
      Vector(bundle.bundleId),
      None,
      runId,
      Some("fusion-v1"),
      Some("synthesis-prompt-v1")
    )
  )

/** A record with its codec and validator, so suites can iterate over every record type. */
final case class Sample[T](record: T)(using
    val codec: scholarchain.core.wire.RecordCodec[T],
    val validator: scholarchain.core.validation.Validator[T]
):
  import scholarchain.core.wire.{Wire, WireError}
  def recordType: String = codec.recordType
  def json: ujson.Obj = Wire.toJson(record)
  def decode(v: ujson.Value): Either[WireError, T] = Wire.fromJsonValidated[T](v)
  def errors: Vector[scholarchain.core.validation.ValidationError] = validator.validate(record)
  def goldenResource: String = s"wire/${codec.recordType}.v${codec.schemaVersion}.json"

object Samples:
  import Fixtures.*
  val all: Vector[Sample[?]] = Vector(
    Sample(dblpProvenance),
    Sample(mention0),
    Sample(work),
    Sample(researcher),
    Sample(authorship),
    Sample(team),
    Sample(pairCandidate),
    Sample(coauthorEdge),
    Sample(metrics),
    Sample(venue),
    Sample(institution),
    Sample(topic),
    Sample(matchDecision),
    Sample(matchCandidate),
    Sample(exactIdentifierKey),
    Sample(rejectRecord),
    Sample(researcherNode),
    Sample(coauthorGraphEdge),
    Sample(evidence),
    Sample(bundle),
    Sample(plan),
    Sample(claim),
    Sample(response),
    Sample(manifest)
  )
