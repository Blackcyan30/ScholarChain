# Module `core`

## Purpose

Shared domain records, stable identifiers, serialization and configuration contracts.
Pipeline stages exchange data only through these versioned contracts on S3.

## Owner and paths

- Owner: domain-engineer (documentation-engineer owns only this file).
- sbt project: `core`; folder: `modules/core`.
- Main sources: `modules/core/src/main/scala/scholarchain/core/` with the packages
  `model`, `ids`, `wire`, `validation` and `config`.
- Base config: `modules/core/src/main/resources/scholarchain/scholarchain-v1.conf`.
- `modules/core/src/main/java/.gitkeep` is the only placeholder left.
- Unit-test root: `tests/module-unit/core/` (never `src/test`).
- Frozen wire examples: `tests/module-unit/core/resources/wire/<RecordType>.v<N>.json`.

## Public API

Source: the T3 domain-engineer report, sections "Public API summary", "Stable ID
formulas", "Pair canonicalization rule", "Configuration precedence" and "Schema
versions".
Report: `docs/agent-runs/phase-03/step-04-domain-engineer-report-full.md`.
Wire field names are the Scala field names shown.
Unlisted field types are String; `provenance` is `Provenance`.
T8 (work order P03-T8b) changed the HOCON parser, `loadFromProcess`, the DBLP keys and
`venueIdFromDblpRecordKey`; report `docs/agent-runs/phase-03/step-08-domain-engineer-report.md`.

### Wire rules (ruling 2026-11-21, "strict")

- Int fields take an integral JSON number within Int range.
- Long fields take an integral JSON number with magnitude at most 2^53-1.
- Writing a Long outside that range fails.
- Double fields take a finite JSON number.
- Boolean fields take `true` or `false`.
- A JSON string never stands in for a number or a boolean.
- null is allowed only for Option fields.
- Enum Scala case names differ from their wire names, for example `SourceType.Dblp`
  is written "DBLP".
- The wire name is the contract.
- Enforced in code by `scholarchain.core.wire.StrictJson` (below); the T9d repair
  added it.

### Package `scholarchain.core.model`

- `trait WireEnum { def wire: String }`
- `object WireEnum`:
  - `readWriter[E <: WireEnum](typeName: String, values: Array[E]): ReadWriter[E]`
  - `fromWire[E <: WireEnum](values: Array[E], s: String): Option[E]`
- Enums, all `(val wire: String) extends WireEnum`, each with a given ReadWriter.
  Wire values:
  - `SourceType`: DBLP, OPENALEX, ORCID, CROSSREF, SEMANTIC_SCHOLAR, ARXIV,
    SCHOLARCHAIN
  - `MatchOutcome`: ACCEPTED, REJECTED, UNRESOLVED, CONFLICT
  - `EvidenceType`: PUBLICATION, AUTHORSHIP, COAUTHOR_EDGE, GRAPH_PATH, METRIC,
    TEXT_CHUNK, MATCH_DECISION
  - `CollaborationMetric`: PUBLICATION_COUNT, DISTINCT_COAUTHOR_COUNT,
    TOTAL_COAUTHOR_OCCURRENCES, AVERAGE_COAUTHORS_PER_PAPER,
    MAXIMUM_COAUTHORS_ON_ONE_PAPER, WEIGHTED_DEGREE, JOINT_PUBLICATION_COUNT,
    COMPONENT_SIZE, BRIDGE_SCORE, CORENESS
  - `QueryOperation`: RESOLVE_RESEARCHER, RESEARCHER_RANKING, MAXIMUM_TEAM_SIZE,
    DIRECT_COAUTHORS, SHORTEST_PATH, COMPONENT_LOOKUP, COMMUNITY_COMPARISON,
    BRIDGE_RANKING, TEMPORAL_COMPARISON, TOPIC_FILTER, INSTITUTION_FILTER,
    SEMANTIC_EXPLANATION
  - `VerificationStatus`: VERIFIED, PARTIALLY_SUPPORTED, UNSUPPORTED, CONFLICTING
  - `NodeClass(wire, idKind)`: Researcher/researcher, AuthorMention/mention,
    Work/work, Venue/venue, Institution/institution, Topic/topic, TextChunk/chunk,
    DatasetSnapshot/snapshot
  - `EdgeClass(wire, undirected)`: AUTHORED, RESOLVES_TO, COAUTHORED_WITH
    (undirected), PUBLISHED_IN, AFFILIATED_WITH, HAS_TOPIC, DERIVED_FROM,
    SUPPORTED_BY
  - `DocumentType`: RESEARCHER_PROFILE, COMMUNITY_SUMMARY, PAPER_ABSTRACT,
    COLLABORATION_PATH, TOPIC_INSTITUTION_SUMMARY
- `object InstantWire { given ReadWriter[java.time.Instant] }`: ISO-8601 strings.
- Records, all `final case class ... derives ReadWriter`:
  - `Provenance(sourceType: SourceType, sourceRecordIds: Vector[String],
    snapshotId: Option[String], runId: String, policyVersion: Option[String],
    promptVersion: Option[String])`
    Validation requires a non-blank `policyVersion` or `promptVersion` (AGENTS.md hard
    rule 3).
  - `AuthorMention(mentionId, workId, position: Int, rawName, normalizedName,
    orcid: Option[String], dblpPersonKey: Option[String],
    openAlexAuthorId: Option[String], institutionIds: Vector[String], provenance)`
  - `WorkRecord(workId, source: SourceType, sourceRecordId, title, normalizedTitle,
    year: Option[Int], venueId: Option[String], doi: Option[String],
    arxivId: Option[String], authors: Vector[AuthorMention],
    abstractTextRef: Option[String], provenance)`
  - `CanonicalResearcher(researcherId, displayName, normalizedName,
    orcid: Option[String], dblpPersonKeys: Vector[String],
    openAlexAuthorIds: Vector[String], mentionIds: Vector[String],
    institutionIds: Vector[String], provenance)`
  - `AuthorshipRecord(researcherId, workId, mentionId, position: Int,
    year: Option[Int], matchConfidence: Double, provenance)`
  - `PublicationTeam(workId, year: Option[Int], researcherIds: Vector[String],
    mentionIds: Vector[String], positions: Vector[Int], teamSize: Int, provenance)`
    (schema v2, P04-T6a; `mentionIds` and `positions` are parallel to `researcherIds`
    and name each researcher's first mention; positions ascend in author order)
  - `CoauthorPairCandidate(researcherA, researcherB, workId, year: Option[Int],
    mentionIdA, positionA: Int, mentionIdB, positionB: Int, provenance)`
    (schema v2, P04-T6a; the mention and position of each endpoint follow that
    endpoint after `canonicalPair`)
  - `CoauthorPairCandidateV3` adds `teamSize: Int` to the v2 pair fields.
    Its wire record type is `CoauthorPairCandidate` at schema v3.
    Team size is at least two, and positions can have gaps after team deduplication.
    J08 emits v3 pairs with the actual team size (P04-T10a).
  - `SourceAuthorObservation` v1 stores one OpenAlex or ORCID source profile, including
    its source identifiers, names, affiliation names, institution, topic and work IDs.
  - `OrcidWorkAssertion` v2 stores a source ORCID, put-code, optional title, work IDs
    and `OrcidWorkIdentifier` values with source-declared relationships.
  - `SourceWorkMetadata` v1 keeps source work identifiers, topics and optional abstract
    text alongside the source work ID and provenance.
  - `SourceWorkAffiliation` v1 keeps source affiliation strings for a work and mention
    position with provenance, without resolving institution identity.
    J02 writes these contracts in the approved bounded local scope through `ec75da8`.
    `d0478cf` committed the normalizer. [J02 contract](../hadoop/JOBS.md).
  - `CoauthorEdge(edgeId, researcherA, researcherB, jointPublicationCount: Long,
    firstCollaborationYear: Int, lastCollaborationYear: Int,
    representativeWorkIds: Vector[String], windowStartYear: Int,
    windowEndYear: Int, provenance)`
  - `ResearcherMetrics(researcherId, publicationCount: Long,
    distinctCoauthorCount: Long, totalCoauthorOccurrences: Long,
    averageCoauthorsPerPaper: Double, maximumCoauthorsOnOnePaper: Long,
    maximumTeamWorkIds: Vector[String], weightedDegree: Double, componentId: String,
    componentSize: Long, communityId: Option[String], bridgeScore: Option[Double],
    coreness: Option[Int], windowStartYear: Int, windowEndYear: Int, provenance)`
  - `Venue(venueId, name, acronym: Option[String], provenance)`
  - `Institution(institutionId, name, rorId: Option[String],
    countryCode: Option[String], provenance)`
  - `Topic(topicId, label, normalizedLabel, parentTopicId: Option[String],
    provenance)`
  - `MatchDecision(sourceId, targetId, features: Map[String, Double],
    rulesFired: Vector[String], decision: MatchOutcome, confidence: Double,
    reasonCodes: Vector[String], modelId: Option[String], decidedAt: Instant,
    provenance)`
  - `GraphNode(nodeId, nodeClass: NodeClass, label,
    properties: Map[String, String], provenance)`
  - `GraphEdge(edgeId, fromId, edgeType: EdgeClass, toId,
    properties: Map[String, String], provenance)`
  - `EvidenceItem(evidenceId, evidenceType: EvidenceType, workId: Option[String],
    subjectIds: Vector[String], sourceUri, chunkId: Option[String],
    graphPath: Option[Vector[String]], score: Double, text: Option[String],
    provenance)`
  - `EvidenceBundle(bundleId, queryId, items: Vector[EvidenceItem], provenance)`
  - `QueryPlan(queryId, question, operations: Vector[QueryOperation],
    seedEntityIds: Vector[String], rankingMetric: Option[CollaborationMetric],
    windowStartYear: Option[Int], windowEndYear: Option[Int],
    parameters: Map[String, String], provenance)`
  - `AnswerClaim(claimId, text, evidenceIds: Vector[String],
    verificationStatus: VerificationStatus, uncertainty: Option[String],
    provenance)`
  - `AnswerResponse(queryId, answer, claims: Vector[AnswerClaim],
    evidenceIds: Vector[String], abstained: Boolean, uncertainty: Option[String],
    provenance)`
  - `RunManifest(runId, jobName, codeVersion, configVersion: Int, configDigest,
    attempt: Int, inputSnapshotIds: Vector[String], inputRunIds: Vector[String],
    parameters: Map[String, String])`; it has no Provenance.

#### Pipeline records (P04-T1, schema v1)

Full list: `docs/agent-runs/phase-04/step-02-domain-engineer-api.md`.
Files: `PipelineEnums.scala`, `PipelineRecords.scala`.
- Enums: `CandidateKind` (RESEARCHER, WORK), `BlockSource` (NAME_INITIAL, NAME_FULL,
  COAUTHOR_CONTEXT, TITLE_TOKEN, TITLE_YEAR, VENUE_YEAR, AFFILIATION, EXACT_IDENTIFIER),
  `ExactIdType` (DOI, ARXIV, OPENALEX_WORK, S2_PAPER are work subjects; ORCID,
  OPENALEX_AUTHOR, S2_AUTHOR, DBLP_PERSON are mention subjects) and `RejectReason`
  (MALFORMED_RECORD, UNSUPPORTED_RECORD_TYPE, MISSING_REQUIRED_FIELD, INVALID_IDENTIFIER,
  CONTRACT_VIOLATION).
- `MatchFeature(name, value: Double)`: name `^[a-z][A-Za-z0-9]*$`, value finite.
- `MatchCandidate(candidateId, kind, leftId, rightId, leftSource, rightSource,
  leftSourceRecordId, rightSourceRecordId, blockKey, blockSource,
  features: Vector[MatchFeature], provenance)`:
  - `leftId < rightId` by `String.compareTo`; mention IDs for RESEARCHER, work IDs for
    WORK;
  - features strictly ascending by name (a Vector, so the bytes are stable);
  - `provenance.sourceRecordIds == [leftId, rightId]`; `policyVersion` is required.
- `ExactIdentifierKey(idType, idValue, subjectId, provenance)`: `idValue` is in the
  `ExternalIds` normal form of `idType`.
- `RejectRecord(rejectId, stage, inputLocation, reason, detail, rawExcerpt: Option,
  provenance)`: `rawExcerpt` at most 1000 characters; `provenance.sourceRecordIds` is
  the native key, else `[inputLocation]`.
- IDs (`StableIds`, new kinds `Candidate` and `Reject`; `isStableId` accepts both):
  - `candidate:<32 hex>` = H(`scholarchain/match-candidate/v1`, [kind wire, leftId,
    rightId, blockKey, policyVersion]); `matchCandidateId` takes either pair order;
    `isMatchCandidateId`.
  - `reject:<32 hex>` = H(`scholarchain/reject/v1`, [stage, `provenance.sourceType`
    wire, inputLocation, reason wire, runId]); `rejectId`; `isRejectId`.
- Wire: `RecordCodec` givens for the 3 records; validators `Validator.matchCandidate`,
  `exactIdentifierKey` and `rejectRecord` (IdMismatch is checked).
- Frozen examples: `tests/module-unit/core/resources/wire/{MatchCandidate,
  ExactIdentifierKey,RejectRecord}.v1.json`.

#### Source-bound exact link records (P04-T8+T9)

- `ExactIndexEntry` v4 binds an identifier assertion to its native source record.
  Work and author-mention assertions derive identity from the native key and, for
  a mention, its zero-based author position.
  Source author and ORCID item entries validate their corresponding native IDs.
  Embedded ORCID assertions validate derived work IDs against normalized self claims.
  `ExactIndexEntry.fromV1` adapts a legacy `ExactIdentifierKey` value.
- `ExactLinkEvidence` v5 holds two ordered index entries, `MATCH` or `CONFLICT`,
  and derived provenance referencing both entries.
  It records evidence for downstream policy. That policy owns merge decisions.
- `OrcidWorkIdentifiers.normalize` returns a canonical DOI or arXiv identifier and
  work ID, or a typed rejection for invalid input.
  The caller evaluates the ORCID relationship. The helper uses locale-neutral casing.
- The codecs accept `ExactIndexEntry` v4 and `ExactLinkEvidence` v5.
  Earlier wire fixtures are retained for rejection tests.
  [Domain owner evidence][exact-link-evidence].

### Package `scholarchain.core.ids`

- `IdError(idType: String, input: String, reason: String)`, with `message`.
- `object IdHash`:
  - `Separator`, `HexLength = 32`, `TextHashPattern`
  - `digest(domain: String, fields: Seq[String]): String`
  - `sha256Hex(s: String): String`
  - `textHash(text: String): String`
  - `isHex32(s: String): Boolean`
- `object Normalization`: `text`, `title`, `name`, `label`, each `(s: String): String`.
- `object ExternalIds`:
  - `normalizeDoi`, `isDoi`
  - `orcidCheckCharacter(first15: String): Char`, `normalizeOrcid`, `isOrcid`
  - Letter constants: `OpenAlexWork`, `OpenAlexAuthor`, `OpenAlexSource`,
    `OpenAlexInstitution`, `OpenAlexPublisher`, `OpenAlexFunder`, `OpenAlexAward`,
    `OpenAlexTopic`
  - `normalizeOpenAlex(raw, allowed: Set[Char])`, `isOpenAlex(s, allowed)`
  - `normalizeArxiv`, `isArxiv`
  - `normalizeDblpRecordKey`, `isDblpRecordKey`
  - `normalizeDblpPersonKey`, `isDblpPersonKey`
  - `normalizeDblpStreamKey`, `isDblpStreamKey`
  - `dblpStreamKeyOf(recordKey): Either[IdError, Option[String]]`: the first 2 segments,
    so `conf/kdd/SmithJ19` gives `conf/kdd`; a 2-segment key such as `ms/Ley2006` gives
    `None`.
  - `normalizeS2PaperId`, `isS2PaperId`, `normalizeS2AuthorId`, `isS2AuthorId`
  - `normalizeRor`, `isRor`
  - Every `normalizeX` returns `Either[IdError, String]`; every `isX` returns
    `Boolean`.
- `object StableIds`:
  - Kind constants: `Work`, `Researcher`, `Mention`, `Venue`, `Institution`, `Topic`,
    `Snapshot`, `Coauthor`, `Chunk`, `Edge`, `Evidence`, `Bundle`, `Claim`, `Query`,
    `Run`; plus `HashedKinds` and `ScholarChainNamespace = "sc1"`.
  - Builders that return `Either[IdError, String]`:
    - `workId(source: SourceType, sourceRecordId: String)`
    - `normalizeWorkSourceId(source, raw)`
    - `researcherIdFromOrcid(raw)`
    - `scholarChainResearcherId(anchor)`
    - `venueIdFromDblpStream`, `venueIdFromOpenAlex`
    - `institutionIdFromRor`, `institutionIdFromOpenAlex`
    - `topicIdFromOpenAlex`
    - `snapshotId(datasetId, snapshotLabel)`
  - `workNamespace(source): Option[String]`
  - `venueIdFromDblpRecordKey(recordKey: String): Either[IdError, Option[String]]`:
    `venue:dblp:<stream key>`, or `None` when the key has no stream (2 segments).
  - `object Anchor`: `dblpPerson`, `openAlexAuthor`, `s2Author`, `mention` (each
    returns `Either[IdError, String]`), and `isValid(anchor): Boolean`.
  - Builders that return String and throw IllegalArgumentException on a broken
    precondition:
    - `scholarChainWorkId(normalizedTitle: String, year: Option[Int],
      firstAuthorNormalizedName: Option[String])`
    - `mentionId(source: SourceType, sourceRecordId: String, position: Int)`
    - `scholarChainInstitutionId(normalizedName: String,
      countryCode: Option[String])`
    - `scholarChainTopicId(normalizedLabel: String)`
    - `coauthorEdgeId(researcherX: String, researcherY: String,
      windowStartYear: Int, windowEndYear: Int, policyVersion: String)`
    - `chunkId(entityId: String, sourceVersion: String, documentType: DocumentType,
      ordinal: Option[Int], textHash: String)`
    - `graphEdgeId(edgeType: EdgeClass, fromId: String, toId: String,
      policyVersion: String, sourceEvidence: Seq[String])`
    - `evidenceId(evidenceType: EvidenceType, workId: Option[String],
      sourceUri: String, chunkId: Option[String], graphPath: Option[Vector[String]])`
    - `evidenceBundleId(queryId: String, evidenceIds: Seq[String])`
    - `queryId(requestKey: String)`
    - `claimId(queryId: String, ordinal: Int, text: String)`
    - `runId(jobName: String, codeVersion: String, configVersion: Int,
      configDigest: String, attempt: Int, inputSnapshotIds: Seq[String],
      inputRunIds: Seq[String], parameters: Map[String, String])`
  - Pair helpers:
    - `canonicalPair(x, y): (String, String)` (throws on a self-pair)
    - `isCanonicalPair(first, second): Boolean`
    - `canonicalEndpoints(edgeType, fromId, toId): (String, String)`
  - Recognizers, each returning Boolean:
    - `split(id): Option[(String, String)]`
    - `isWorkId`, `isResearcherId`, `isVenueId`, `isInstitutionId`, `isTopicId`,
      `isSnapshotId`, `isMentionId`
    - `isCoauthorEdgeId`, `isChunkId`, `isGraphEdgeId`, `isEvidenceId`,
      `isBundleId`, `isClaimId`, `isQueryId`, `isRunId`
    - `isNodeIdOf(nodeClass, id)`, `nodeClassOf(id): Option[NodeClass]`,
      `isNodeId`, `isStableId`

### Package `scholarchain.core.wire`

- `object StrictJson extends upickle.AttributeTagged`: the project's uPickle Api object.
  - `MaxSafeLong = 2^53 - 1`.
  - Readers: strict `Int`, `Long`, `Double` and `Boolean`, as in "Wire rules" above.
    A JSON string or null never reads as a number or boolean.
  - Writers: `Long` throws outside magnitude 2^53-1; `Double` throws on NaN or
    Infinity.
  - Every core record ReadWriter comes from it (`Enums.scala`, `Records.scala`,
    `Wire.scala` import from it).
    Downstream code imports `ReadWriter` and friends from `StrictJson`, never from
    `upickle.default`.
- `final case class RecordCodec[T](recordType: String, schemaVersion: Int,
  supportedVersions: Set[Int])(using val rw: ReadWriter[T])`.
  - Its companion object holds the 21 givens, found without imports.
  - `RecordCodec.V1 = Set(1)`, `RecordCodec.V2 = Set(2)`.
- `enum WireError`, with `message`:
  - `MalformedJson(detail)`
  - `NotAnObject`
  - `MissingEnvelopeField(field)`
  - `WrongRecordType(expected, actual)`
  - `UnsupportedSchemaVersion(recordType, version, supported)`
  - `UndecodableRecord(recordType, detail)`
  - `InvalidRecord(recordType, errors: Vector[ValidationError])`
- `object Wire`:
  - `RecordTypeField = "recordType"`, `SchemaVersionField = "schemaVersion"`
  - `toJson[T: RecordCodec](t): ujson.Obj`
  - `write[T: RecordCodec](t): String`
  - `fromJson[T: RecordCodec](json: ujson.Value): Either[WireError, T]`
  - `read[T: RecordCodec](text: String): Either[WireError, T]`
  - `readValidated[T](text)(using RecordCodec[T], Validator[T]): Either[WireError, T]`
  - `fromJsonValidated[T](json)(using RecordCodec[T], Validator[T])`
    returns `Either[WireError, T]`
- A JSON `null` in a non-Option field is rejected, naming its path, for example
  `authors[1].provenance.runId is null; only Option fields may be null`.

### Package `scholarchain.core.validation`

- `enum Rule`: MissingProvenance, ConfidenceOutOfRange, MalformedId, IdMismatch,
  PairOrder, TimeWindow, Required, Range, Consistency.
- `final case class ValidationError(path: String, rule: Rule, message: String)`, with
  `render`.
  Example path: `authors[1].provenance.runId`.
- `trait Validator[T] { def validate(t: T): Vector[ValidationError] }`.
  - Its companion object holds named givens for all 21 types: `provenance`,
    `authorMention`, `workRecord`, `canonicalResearcher`, `authorshipRecord`,
    `publicationTeam`, `coauthorPairCandidate`, `coauthorEdge`, `researcherMetrics`,
    `venue`, `institution`, `topic`, `matchDecision`, `graphNode`, `graphEdge`,
    `evidenceItem`, `evidenceBundle`, `queryPlan`, `answerClaim`, `answerResponse`,
    `runManifest`.
  - Also `Validator.CoauthoredWithKeys`.
- `object Validation`:
  - `validate[T: Validator](t): Either[Vector[ValidationError], T]`
  - `errors[T: Validator](t): Vector[ValidationError]`
- `Checks`: a public helper for building validators.
- Validators recompute the edge, coauthor, evidence, bundle, run and work IDs and
  report `IdMismatch` when they differ.

### Package `scholarchain.core.config`

- Typed config:
  - `ScholarChainConfig(configVersion, application, storage, neptune, s3Vectors,
    entityResolution, graph, retrieval, models, operations)`
  - `ApplicationConfig(environment, region)`
  - `StorageConfig(rawBucket, curatedBucket, graphBucket, ragBucket)`
  - `NeptuneConfig(endpoint, port: Int, queryTimeoutMs: Long)`
  - `S3VectorsConfig(vectorBucket, indexes: VectorIndexesConfig(researchers,
    communities, abstracts, paths, topicInstitutions))`
  - `EntityResolutionConfig(policyVersion, acceptThreshold, rejectThreshold,
    llmBandMin, llmBandMax: Double)`
  - `GraphConfig(policyVersion, windowStartYear: Int, windowEndYear: Int,
    bridge: BridgeConfig(algorithm, sampleSize: Int, randomSeed: Long))`
  - `RetrievalConfig(graphLimit, vectorLimit, contextTokenBudget, maxPathDepth: Int,
    fusionPolicyVersion)`
  - `ModelsConfig(embeddingModel, synthesisModel, verificationModel)`
  - `OperationsConfig(synchronousDeadlineMs: Long, maxWorkflowRetries: Int,
    maxConcurrentLlmCalls: Int)`
- `enum ConfigError`, with `message`:
  - `Unreadable(origin, detail)`
  - `ParseFailure(origin, detail)`
  - `UnsupportedConfigVersion(origin, found: Option[String], supported)`
  - `UnknownKey(origin, key)`
  - `MissingKey(key)`
  - `MalformedPlaceholder(key, value)`
  - `UnresolvedPlaceholder(key, variable)`
  - `InvalidValue(key, value, expected)`
  - `ConstraintViolation(key, detail)`
- `ConfigFile(origin: String, text: String)`.
- `trait ConfigFileParser { def parse(file: ConfigFile):
  Either[ConfigError, Map[String, String]] }`.
- `object HoconConfigFileParser extends ConfigFileParser`, with no `resolve()`.
  Unquoted substitutions, lists and nulls give `ParseFailure`.
  A quoted `"${VAR}"` stays literal; `ConfigLoader` resolves it.
- `ResolvedConfig(values, origins)`, with `canonicalText` and `digest`.
  `origins` gives each key's file origin, or the environment variable name for an env
  override.
- `object ConfigLoader`:
  - Constants: `SupportedConfigVersions`, `ConfigVersionKey`, `OverlayFilesEnvVar`,
    `OverrideEnvPrefix`, `BaseResource`, `EnvironmentOrigin`
  - `enum ValueKind`; `Keys: Vector[(String, ValueKind)]`, 37 keys
  - `envVarFor(key)`
  - `resolvePlaceholders(key, value, env)`
  - `resolve(base, overlays, env, parser): Either[Vector[ConfigError], ResolvedConfig]`
  - `load(base, overlays, env, parser): Either[Vector[ConfigError], ScholarChainConfig]`
  - `loadFromProcess(parser, env: Map[String, String] = sys.env)`
  - `decode(rc)`
  - `readFile(path)`, `readResource(name)`
- Placeholder variables used by the base file:
  - Spec names: RAW_BUCKET, CURATED_BUCKET, GRAPH_BUCKET, RAG_BUCKET,
    NEPTUNE_ENDPOINT, VECTOR_BUCKET, EMBEDDING_MODEL_ID, SYNTHESIS_MODEL_ID,
    VERIFICATION_MODEL_ID.
  - Added: SCHOLARCHAIN_ENVIRONMENT, AWS_REGION, NEPTUNE_PORT,
    NEPTUNE_QUERY_TIMEOUT_MS, VECTOR_INDEX_RESEARCHERS, VECTOR_INDEX_COMMUNITIES,
    VECTOR_INDEX_ABSTRACTS, VECTOR_INDEX_PATHS, VECTOR_INDEX_TOPIC_INSTITUTIONS,
    ER_POLICY_VERSION, ER_ACCEPT_THRESHOLD, ER_REJECT_THRESHOLD, ER_LLM_BAND_MIN,
    ER_LLM_BAND_MAX, GRAPH_POLICY_VERSION, GRAPH_WINDOW_START_YEAR,
    GRAPH_WINDOW_END_YEAR, BRIDGE_ALGORITHM, BRIDGE_SAMPLE_SIZE, BRIDGE_RANDOM_SEED,
    RETRIEVAL_GRAPH_LIMIT, RETRIEVAL_VECTOR_LIMIT, RETRIEVAL_CONTEXT_TOKEN_BUDGET,
    RETRIEVAL_MAX_PATH_DEPTH, FUSION_POLICY_VERSION, SYNC_DEADLINE_MS,
    MAX_WORKFLOW_RETRIES, MAX_CONCURRENT_LLM_CALLS.

### Stable ID formulas

The hash `H(domain, fields)`:
1. Build the input: `domain + U+001F + fields.mkString(U+001F)`.
2. Encode it as UTF-8 and take SHA-256.
3. Write the digest as lowercase hex and keep the first 32 characters (128 bits).

Encoding rules:
- No field may contain U+001F.
- A missing optional field is `""`, so a present optional value is never empty.
- A list is written as its element count, then the elements.
- `textHash(t)` = `"sha256:" + 64 lowercase hex of SHA-256(UTF-8(NFC(t)))`.

ID shape:
- Namespaced IDs: `<kind>:<namespace>:<normal form>`.
- Hashed IDs: `<kind>:<32 hex>`.
- Versioned identity IDs: `<kind>:sc1:<32 hex>`.

Work IDs (namespace plus the source's own ID):
- DBLP: `work:dblp:<DBLP record key>`
- OPENALEX: `work:openalex:<W id>`
- CROSSREF: `work:doi:<DOI>`
- ARXIV: `work:arxiv:<arXiv id>`
- SEMANTIC_SCHOLAR: `work:s2:<40 hex>`
- No source ID (fallback): `work:sc1:` + H("scholarchain/work/v1", [normalizedTitle,
  year or "", firstAuthorNormalizedName or ""])
- ORCID and SCHOLARCHAIN have no work namespace.

Researcher IDs:
- With a validated ORCID: `researcher:orcid:<ORCID>`.
- Otherwise: `researcher:sc1:` + H("scholarchain/researcher/v1", [anchor]).
  The anchor is one of:
  - `dblp-person:<person key>`
  - `openalex-author:<A id>`
  - `s2-author:<digits>`
  - a mention ID

Hashed IDs:
- Mention: `mention:` + H("scholarchain/mention/v1", [sourceType wire, normal-form
  sourceRecordId, position from 0])
- Coauthor edge: `coauthor:` + H("scholarchain/coauthor-edge/v1", [a, b,
  windowStartYear, windowEndYear, policyVersion]), (a, b) the canonical pair; the
  inputs may come in either order
- Chunk or profile: `chunk:` + H("scholarchain/chunk/v1", [entityId, sourceVersion,
  documentType wire, ordinal or "", textHash(text)])
- Graph edge: `edge:` + H("scholarchain/graph-edge/v1", [edgeType wire, from, to,
  policyVersion, n, e1..en]); (from, to) is the canonical pair for COAUTHORED_WITH,
  unchanged otherwise; e = provenance.sourceRecordIds, distinct and sorted
- Evidence: `evidence:` + H("scholarchain/evidence/v1", [evidenceType wire, workId or
  "", sourceUri, chunkId or "", n, path nodes in order])
- Evidence bundle: `bundle:` + H("scholarchain/evidence-bundle/v1", [queryId, n,
  evidence IDs distinct and sorted])
- Query: `query:` + H("scholarchain/query/v1", [requestKey]), requestKey the
  Idempotency-Key or a request UUID generated once
- Claim: `claim:` + H("scholarchain/claim/v1", [queryId, ordinal, textHash(text)])
- Run: `run:` + H("scholarchain/run/v1", [jobName, codeVersion, configVersion,
  configDigest, attempt, n, snapshot IDs sorted, m, input run IDs sorted, p, k1, v1,
  ..., kp, vp with keys sorted])
- The run ID uses no clock value; a deliberate rerun of the same inputs increments
  `attempt`.

Other namespaced IDs:
- Venue: `venue:dblp:<stream key>`, `venue:openalex:<S id>`
- Institution: `institution:ror:<ROR>`, `institution:openalex:<I id>`,
  `institution:sc1:` + H("scholarchain/institution/v1", [normalizedName, ISO alpha-2
  country code or ""])
- Topic: `topic:openalex:<T id>`, `topic:sc1:` + H("scholarchain/topic/v1",
  [normalizedLabel])
- Snapshot: `snapshot:<datasetId>:<label>`; datasetId `^[a-z0-9]+(-[a-z0-9]+)*$`,
  label `^[A-Za-z0-9][A-Za-z0-9._-]*$`

Text normalization: NFKD, remove `\p{M}`, lowercase with Locale.ROOT, replace each run
of `[^\p{L}\p{N}]` with one space, trim.

External identifier normal forms (DOI, ORCID and OpenAlex are aligned with
`datasets/schemas/linkage-keys.md`; the T3 report lists the others):
- Whitespace rule for every external ID normalizer (repair rounds 2 and 3):
  strip leading and trailing Unicode whitespace, and reject any whitespace inside the ID,
  including after a URL prefix.
- Case rule: prefix and letter matching fold ASCII A-Z only, with no Unicode case folding.
  A dotless i or a long s in a host prefix is rejected, not matched.
- DOI: trim; if it starts with `https://doi.org/`, `http://doi.org/`,
  `https://dx.doi.org/` or `http://dx.doi.org/` (case-insensitive), remove it and
  percent-decode the rest as UTF-8 (a `+` stays, a malformed escape is rejected);
  otherwise remove one leading `doi:` without decoding; lowercase ASCII A-Z only;
  require `^10\.[0-9]{4,9}(\.[0-9]+)*/\S+$`.
  Example: `https://doi.org/10.1109/DAC18072.2020.9218722` becomes
  `10.1109/dac18072.2020.9218722`.
- ORCID: trim; remove one `https://orcid.org/` or `http://orcid.org/`; require
  `^[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}[0-9Xx]$`; uppercase a final x; require a valid
  ISO 7064 MOD 11-2 check character (10 is written X).
  Input without hyphens is rejected, not repaired.
- OpenAlex: trim; remove `https://openalex.org/` or `http://openalex.org/`, then one
  optional entity path (`works/`, `authors/`, `sources/`, `institutions/`,
  `publishers/`, `funders/`, `awards/`, `topics/`); uppercase the first letter;
  require `^[WASIPFGT][1-9][0-9]*$` and the letter the field expects (works W, authors
  A, venues S, institutions I, topics T).
  A leading zero is rejected, never stripped; the manifest agrees (P04-T1).
- DBLP record key: kept verbatim and case-sensitive, `^[a-z]+(/[^\s/]+)+$` (2 or more
  segments), not starting with `homepages/`.
  It also accepts `https://dblp.org/rec/<key>` or `http://`, optionally ending in
  `.html`, `.xml` or `.bib`, and returns the bare key.
  The manifest states the same pattern (agreed in P04-T1).
- DBLP person key: `^homepages(/[^\s/]+){2,}$`; the PID URL `https://dblp.org/pid/<pid>`
  maps to `homepages/<pid>`; a bare PID is rejected.
  UNVERIFIED on both sides.
- DBLP stream key: `^[a-z]+/[^\s/]+$`, the first 2 segments of a record key with 3 or
  more segments.
  A 2-segment key such as `ms/Ley2006` has no stream (`None`).

### Pair canonicalization rule

- An undirected pair is two distinct IDs sorted ascending by `String.compareTo`
  (UTF-16 code units, which equals byte order for these ASCII IDs).
- The smaller ID goes in researcherA or fromId.
- Valid means `first.compareTo(second) < 0`.
  A self-pair or a reversed pair fails with `Rule.PairOrder`.
- This applies to CoauthorPairCandidate, CoauthorEdge and COAUTHORED_WITH GraphEdge.
- COAUTHORED_WITH is the only undirected edge class.
  Every other edge class keeps its direction.

### Configuration precedence

Highest first:
1. An environment override for the key: `SCHOLARCHAIN__` plus the key's segments in
   UPPER_SNAKE, joined by `__`.
   Example: `entityResolution.acceptThreshold` becomes
   `SCHOLARCHAIN__ENTITY_RESOLUTION__ACCEPT_THRESHOLD`.
   The value is taken literally, with no placeholder expansion.
2. Overlay files listed in `SCHOLARCHAIN_CONFIG_FILES` (comma-separated).
   A later file wins.
3. The bundled base file, classpath `scholarchain/scholarchain-v1.conf`.
   Every one of its values is a quoted `${VAR}` placeholder.

Rules applied after the merge:
- Placeholders: `${VAR}` in a value that came from a file is resolved from the
  environment.
  VAR must match `[A-Z_][A-Z0-9_]*`; no default syntax.
  An unset VAR is an error.
- Versions: every file must declare `configVersion` in {1}.
- Unknown keys: an unknown key in a file, or an unknown `SCHOLARCHAIN__` variable, is
  an error.
- No code defaults: nothing has a default value in code.

Constraints:
- `0 <= rejectThreshold <= llmBandMin <= llmBandMax <= acceptThreshold <= 1`.
- `graph.windowStartYear <= graph.windowEndYear`.
- Port in [1, 65535].
- Limits and sizes >= 1; retries >= 0.

`ResolvedConfig.digest` = `textHash` of the sorted `key=value` lines.
This is `RunManifest.configDigest`.

### Schema versions

- 22 record types are at schema version 1, and readers accept {1}.
- `PublicationTeam` and `CoauthorPairCandidate` are at schema version 2 (P04-T6a),
  and their readers accept only {2}: a v1 line fails with
  `UnsupportedSchemaVersion(recordType, 1, Set(2))`.
  A v1 pair carries no mention or position, so none can be derived.
- v2 wire order: `PublicationTeam` recordType, schemaVersion, workId, year,
  researcherIds, mentionIds, positions, teamSize, provenance;
  `CoauthorPairCandidate` recordType, schemaVersion, researcherA, researcherB, workId,
  year, mentionIdA, positionA, mentionIdB, positionB, provenance.
- The validator checks, for a team, that `mentionIds` are mention IDs and distinct,
  that both vectors have the size of `researcherIds`, and that positions are
  non-negative and strictly ascending.
- The v1 frozen examples stay (`PublicationTeam.v1.json`,
  `CoauthorPairCandidate.v1.json`) next to the v2 ones; `tests/contracts` reads the
  fixture of the version the codec declares (`wireTextAt`, `historyFixtures`).
- The top-level JSON is one flat object.
  It starts with `"recordType"` (string) and `"schemaVersion"` (integer), followed by
  the fields in declaration order.
- Nested records (an AuthorMention inside a WorkRecord, every Provenance) carry no
  envelope.
  Their shape is part of the parent's version, so a nested change bumps every parent.
- Option fields are always present: null for None.
  An absent key is a decode error.
- Enums are written as their wire names.
  Instants are ISO-8601 UTC with `Z`.
- Configuration schema version is 1 (`configVersion`).

## Done

- 24 record types (the 20 contract records, `RunManifest` and the 3 of P04-T1), the
  stable ID functions, six enums plus three graph enums, uPickle wire formats with a
  schema version per record, record validation and the configuration loader logic.
- 74 unit tests at T3 in 5 suites (ExternalIds 14, StableIds 14, Wire 11, Validation 19,
  ConfigLoader 16) and 21 frozen golden JSON files.
  `sbt check` passed (T3 report).
- The 13 frozen IDs were recomputed in Python and agree with the Scala output.
- The HOCON file parser `HoconConfigFileParser` (T8, `sbt check` 82 passed, per the
  work order).
- Typesafe Config 1.4.10 is pinned (T7, dependency-updater).
- `StrictJson` enforces the strict number rule.
  `sbt check` was green with 90 core tests (after repair round 3) and 314 contract tests.
- P04-T1 added `MatchCandidate`, `ExactIdentifierKey` and `RejectRecord` at schema v1
  (24 frozen wire files); `sbt check` is green with 99 core tests and 314 contract tests.

- P04-T6a moved `CoauthorPairCandidate` and `PublicationTeam` to schema v2 (typed
  mention IDs and positions; the spec wants the author position on every pair).
  P04-T6c made the contract fixtures version-aware.
  At P04-T6d `sbt check` was green with 103 core tests and 708 contract tests.
- `PublicationTeam` no longer needs positions packed into provenance
  (`<position>:<mentionId>`); J07 and J08 switched to v2 in P04-T6b.
- `a2e7ec6` added the source-bound exact-link contracts, shared ORCID helper and wire
  fixtures. The owner recorded 27 focused and 152 core passes.
  [Domain owner evidence][exact-link-evidence].

[exact-link-evidence]:
 ../../docs/agent-runs/inbox/20261123T160522Z-domain-engineer-P04-T8+T9.md

## Not done

- Entity resolution alias or RESOLVES_TO mapping for researcher IDs that change when an
  ORCID link is found later.

## Known issues

- Readers ignore unknown JSON fields (uPickle default); only the golden tests catch a
  producer that adds a field without bumping the version.
- JSON output is not byte-canonical: Map keys come out in Scala Map order, so the
  golden comparison is structural.
- Whole Doubles are written as integers (`1`, not `1.0`).
  The strict wire number rule is enforced by `StrictJson` (sbt check green, 90 core
  tests at that time, 314 contract tests).
- The null guard walks every decoded record, a cost Spark bulk decode may want to avoid
  later.
- `AuthorMention.normalizedName` is checked only for normal form, not against
  `rawName`, because DBLP adds homonym suffixes like ` 0001`.
- The DBLP person key form and PID mapping are unverified (Q-DBLP-2); the ROR checksum
  is not verified; DOI case folding is ASCII-only (Q-LINK-1).
- arXiv and Semantic Scholar normal forms exist but no selected dataset uses them.
- HOCON `include` is not blocked: base and overlay files are trusted.

## Dependencies

- External libraries only: uPickle 4.4.3 (the only JSON library) and slf4j-api 2.0.20.
- `com.typesafe:config` 1.4.10 (compile scope, project `core` only).
- No project dependency.

Allowed by the boundary table in `AGENTS.md`; no module depends on `services`.

## Phase 7 export contracts, schema version 1

Source: `docs/agent-runs/phase-07/20261122T084110Z-domain-engineer-P07-T2-api.md`.
Corrections are in `docs/agent-runs/phase-07/` in the attachment named
`20261122T084700Z-domain-engineer-P07-T2-api-addendum.md`.
Unicode and duplicate-edge corrections are in the same folder in
`20261122T085300Z-domain-engineer-P07-T2-api-addendum.md`.
The guarded semantic ID producer API is in the same folder in
`20261122T085830Z-domain-engineer-P07-T2-api-addendum.md`.
Each record below is in `scholarchain.core.model` and has a companion `RecordCodec`
and `Validator`.
`Wire.readValidated` checks the version 1 envelope and record invariants.
The six golden JSON files in `tests/module-unit/core/resources/export-v1/` also form
the small shared sample set for both tracks.

Community IDs use the stable researcher ID of the lexicographically smallest member.
The producer selects the representative per window and graph policy and ensures
membership uniqueness.
All windows are inclusive and require `windowStartYear <= windowEndYear`.
Each record's provenance carries its source, run and policy or prompt version.

- `CommunityMembership(communityId: String, researcherId: String,
  windowStartYear: Int, windowEndYear: Int, provenance: Provenance)` records one member.
  `communityId` identifies the representative and `researcherId` identifies the member.
  The representative must sort no later than the member.
- `CommunitySize(communityId: String, memberCount: Long, windowStartYear: Int,
  windowEndYear: Int, provenance: Provenance)` records the distinct member count.
  `communityId` is the representative and `memberCount` must be positive.
- `CrossCommunityEdge(communityA: String, communityB: String,
  coauthorEdgeIds: Vector[String], windowStartYear: Int, windowEndYear: Int,
  provenance: Provenance)` records connections between two communities.
  Endpoints are distinct representative IDs in canonical order.
  `coauthorEdgeIds` is a nonempty, distinct list of supporting coauthor edge IDs.
- `PathEvidence(evidenceId: String, researcherIds: Vector[String],
  coauthorEdgeIds: Vector[String], sourceUri: String, windowStartYear: Int,
  windowEndYear: Int, provenance: Provenance)` records an ordered path.
  `evidenceId` follows `PathEvidence.stableId` described below.
  The nonempty researcher list contains no duplicates and has one edge ID per hop.
  Coauthor edge IDs cannot repeat.
  `sourceUri` identifies the evidence source and must be nonblank.
  The consumer must load referenced graph edges to verify endpoints and evidence.
- `SemanticDocument(documentId: String, documentType: DocumentType, entityId: String,
  sourceVersion: String, ordinal: Option[Int], windowStartYear: Int, windowEndYear: Int,
  textHash: String, textS3Uri: String, sourcePointers: Vector[String],
  provenance: Provenance)` references authoritative text in ordinary S3.
  `documentType` classifies the semantic unit and `entityId` is its stable entity ID.
  Researcher and community profiles use researcher IDs and paper abstracts use work IDs.
  Path summaries use evidence IDs and topic-institution summaries use topic or
  institution IDs.
  `sourceVersion` identifies its source version and `ordinal` identifies a chunk when
  present and must be nonnegative.
  `sourceVersion` cannot contain U+001F.
  `documentId` follows `SemanticDocument.stableId` using these fields and `textHash`.
  `textHash` is `IdHash.textHash` of the NFC-normalized text.
  `textS3Uri` points to the authoritative text.
  `sourcePointers` identifies contributing sources and must be nonempty and distinct.
- `LoadManifest(runId: String, destination: String, artifactUri: String,
  contentHash: String, recordCount: Long, sourcePointers: Vector[String],
  provenance: Provenance)` identifies a produced artifact.
  `runId` identifies its producing run and must match `provenance.runId`.
  `destination` is one of `NEPTUNE`, `DYNAMODB`, `S3_VECTORS` or `S3`.
  `artifactUri` is the artifact's S3 URI and `contentHash` is its SHA-256 digest.
  `recordCount` is nonnegative and `sourcePointers` is nonempty and distinct.

String pointers must be nonblank.
Hashes use `sha256:` followed by 64 lowercase hexadecimal digits.
Text and artifact S3 URIs require a valid DNS-style bucket and nonempty object path.
They cannot contain user info, a port, a query or a fragment.
The path validator checks hop count and coauthor edge ID format without resolving edges.

`PathEvidence.stableId(researcherIds, coauthorEdgeIds, sourceUri, windowStartYear,
windowEndYear, policyVersion, promptVersion)` returns `evidence:` followed by
`IdHash.digest` under `scholarchain/path-evidence/v1`.
Its ordered fields are source URI, start year, end year, policy version or empty,
prompt version or empty, researcher count, ordered researcher IDs, edge count and
ordered coauthor edge IDs.
Numbers are decimal strings and `IdHash.digest` uses the U+001F separator.
The source URI and each supplied version cannot contain U+001F.
`ExportHashFields.valid(value: String): Boolean` checks valid UTF-16 and rejects U+001F.
`PathEvidence.stableId` throws `IllegalArgumentException` for invalid hash fields
before hashing, including malformed UTF-16 in source URI, identifiers or versions.
`Wire.readValidated` reports validation errors for invalid input before hashing.
Semantic document IDs reject malformed UTF-16 in entity ID and source version before
calling the existing chunk ID function.
Valid supplementary Unicode characters remain accepted.

`SemanticDocument.stableId(entityId: String, sourceVersion: String,
documentType: DocumentType, ordinal: Option[Int], textHash: String): String` creates
the document ID and rejects invalid inputs with `IllegalArgumentException`.
The entity ID must have the kind accepted for the document type.
The source version must be nonblank, valid UTF-16 and free of U+001F.
The optional ordinal must be nonnegative and the text hash must follow the format above.
For valid inputs, the function delegates to `StableIds.chunkId`, preserving the v1
formula and existing golden IDs, including supplementary Unicode characters.
`SemanticDocument.validEntity(documentType, entityId)` exposes the kind check.
Validation computes the expected ID through the guarded producer API.

### Parquet mapping

Column names match Scala field names.
The envelope has required UTF8 `BINARY` `recordType` and required `INT32`
`schemaVersion`.
Strings and enum wire values map to required UTF8 `BINARY`, `Int` to required `INT32`,
`Long` to required `INT64`, and `Vector[String]` to a required `LIST` of required
UTF8 `BINARY` elements.
`ordinal` maps to optional `INT32`.
`provenance` is a required struct with required UTF8 `sourceType` enum wire value,
required `sourceRecordIds` list of required UTF8 strings, required UTF8 `runId`, and
optional UTF8 `snapshotId`, `policyVersion` and `promptVersion`.
The nested provenance fields identify the source dataset, source records, optional
snapshot, producing run and policy or prompt version respectively.
At least one of `policyVersion` and `promptVersion` must be nonblank.
