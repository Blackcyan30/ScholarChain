package scholarchain.core.ids

import scholarchain.core.model.{
  CandidateKind,
  DocumentType,
  EdgeClass,
  EvidenceType,
  NodeClass,
  RejectReason,
  SourceType
}

/** Stable, deterministic, timestamp-independent identifiers.
  *
  * Every stable ID is `<kind>:<rest>`. Namespaced IDs are `<kind>:<namespace>:<normal form>`;
  * hashed IDs are `<kind>:<h>` or `<kind>:sc1:<h>` where `<h>` is [[IdHash.digest]] (32 lowercase
  * hex characters of SHA-256). Builders that take already-normalized inputs throw
  * IllegalArgumentException on a precondition violation (a programming error); builders that take
  * raw external identifiers return Either.
  */
object StableIds:

  // Kinds ----------------------------------------------------------------------------------------

  val Work = "work"
  val Researcher = "researcher"
  val Mention = "mention"
  val Venue = "venue"
  val Institution = "institution"
  val Topic = "topic"
  val Snapshot = "snapshot"
  val Coauthor = "coauthor"
  val Chunk = "chunk"
  val Edge = "edge"
  val Evidence = "evidence"
  val Bundle = "bundle"
  val Claim = "claim"
  val Query = "query"
  val Run = "run"
  val Candidate = "candidate"
  val Reject = "reject"

  /** Kinds whose rest is exactly 32 lowercase hex characters. */
  val HashedKinds: Set[String] =
    Set(Mention, Coauthor, Chunk, Edge, Evidence, Bundle, Claim, Query, Run, Candidate, Reject)

  /** Namespace of versioned ScholarChain identity IDs (scheme version 1). */
  val ScholarChainNamespace = "sc1"

  private def hashed(kind: String, domain: String, fields: Seq[String]): String =
    s"$kind:${IdHash.digest(domain, fields)}"

  private def sc1(kind: String, domain: String, fields: Seq[String]): String =
    s"$kind:$ScholarChainNamespace:${IdHash.digest(domain, fields)}"

  private def nonEmpty(name: String, v: String): Unit =
    require(v.nonEmpty, s"$name must not be empty")

  private def opt(name: String, v: Option[String]): String =
    v.foreach(x => require(x.nonEmpty, s"$name, when present, must not be empty"))
    v.getOrElse("")

  private def list(xs: Seq[String]): Seq[String] = xs.size.toString +: xs

  // Work ----------------------------------------------------------------------------------------

  /** Work ID: namespace plus the authoritative source ID of the record's own source.
    *
    * DBLP -> `work:dblp:<DBLP record key>`, OPENALEX -> `work:openalex:<W id>`, CROSSREF ->
    * `work:doi:<DOI>`, ARXIV -> `work:arxiv:<arXiv id>`, SEMANTIC_SCHOLAR -> `work:s2:<paper id>`.
    * The source ID is normalized first (see [[ExternalIds]]). ORCID and SCHOLARCHAIN have no work
    * namespace. Records of different sources that describe one work are linked by MatchDecision,
    * never by rewriting an ID.
    */
  def workId(source: SourceType, sourceRecordId: String): Either[IdError, String] =
    for
      ns <- workNamespace(source).toRight(
        IdError("work ID", sourceRecordId, s"source ${source.wire} has no work namespace")
      )
      id <- normalizeWorkSourceId(source, sourceRecordId)
    yield s"$Work:$ns:$id"

  /** Work ID namespace of a source: DBLP dblp, OPENALEX openalex, CROSSREF doi, ARXIV arxiv,
    * SEMANTIC_SCHOLAR s2; ORCID and SCHOLARCHAIN have none.
    */
  def workNamespace(source: SourceType): Option[String] = source match
    case SourceType.Dblp                            => Some("dblp")
    case SourceType.OpenAlex                        => Some("openalex")
    case SourceType.Crossref                        => Some("doi")
    case SourceType.Arxiv                           => Some("arxiv")
    case SourceType.SemanticScholar                 => Some("s2")
    case SourceType.Orcid | SourceType.ScholarChain => None

  /** Normal form of a work record's native source ID (the WorkRecord.sourceRecordId). */
  def normalizeWorkSourceId(source: SourceType, raw: String): Either[IdError, String] =
    source match
      case SourceType.Dblp     => ExternalIds.normalizeDblpRecordKey(raw)
      case SourceType.OpenAlex =>
        ExternalIds.normalizeOpenAlex(raw, Set(ExternalIds.OpenAlexWork))
      case SourceType.Crossref                        => ExternalIds.normalizeDoi(raw)
      case SourceType.Arxiv                           => ExternalIds.normalizeArxiv(raw)
      case SourceType.SemanticScholar                 => ExternalIds.normalizeS2PaperId(raw)
      case SourceType.Orcid | SourceType.ScholarChain =>
        Left(IdError("work source ID", raw, s"source ${source.wire} has no work records"))

  /** Fallback work ID for a record with no authoritative source ID: `work:sc1:` +
    * digest("scholarchain/work/v1", [normalizedTitle, year or "", firstAuthorName or ""]).
    * normalizedTitle and firstAuthorName must already be in [[Normalization.text]] form.
    */
  def scholarChainWorkId(
      normalizedTitle: String,
      year: Option[Int],
      firstAuthorNormalizedName: Option[String]
  ): String =
    nonEmpty("normalizedTitle", normalizedTitle)
    require(normalizedTitle == Normalization.title(normalizedTitle), "title not normalized")
    firstAuthorNormalizedName.foreach(n =>
      require(n == Normalization.name(n) && n.nonEmpty, "name not normalized")
    )
    sc1(
      Work,
      "scholarchain/work/v1",
      Seq(normalizedTitle, year.fold("")(_.toString), opt("name", firstAuthorNormalizedName))
    )

  // Researcher ----------------------------------------------------------------------------------

  /** Researcher ID from a validated ORCID: `researcher:orcid:<ORCID normal form>`. */
  def researcherIdFromOrcid(raw: String): Either[IdError, String] =
    ExternalIds.normalizeOrcid(raw).map(s"$Researcher:orcid:" + _)

  /** Identity anchors: the deterministic key a ScholarChain identity ID is derived from. Entity
    * resolution picks the anchor of a cluster: its DBLP person key when the cluster has exactly
    * one, otherwise its lexicographically smallest mention ID.
    */
  object Anchor:
    def dblpPerson(raw: String): Either[IdError, String] =
      ExternalIds.normalizeDblpPersonKey(raw).map("dblp-person:" + _)
    def openAlexAuthor(raw: String): Either[IdError, String] =
      ExternalIds
        .normalizeOpenAlex(raw, Set(ExternalIds.OpenAlexAuthor))
        .map("openalex-author:" + _)
    def s2Author(raw: String): Either[IdError, String] =
      ExternalIds.normalizeS2AuthorId(raw).map("s2-author:" + _)
    def mention(mentionId: String): Either[IdError, String] =
      if isMentionId(mentionId) then Right(mentionId)
      else Left(IdError("mention ID", mentionId, "expected mention:<32 hex>"))

    def isValid(anchor: String): Boolean =
      def after(p: String) = anchor.substring(p.length)
      if anchor.startsWith("dblp-person:") then ExternalIds.isDblpPersonKey(after("dblp-person:"))
      else if anchor.startsWith("openalex-author:") then
        ExternalIds.isOpenAlex(after("openalex-author:"), Set(ExternalIds.OpenAlexAuthor))
      else if anchor.startsWith("s2-author:") then ExternalIds.isS2AuthorId(after("s2-author:"))
      else isMentionId(anchor)

  /** Versioned ScholarChain identity ID: `researcher:sc1:` + digest("scholarchain/researcher/v1",
    * [anchor]), used when no validated ORCID exists. The anchor must satisfy [[Anchor.isValid]].
    */
  def scholarChainResearcherId(anchor: String): Either[IdError, String] =
    if Anchor.isValid(anchor) then Right(sc1(Researcher, "scholarchain/researcher/v1", Seq(anchor)))
    else Left(IdError("identity anchor", anchor, "not a valid anchor"))

  // Mention -------------------------------------------------------------------------------------

  /** Author mention ID: `mention:` + digest("scholarchain/mention/v1", [source wire name,
    * normal-form sourceRecordId of the work record, position]). position is the 0-based author
    * position in the source record.
    */
  def mentionId(source: SourceType, sourceRecordId: String, position: Int): String =
    nonEmpty("sourceRecordId", sourceRecordId)
    require(position >= 0, "position must be >= 0")
    hashed(Mention, "scholarchain/mention/v1", Seq(source.wire, sourceRecordId, position.toString))

  // Venue, institution, topic, snapshot ---------------------------------------------------------

  def venueIdFromDblpStream(raw: String): Either[IdError, String] =
    ExternalIds.normalizeDblpStreamKey(raw).map(s"$Venue:dblp:" + _)

  /** Venue ID of a DBLP record key's stream; `Right(None)` for a two-segment key. */
  def venueIdFromDblpRecordKey(recordKey: String): Either[IdError, Option[String]] =
    ExternalIds.dblpStreamKeyOf(recordKey).flatMap {
      case Some(stream) => venueIdFromDblpStream(stream).map(Some(_))
      case None         => Right(None)
    }

  def venueIdFromOpenAlex(raw: String): Either[IdError, String] =
    ExternalIds.normalizeOpenAlex(raw, Set(ExternalIds.OpenAlexSource)).map(s"$Venue:openalex:" + _)

  def institutionIdFromRor(raw: String): Either[IdError, String] =
    ExternalIds.normalizeRor(raw).map(s"$Institution:ror:" + _)

  def institutionIdFromOpenAlex(raw: String): Either[IdError, String] =
    ExternalIds
      .normalizeOpenAlex(raw, Set(ExternalIds.OpenAlexInstitution))
      .map(s"$Institution:openalex:" + _)

  /** `institution:sc1:` + digest("scholarchain/institution/v1", [normalizedName, ISO 3166-1 alpha-2
    * country code uppercase or ""]).
    */
  def scholarChainInstitutionId(normalizedName: String, countryCode: Option[String]): String =
    nonEmpty("normalizedName", normalizedName)
    require(normalizedName == Normalization.name(normalizedName), "name not normalized")
    countryCode.foreach(c => require(c.matches("^[A-Z]{2}$"), "country code must be [A-Z]{2}"))
    sc1(Institution, "scholarchain/institution/v1", Seq(normalizedName, countryCode.getOrElse("")))

  def topicIdFromOpenAlex(raw: String): Either[IdError, String] =
    ExternalIds
      .normalizeOpenAlex(raw, Set(ExternalIds.OpenAlexTopic))
      .map(s"$Topic:openalex:" + _)

  /** `topic:sc1:` + digest("scholarchain/topic/v1", [normalizedLabel]). */
  def scholarChainTopicId(normalizedLabel: String): String =
    nonEmpty("normalizedLabel", normalizedLabel)
    require(normalizedLabel == Normalization.label(normalizedLabel), "label not normalized")
    sc1(Topic, "scholarchain/topic/v1", Seq(normalizedLabel))

  private val DatasetIdPattern = "^[a-z0-9]+(-[a-z0-9]+)*$".r
  private val SnapshotLabelPattern = "^[A-Za-z0-9][A-Za-z0-9._-]*$".r

  /** Dataset snapshot ID: `snapshot:<datasetId>:<snapshotLabel>`, datasetId lowercase kebab case
    * (`^[a-z0-9]+(-[a-z0-9]+)*$`, the manifest's dataset id), label `^[A-Za-z0-9][A-Za-z0-9._-]*$`
    * (for example a release date `2026-08-01`).
    */
  def snapshotId(datasetId: String, snapshotLabel: String): Either[IdError, String] =
    if !DatasetIdPattern.matches(datasetId) then
      Left(IdError("dataset id", datasetId, "expected lowercase kebab case"))
    else if !SnapshotLabelPattern.matches(snapshotLabel) then
      Left(IdError("snapshot label", snapshotLabel, "expected [A-Za-z0-9._-]"))
    else Right(s"$Snapshot:$datasetId:$snapshotLabel")

  // Undirected pairs ----------------------------------------------------------------------------

  /** Canonical order of an undirected pair: the two distinct IDs sorted ascending by
    * String.compareTo (UTF-16 code units, equal to byte order for the ASCII IDs used here). The
    * smaller ID is first (researcherA, fromId); self-pairs are not allowed.
    */
  def canonicalPair(x: String, y: String): (String, String) =
    require(x != y, s"an undirected pair needs two distinct IDs, got '$x' twice")
    if x.compareTo(y) < 0 then (x, y) else (y, x)

  def isCanonicalPair(first: String, second: String): Boolean = first.compareTo(second) < 0

  // Coauthor edge -------------------------------------------------------------------------------

  /** Coauthor edge ID: `coauthor:` + digest("scholarchain/coauthor-edge/v1", [researcherA,
    * researcherB, windowStartYear, windowEndYear, policyVersion]) with (researcherA, researcherB)
    * the canonical pair. The arguments may come in either order.
    */
  def coauthorEdgeId(
      researcherX: String,
      researcherY: String,
      windowStartYear: Int,
      windowEndYear: Int,
      policyVersion: String
  ): String =
    require(isResearcherId(researcherX) && isResearcherId(researcherY), "need researcher IDs")
    require(windowStartYear <= windowEndYear, "window start year after end year")
    nonEmpty("policyVersion", policyVersion)
    val (a, b) = canonicalPair(researcherX, researcherY)
    hashed(
      Coauthor,
      "scholarchain/coauthor-edge/v1",
      Seq(a, b, windowStartYear.toString, windowEndYear.toString, policyVersion)
    )

  // Chunk or profile ----------------------------------------------------------------------------

  /** Chunk or profile ID: `chunk:` + digest("scholarchain/chunk/v1", [entityId, sourceVersion,
    * documentType wire name, ordinal or "", textHash]) with textHash = [[IdHash.textHash]] of the
    * chunk text.
    */
  def chunkId(
      entityId: String,
      sourceVersion: String,
      documentType: DocumentType,
      ordinal: Option[Int],
      textHash: String
  ): String =
    require(isStableId(entityId), s"entityId is not a stable ID: '$entityId'")
    nonEmpty("sourceVersion", sourceVersion)
    ordinal.foreach(o => require(o >= 0, "ordinal must be >= 0"))
    require(IdHash.TextHashPattern.matches(textHash), "textHash must be sha256:<64 hex>")
    hashed(
      Chunk,
      "scholarchain/chunk/v1",
      Seq(entityId, sourceVersion, documentType.wire, ordinal.fold("")(_.toString), textHash)
    )

  // Graph edge ----------------------------------------------------------------------------------

  /** Canonical endpoints of a graph edge: the canonical pair for an undirected edge class
    * (COAUTHORED_WITH), (fromId, toId) unchanged otherwise.
    */
  def canonicalEndpoints(edgeType: EdgeClass, fromId: String, toId: String): (String, String) =
    if edgeType.undirected then canonicalPair(fromId, toId) else (fromId, toId)

  /** Graph edge ID: `edge:` + digest("scholarchain/graph-edge/v1", [edgeType wire name, from, to,
    * policyVersion, n, e1..en]) where (from, to) are the canonical endpoints and e1..en are the
    * source evidence IDs (the edge's provenance sourceRecordIds), distinct and sorted ascending.
    */
  def graphEdgeId(
      edgeType: EdgeClass,
      fromId: String,
      toId: String,
      policyVersion: String,
      sourceEvidence: Seq[String]
  ): String =
    require(isNodeId(fromId) && isNodeId(toId), "endpoints must be node IDs")
    nonEmpty("policyVersion", policyVersion)
    require(sourceEvidence.nonEmpty && sourceEvidence.forall(_.nonEmpty), "need source evidence")
    val (f, t) = canonicalEndpoints(edgeType, fromId, toId)
    hashed(
      Edge,
      "scholarchain/graph-edge/v1",
      Seq(edgeType.wire, f, t, policyVersion) ++ list(sourceEvidence.distinct.sorted)
    )

  // Evidence ------------------------------------------------------------------------------------

  /** Evidence ID: `evidence:` + digest("scholarchain/evidence/v1", [evidenceType wire name, workId
    * or "", sourceUri, chunkId or "", n, p1..pn]) where p1..pn is the graph path in order (n = 0
    * when absent).
    */
  def evidenceId(
      evidenceType: EvidenceType,
      workId: Option[String],
      sourceUri: String,
      chunkId: Option[String],
      graphPath: Option[Vector[String]]
  ): String =
    nonEmpty("sourceUri", sourceUri)
    hashed(
      Evidence,
      "scholarchain/evidence/v1",
      Seq(evidenceType.wire, opt("workId", workId), sourceUri, opt("chunkId", chunkId)) ++
        list(graphPath.getOrElse(Vector.empty))
    )

  /** Evidence bundle ID: `bundle:` + digest("scholarchain/evidence-bundle/v1", [queryId, n,
    * e1..en]) with e1..en the bundle's evidence IDs, distinct and sorted ascending.
    */
  def evidenceBundleId(queryId: String, evidenceIds: Seq[String]): String =
    require(isQueryId(queryId), "need a query ID")
    hashed(Bundle, "scholarchain/evidence-bundle/v1", queryId +: list(evidenceIds.distinct.sorted))

  // Query and claim -----------------------------------------------------------------------------

  /** Query ID: `query:` + digest("scholarchain/query/v1", [requestKey]) where requestKey is the
    * client Idempotency-Key, or a request UUID the service generates once per request.
    */
  def queryId(requestKey: String): String =
    nonEmpty("requestKey", requestKey)
    hashed(Query, "scholarchain/query/v1", Seq(requestKey))

  /** Claim ID: `claim:` + digest("scholarchain/claim/v1", [queryId, ordinal, textHash(text)]). */
  def claimId(queryId: String, ordinal: Int, text: String): String =
    require(isQueryId(queryId), "need a query ID")
    require(ordinal >= 0, "ordinal must be >= 0")
    hashed(Claim, "scholarchain/claim/v1", Seq(queryId, ordinal.toString, IdHash.textHash(text)))

  // Run -----------------------------------------------------------------------------------------

  /** Run ID: `run:` + digest("scholarchain/run/v1", [jobName, codeVersion, configVersion,
    * configDigest, attempt, n, s1..sn, m, r1..rm, p, k1, v1, .., kp, vp]) with s = input snapshot
    * IDs and r = input run IDs (each distinct, sorted ascending) and (k, v) = parameters sorted by
    * key. No clock value enters the hash; a deliberate rerun of the same inputs increments attempt.
    */
  def runId(
      jobName: String,
      codeVersion: String,
      configVersion: Int,
      configDigest: String,
      attempt: Int,
      inputSnapshotIds: Seq[String],
      inputRunIds: Seq[String],
      parameters: Map[String, String]
  ): String =
    nonEmpty("jobName", jobName)
    nonEmpty("codeVersion", codeVersion)
    nonEmpty("configDigest", configDigest)
    require(attempt >= 1, "attempt must be >= 1")
    val params = parameters.toSeq.sortBy(_._1).flatMap((k, v) => Seq(k, v))
    hashed(
      Run,
      "scholarchain/run/v1",
      Seq(jobName, codeVersion, configVersion.toString, configDigest, attempt.toString) ++
        list(inputSnapshotIds.distinct.sorted) ++ list(inputRunIds.distinct.sorted) ++
        (parameters.size.toString +: params)
    )

  // Match candidate and reject -------------------------------------------------------------------

  /** Match candidate ID: `candidate:` + digest("scholarchain/match-candidate/v1", [kind wire name,
    * leftId, rightId, blockKey, policyVersion]) with (leftId, rightId) the canonical pair; the
    * arguments may come in either order. The block key is part of the ID, so one pair found in two
    * blocks is two candidates that share (leftId, rightId); consolidating them is phase 5 work.
    */
  def matchCandidateId(
      kind: CandidateKind,
      idX: String,
      idY: String,
      blockKey: String,
      policyVersion: String
  ): String =
    nonEmpty("blockKey", blockKey)
    nonEmpty("policyVersion", policyVersion)
    val (l, r) = canonicalPair(idX, idY)
    hashed(
      Candidate,
      "scholarchain/match-candidate/v1",
      Seq(kind.wire, l, r, blockKey, policyVersion)
    )

  /** Reject ID: `reject:` + digest("scholarchain/reject/v1", [stage, source type wire name,
    * inputLocation, reason wire name, runId]). Deterministic: a rerun of the same run ID over the
    * same input rejects the same record under the same ID.
    */
  def rejectId(
      stage: String,
      sourceType: SourceType,
      inputLocation: String,
      reason: RejectReason,
      runId: String
  ): String =
    nonEmpty("stage", stage)
    nonEmpty("inputLocation", inputLocation)
    nonEmpty("runId", runId)
    hashed(
      Reject,
      "scholarchain/reject/v1",
      Seq(stage, sourceType.wire, inputLocation, reason.wire, runId)
    )

  // Recognizers ---------------------------------------------------------------------------------

  /** Splits `<kind>:<rest>` at the first colon. */
  def split(id: String): Option[(String, String)] =
    val i = id.indexOf(':')
    if i <= 0 then None else Some((id.substring(0, i), id.substring(i + 1)))

  private def namespaced(id: String, kind: String): Option[(String, String)] =
    split(id).collect { case (`kind`, rest) => rest }.flatMap(split)

  private def isHashed(id: String, kind: String): Boolean =
    split(id).exists((k, rest) => k == kind && IdHash.isHex32(rest))

  def isWorkId(id: String): Boolean = namespaced(id, Work).exists {
    case ("dblp", v)     => ExternalIds.isDblpRecordKey(v)
    case ("openalex", v) => ExternalIds.isOpenAlex(v, Set(ExternalIds.OpenAlexWork))
    case ("doi", v)      => ExternalIds.isDoi(v)
    case ("arxiv", v)    => ExternalIds.isArxiv(v)
    case ("s2", v)       => ExternalIds.isS2PaperId(v)
    case ("sc1", v)      => IdHash.isHex32(v)
    case _               => false
  }

  def isResearcherId(id: String): Boolean = namespaced(id, Researcher).exists {
    case ("orcid", v) => ExternalIds.isOrcid(v)
    case ("sc1", v)   => IdHash.isHex32(v)
    case _            => false
  }

  def isVenueId(id: String): Boolean = namespaced(id, Venue).exists {
    case ("dblp", v)     => ExternalIds.isDblpStreamKey(v)
    case ("openalex", v) => ExternalIds.isOpenAlex(v, Set(ExternalIds.OpenAlexSource))
    case _               => false
  }

  def isInstitutionId(id: String): Boolean = namespaced(id, Institution).exists {
    case ("ror", v)      => ExternalIds.isRor(v)
    case ("openalex", v) => ExternalIds.isOpenAlex(v, Set(ExternalIds.OpenAlexInstitution))
    case ("sc1", v)      => IdHash.isHex32(v)
    case _               => false
  }

  def isTopicId(id: String): Boolean = namespaced(id, Topic).exists {
    case ("openalex", v) =>
      ExternalIds.isOpenAlex(v, Set(ExternalIds.OpenAlexTopic))
    case ("sc1", v) => IdHash.isHex32(v)
    case _          => false
  }

  def isSnapshotId(id: String): Boolean = namespaced(id, Snapshot).exists((d, l) =>
    DatasetIdPattern.matches(d) && SnapshotLabelPattern.matches(l)
  )

  def isMentionId(id: String): Boolean = isHashed(id, Mention)
  def isCoauthorEdgeId(id: String): Boolean = isHashed(id, Coauthor)
  def isChunkId(id: String): Boolean = isHashed(id, Chunk)
  def isGraphEdgeId(id: String): Boolean = isHashed(id, Edge)
  def isEvidenceId(id: String): Boolean = isHashed(id, Evidence)
  def isBundleId(id: String): Boolean = isHashed(id, Bundle)
  def isClaimId(id: String): Boolean = isHashed(id, Claim)
  def isQueryId(id: String): Boolean = isHashed(id, Query)
  def isRunId(id: String): Boolean = isHashed(id, Run)
  def isMatchCandidateId(id: String): Boolean = isHashed(id, Candidate)
  def isRejectId(id: String): Boolean = isHashed(id, Reject)

  /** True for an ID of the given node class. */
  def isNodeIdOf(nodeClass: NodeClass, id: String): Boolean = nodeClass match
    case NodeClass.Researcher      => isResearcherId(id)
    case NodeClass.AuthorMention   => isMentionId(id)
    case NodeClass.Work            => isWorkId(id)
    case NodeClass.Venue           => isVenueId(id)
    case NodeClass.Institution     => isInstitutionId(id)
    case NodeClass.Topic           => isTopicId(id)
    case NodeClass.TextChunk       => isChunkId(id)
    case NodeClass.DatasetSnapshot => isSnapshotId(id)

  def nodeClassOf(id: String): Option[NodeClass] = NodeClass.values.find(isNodeIdOf(_, id))

  def isNodeId(id: String): Boolean = nodeClassOf(id).isDefined

  /** True for any well-formed stable ID of any kind. */
  def isStableId(id: String): Boolean =
    isNodeId(id) || isCoauthorEdgeId(id) || isGraphEdgeId(id) || isEvidenceId(id) ||
      isBundleId(id) || isClaimId(id) || isQueryId(id) || isRunId(id) || isMatchCandidateId(id) ||
      isRejectId(id)
