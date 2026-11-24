# Module `rag`

## Purpose

Query plans, retrieval fusion, evidence bundles and claim verification.
The runtime prompts live under `prompts/`.

## Owner and paths

- Owner: rag-engineer (documentation-engineer owns only this file).
- sbt project: `rag`; folder: `modules/rag`.
- Source root: `modules/rag/src/main/scala`.
- Unit-test root: `tests/module-unit/rag/` (never `src/test`).

## Public API

Phase 8 types below are in `scholarchain.rag.semantic` and passed local scope review.
The source API report is in `docs/agent-runs/phase-08/` as
`20261122T100340Z-rag-engineer-P08-T2-api.md`.

`YearWindow(start: Int, end: Int)` is inclusive and rejects inverted bounds.
`SemanticTemplates(maxEntries: Int)` requires a positive cap per input section.
Inputs are validated, duplicate stable IDs rejected and unordered sections sorted by ID.
Known work years must fall in the requested window and free text is NFC-normalized.

- `researcher(researcher: CanonicalResearcher, window: YearWindow,
  works: Vector[WorkRecord], topics: Vector[Topic], institutions: Vector[Institution],
  metrics: Option[ResearcherMetrics]): RenderedDocument` renders a profile.
  Supplied metrics must match the researcher and window.
- `community(size: CommunitySize, works: Vector[WorkRecord], topics: Vector[Topic],
  institutions: Vector[Institution]): RenderedDocument` uses the exported member count.
- `path(path: PathEvidence, supportingEdges: Vector[CoauthorEdge],
  researchers: Vector[CanonicalResearcher]): RenderedDocument` checks each path edge
  against its pair and window, with optional labels belonging to the path.
- `paper(work: WorkRecord, window: YearWindow,
  abstractText: Option[PermittedAbstract]): RenderedDocument` renders a paper.
  `PermittedAbstract(sourcePointer: String, text: String)` requires prior permission
  checking and a pointer matching `work.abstractTextRef`.
- `topicOrInstitution(subject: Either[Topic, Institution], window: YearWindow,
  works: Vector[WorkRecord]): RenderedDocument` renders the primary subject.

`RenderedDocument` exposes `documentType`, `entityId`, `window`, `templateVersion`,
`text` and distinct sorted `sourcePointers`.
`ChunkPolicy(maxCodePoints: Int, maxChunks: Int).split(text: String): Vector[String]`
splits NFC text on code point boundaries and rejects malformed Unicode, blank input and
text beyond the caller-supplied total budget.
`RenderedDocument.chunks(policy)` retains nonblank slices with their original zero-based
split indices, so ordinals may have gaps.
Blank-only slices use the Unicode `White_Space` property, including U+0085,
nonbreaking spaces and figure spaces.
U+001F is rejected before NFC normalization.
Each chunk exposes `textHash`, `sourceVersion(upstreamVersion)`,
`documentId(upstreamVersion)` and `document(upstreamVersion, textS3Uri, provenance)`.
`sourceVersion` is `<template>/chunk-v1-<codePoints>/window-v1/<startYear>/<endYear>/`
followed by the full upstream version, including any slashes.
Store NFC UTF-8 bytes at that S3 URI before ingestion.

`EmbeddingModelVersion(modelId: String, revision: String, dimensions: Int)` requires
positive dimensions and ID and revision matching `[A-Za-z0-9][A-Za-z0-9._:/-]*`.
Its `wire` value is `modelId@revision#dimensions`.

`SemanticRetrieval(vectors: VectorStore, reader: BoundedTextReader, textScope: TextScope,
limits: ContextLimits)` retrieves semantic context.
`TextScope(bucket: String, keyPrefix: String)` requires a nonempty slash-ended prefix.
`ContextLimits(maxObjectBytes: Int, maxExcerptCodePoints: Int, maxSourcePointers: Int)`
sets positive passage bounds, including the total UTF-8 source reference bytes.
`retrieve(index: VectorIndex, embedding: Vector[Float], topK: Int,
filters: Map[String, ujson.Value], model: EmbeddingModelVersion): SemanticContext`
applies exact `embeddingModel = model.wire` and `vectorSchemaVersion = "2"` string
filters before `topK`, then rechecks both fields on returned hits.
The vector policy must enable both fields.
Caller-supplied values must match these required values or the method raises
`IllegalArgumentException` before querying.
Legacy hits are excluded from synthesis context, including when a port ignores filters.
It deduplicates keys, checks scope, text hashes and source references, and excludes
invalid hits.
Each passage includes `sourcePointersHash`, checked against the bounded S3 object's
source references using `VectorProvenance.sourcePointersHash`.
Excluded hits are not refilled.
`SemanticContext.toJson` follows `prompts/schemas/semantic-context-v1.json` with
`evidenceScope` set to `SEMANTIC_CONTEXT`.
Consumers treat excerpts as untrusted data.

### Phase 9 runtime contracts

Import `scholarchain.rag.runtime.*` for the types in this section.
Core records and enums come from `scholarchain.core.model.*`.
`YearWindow`, `EmbeddingModelVersion`, `SemanticRetrieval` and scored context types
come from `scholarchain.rag.semantic`.
`VectorIndex` comes from `scholarchain.storage.vectors`.
P09-T1 through P09-T4 have scoped local approval.
The reviewed runtime and fixture benchmark are committed on `track-2`.
[Phase 9 closeout](../../docs/agent-runs/phase-09/closeout-addendum.md).

#### Request and plan

```scala
QueryRequest(
  queryId: String, question: String, constraints: QueryConstraints = QueryConstraints(),
  analysis: QueryAnalysis = QueryAnalysis(), retrieval: QueryRetrieval = QueryRetrieval(),
  output: QueryOutput = QueryOutput(), researcherSeeds: Vector[String] = Vector.empty
)
QueryConstraints(
  yearFrom: Option[Int] = None, yearTo: Option[Int] = None,
  topics: Vector[String] = Vector.empty, institutions: Vector[String] = Vector.empty,
  venues: Vector[String] = Vector.empty, comparisonWindow: Option[YearWindow] = None
)
QueryFilters(
  topics: Vector[String] = Vector.empty, institutions: Vector[String] = Vector.empty,
  venues: Vector[String] = Vector.empty
)
QueryAnalysis(
  rankingMetric: Option[CollaborationMetric] = None, includeTeamSize: Boolean = false,
  includeBridgeMetrics: Boolean = false, includeCommunities: Boolean = false,
  includePaths: Boolean = false
)
QueryRetrieval(graphLimit: Int = 100, vectorLimit: Int = 30, maxPathDepth: Int = 6)
QueryOutput(
  includeEvidence: Boolean = true, includeScores: Boolean = true,
  includeUncertainty: Boolean = true
)
PlannedQuery(
  plan: QueryPlan, researcherSeeds: Vector[String], constraints: QueryConstraints,
  retrieval: QueryRetrieval, output: QueryOutput,
  primaryCohortOperations: Set[QueryOperation] = Set.empty,
  requestedRankCount: Option[Int] = None
)
new QueryPlanner(currentYear: Int)
def plan(request: QueryRequest, provenance: Provenance): Either[QueryIssue, PlannedQuery]
```

Use `scholarchain.core.ids.StableIds.queryId(requestKey: String)` for a request ID.
`QueryConstraints.filters: QueryFilters` provides the three attribute selectors.
`QueryIssue` cases take `message: String` and are `InvalidRequest`, `Unsupported`,
`InvalidData` and `Unavailable`.
The planner emits core `QueryPlan` operations from the enum allowlist.
It holds unresolved names in `PlannedQuery.researcherSeeds` until identity resolution.
`requestedRankCount` holds an explicit count or one inferred from singular wording.
`QueryRetrieval.graphLimit` caps the read and can remain larger for singular wording.
The plan carries one constraints and researcher-seed scope for all operations.
Each additional structured ranking uses the request-wide scope.
Rankings that require different scopes return `QueryIssue.Unsupported`.
[P09-B2 repair](../../docs/agent-runs/phase-09/closeout-addendum.md#p09-b2).
The question cap is 2,048 UTF-16 code units.
The caps for seeds and labels per filter are eight each.
Graph rows, vector hits and path depth have ceilings of 1,000, 100 and eight.

#### Identity, metrics and community readers

```scala
GraphScope(runId: String, metricVersion: String, window: YearWindow)
IdentityCandidate(
  researcher: CanonicalResearcher, acceptedAliases: Vector[String] = Vector.empty,
  coauthorHints: Vector[String] = Vector.empty, confidence: Option[Double] = None
)
IdentityMatches(candidates: Vector[IdentityCandidate], complete: Boolean)
trait IdentityReader:
  def find(lookup: IdentityLookup, limit: Int): Either[QueryIssue, IdentityMatches]
SeedIdentity(
  seed: String, lookup: IdentityLookup, status: IdentityStatus,
  candidates: Vector[IdentityCandidate]
)
IdentityResolution(seeds: Vector[SeedIdentity])
new ResearcherResolver(reader: IdentityReader, maxCandidates: Int = 10)
def resolve(seeds: Vector[String]): Either[QueryIssue, IdentityResolution]

MetricSelection(
  scope: GraphScope, filters: QueryFilters = QueryFilters(),
  researcherIds: Vector[String] = Vector.empty,
  rankingMetric: Option[CollaborationMetric] = None, limit: Int = 100
)
enum MetricRows:
  case Complete(records: Vector[ResearcherMetrics])
  case TopRanked(records: Vector[ResearcherMetrics], unscoredCount: Option[Long])
trait MetricReader:
  def read(selection: MetricSelection): Either[QueryIssue, MetricRows]
MetricsResult(
  selection: MetricSelection, records: Vector[ResearcherMetrics],
  missingResearcherIds: Vector[String], missingRankingValues: Vector[String],
  unscoredCount: Option[Long]
)
new CollaborationMetrics(reader: MetricReader)
def retrieve(selection: MetricSelection): Either[QueryIssue, MetricsResult]

CommunitySelection(
  scope: GraphScope, filters: QueryFilters = QueryFilters(),
  researcherIds: Vector[String] = Vector.empty,
  communityIds: Vector[String] = Vector.empty,
  limit: Int = 100
)
CommunityRecords(
  memberships: Vector[CommunityMembership], sizes: Vector[CommunitySize],
  crossEdges: Vector[CrossCommunityEdge], bridgeMetrics: Vector[ResearcherMetrics]
)
trait CommunityReader:
  def read(selection: CommunitySelection): Either[QueryIssue, CommunityRecords]
CommunityResult(
  selection: CommunitySelection, records: CommunityRecords,
  neighborCommunityIds: Vector[String]
)
new CommunityAnalyst(reader: CommunityReader)
def retrieve(selection: CommunitySelection): Either[QueryIssue, CommunityResult]
```

`IdentityLookup` cases `CanonicalId`, `Orcid`, `OpenAlexAuthorId` and `DblpPersonKey`
take `value: String`.
`ExactName` takes `normalized: String`.
`IdentityStatus` is `Resolved`, `Ambiguous`, `Missing` or `Incomplete`.
`IdentityResolution.resolvedIds: Option[Vector[String]]` requires every seed resolved.
`IdentityMatches.complete` indicates that the reader examined all exact matches.
Metric and community readers apply all filters in the exact graph view.
Select `QueryIssue.Unsupported` when the backing store cannot serve those constraints.
`MetricReader.MaxCompleteRows` is 1,000.
`TopRanked` returns up to the requested limit, by persisted score descending and
canonical researcher ID ascending, with an optional unscored count.
`CommunityReader` applies its row cap per collection.
`MetricsResult.scope` and `CommunityResult.scope` expose the selected `GraphScope`.

#### Path and semantic readers

```scala
PathSelection(
  scope: GraphScope, fromId: String, toId: Option[String], maxDepth: Int,
  limit: Int, timeoutMillis: Int, filters: QueryFilters = QueryFilters()
)
PathPublication(work: WorkRecord, sourceUri: String)
CoauthorHop(
  fromId: String, toId: String, relationshipId: String,
  relationshipProvenance: Provenance,
  edge: CoauthorEdge, publications: Vector[PathPublication]
)
CollaborationPath(researcherIds: Vector[String], hops: Vector[CoauthorHop])
trait PathReader:
  def read(selection: PathSelection): Either[QueryIssue, Vector[CollaborationPath]]
new PathFinder(reader: PathReader)
def retrieve(selection: PathSelection): Either[QueryIssue, PathsResult]
PathEdgeSupport(
  edge: CoauthorEdge, publications: Vector[PathPublication], relationship: GraphEdge
)
trait PathSupportReader:
  def read(
    scope: GraphScope, edgeIds: Vector[String], timeoutMillis: Int
  ): Either[QueryIssue, Vector[PathEdgeSupport]]
new NeptunePathReader(client: NeptunedataClient, support: PathSupportReader)
new VerifiedGraphPathSupportReader(
  manifest: LoadManifest, artifact: VerifiedArtifact, maxArtifactRecords: Int
)

SemanticSelection(
  index: VectorIndex, embedding: Vector[Float], model: EmbeddingModelVersion, limit: Int,
  window: Option[YearWindow] = None, filters: Map[String, String] = Map.empty
)
type SemanticContextResult = ScoredSemanticContext
new SemanticContextAgent(retrieval: SemanticRetrieval)
def retrieve(selection: SemanticSelection): Either[QueryIssue, SemanticContextResult]
trait WorkflowSemantic:
  def retrieve(
    plan: PlannedQuery, windows: Vector[YearWindow], researcherIds: Vector[String],
    metrics: Vector[MetricsResult], paths: Vector[PathsResult],
    communities: Vector[CommunityResult]
  ): Either[QueryIssue, Vector[SemanticContextResult]]
trait SemanticFilterLookup:
  def resolve(filters: QueryFilters): Either[QueryIssue, Map[String, String]]
new IndexedWorkflowSemantic(
  stage: SemanticContextAgent, embedder: Embedder, model: EmbeddingModelVersion,
  indexes: Set[VectorIndex],
  filterLookup: SemanticFilterLookup = SemanticFilterLookup.unfilteredOnly
)
```

`PathsResult` exposes `selection: PathSelection`, `paths: Vector[CollaborationPath]`,
`scope: GraphScope`, `noMatchWithinBound: Boolean` and `resultLimitReached: Boolean`.
Use `PathFinder.retrieve` to build this result.
`toId = None` requests direct collaborators, and a distinct target requests shortest ties.
Successful empty results cover the requested view and depth.
A full page may have additional ties.
`PathFinder.MaxTimeoutMillis` is 5,000 and `MaxPublicationsPerHop` is 100.
Each hop carries exact edge data and up to 100 representative works ordered by ID.
The Neptune reader uses fixed templates and returns `Unsupported` for attribute filters.
`NeptunedataClient` is in `software.amazon.awssdk.services.neptunedata`.
`VerifiedArtifact` is in `scholarchain.storage.neptune`.

`Embedder` is in `scholarchain.storage.embeddings`.
`SemanticRetrieval.retrieveScored` takes the arguments of the Phase 8 raw
`SemanticRetrieval.retrieve` API and returns `ScoredSemanticContext` with
`index: String`, `embeddingModel: String`,
`passages: Vector[ScoredSemanticPassage]` and `excludedHitCount: Int`.
Each scored passage exposes `passage: SemanticPassage` and `distance: Option[Float]`.
Use the retrieval methods with bounded vector and text fixtures to produce these results.
[Storage public API](../storage/MODULE.md#public-api).
Descriptive context can support an explicitly cited reference to a document.
Exact graph claims require deterministic evidence from the approved graph view.

#### Typed evidence and claims

```scala
EvidenceLimits(maxItems: Int, maxBytes: Int, maxMillis: Int)
EvidenceInputs(
  identity: Option[IdentityResolution] = None,
  metrics: Vector[MetricsResult] = Vector.empty,
  communities: Vector[CommunityResult] = Vector.empty,
  paths: Vector[PathsResult] = Vector.empty,
  semantic: Vector[SemanticContextResult] = Vector.empty
)
new EvidenceBuilder(
  limits: EvidenceLimits, nanoTime: () => Long = () => System.nanoTime()
)
def build(
  queryId: String, provenance: Provenance, inputs: EvidenceInputs
): Either[QueryIssue, RuntimeEvidenceBundle]
DeterministicEvidence(itemId: String, fact: DeterministicFact)
DescriptiveEvidence(
  itemId: String, index: String, embeddingModel: String, passage: ScoredSemanticPassage,
  observations: Vector[SemanticObservation] = Vector.empty
)
SemanticObservation(
  selectionOrdinal: Int, index: String, embeddingModel: String, vectorKey: String,
  distance: Option[Float]
)
IdentityFact(
  researcher: CanonicalResearcher, confidence: Option[Double],
  acceptedAliases: Vector[String], coauthorHints: Vector[String]
)
MetricFact(record: ResearcherMetrics, sourceUri: String)
PathFact(
  scope: GraphScope, researcherIds: Vector[String], hopEvidenceIds: Vector[String],
  shortestWithinDepth: Option[Int]
)
HopFact(
  scope: GraphScope, fromId: String, toId: String, relationshipId: String,
  edge: CoauthorEdge, publicationEvidenceIds: Vector[String]
)
PublicationFact(
  workId: String, title: String, year: Int, sourceUri: String, provenance: Provenance
)
ClaimProposal(
  field: ClaimField, subjects: Vector[String], scope: Option[GraphScope], value: String,
  evidenceIds: Vector[String]
)
VerificationResult(
  statuses: Vector[VerificationStatus], claims: Vector[AnswerClaim],
  supported: Vector[ClaimProposal]
)
object ClaimVerificationAgent:
  def verify(
    bundle: RuntimeEvidenceBundle, proposals: Vector[ClaimProposal]
  ): VerificationResult
```

`RuntimeEvidenceBundle` exposes `bundle: EvidenceBundle`, `truncated: Boolean`,
`deterministic: Vector[DeterministicEvidence]`,
`descriptive: Vector[DescriptiveEvidence]`,
`deterministicById: Map[String, DeterministicFact]`,
`descriptiveById: Map[String, DescriptiveEvidence]` and `toJson: String`.
The core `bundle.items: Vector[EvidenceItem]` provides citation IDs and provenance.
Each item exposes `evidenceId`, `evidenceType`, `subjectIds`, `sourceUri`, `provenance`,
`workId`, `chunkId`, `graphPath`, `score` and `text`.
Build bundles through `EvidenceBuilder`.
`DeterministicFact` cases wrap `IdentityFact`, `MetricFact`, `CommunityMembership`,
core `CommunitySize`, `CrossCommunityEdge`, `PathFact`, `HopFact` and `PublicationFact`
as `Identity`, `Metric`, `Membership`, `CommunitySize`, `CrossCommunity`, `Path`, `Hop`
and `Publication`, respectively.
Path items cite retained hops, and each hop cites its retained publications.
Clipped excerpts without meaningful content are excluded before assembly.
The selection ordinal associates each vector score with its retrieval selection.

`ClaimField` cases are `ResearcherName`, `PublicationTitle`, `PublicationYear`,
`Metric(value: CollaborationMetric)`, `MaximumTeamWork`, `Component`,
`CommunityMembership`, `CommunitySize`, `CrossCommunity`, `Path`, `HopJointPublications`,
`HopFirstYear`, `HopLastYear` and `SemanticReference`.
Use `ClaimField.fromWire(value: String): Option[ClaimField]` to parse `wire: String`.
A `PATH` proposal carries ordered researcher IDs in `subjects`, a graph `scope`,
and the hop count as a decimal `value`.
For `SEMANTIC_REFERENCE`, `subjects` contains the entity ID and document ID in order,
`scope` is `None`, `value` is the document type, and `evidenceIds` holds the text item ID.
`VerificationResult.status: VerificationStatus` is the aggregate of the per-claim
`statuses` and uses `Verified`, `PartiallySupported`, `Unsupported` or `Conflicting`.

#### Model, workflow and audit

```scala
ModelInput(instructions: String, data: String, maxTokens: Int)
ModelReply(
  text: String, inputTokens: Option[Int] = None, outputTokens: Option[Int] = None
)
trait AnswerModel:
  def version: String
  def complete(input: ModelInput): Either[QueryIssue, ModelReply]
object SynthesisAssets:
  def load(promptRoot: java.nio.file.Path): Either[QueryIssue, SynthesisAssets]
  def loadPackaged(classLoader: ClassLoader): Either[QueryIssue, SynthesisAssets]
SynthesisLimits(
  maxAttempts: Int = 2, maxInputBytes: Int = 24576, maxOutputBytes: Int = 32768,
  maxContextTokens: Int = 32768, maxOutputTokens: Int = 2048, maxClaims: Int = 16
)
SynthesisResult(
  proposals: Vector[ClaimProposal], status: SynthesisStatus, attempts: Int,
  inputTokens: Option[Int], outputTokens: Option[Int], contextTruncated: Boolean
)
new AnswerSynthesisAgent(
  model: AnswerModel, assets: SynthesisAssets, limits: SynthesisLimits = SynthesisLimits()
)
def synthesize(question: String, evidence: RuntimeEvidenceBundle): SynthesisResult

ApprovedGraphViews(default: GraphScope, additional: Vector[GraphScope] = Vector.empty)
new QueryWorkflow(
  planner: QueryPlanner, resolver: ResearcherResolver, metrics: CollaborationMetrics,
  paths: PathFinder, communities: CommunityAnalyst, semantic: Option[WorkflowSemantic],
  evidenceBuilder: EvidenceBuilder, synthesis: AnswerSynthesisAgent,
  auditWriter: QueryAuditWriter, graphViews: ApprovedGraphViews,
  pathTimeoutMillis: Int = 1000, nanoTime: () => Long = () => System.nanoTime()
)
def run(request: QueryRequest, provenance: Provenance): Either[QueryIssue, QueryOutcome]
QueryOutcome(
  response: AnswerResponse, identity: Option[IdentityResolution],
  evidence: Option[RuntimeEvidenceBundle], audit: QueryAudit
)
trait QueryAuditWriter:
  def persist(record: QueryAudit): Either[QueryIssue, Unit]
QueryAudit(
  schemaVersion: Int, plan: QueryPlan, resolvedResearcherIds: Vector[String],
  pathEndpoints: Vector[QueryPathEndpoints], bundleId: Option[String],
  evidenceIds: Vector[String], citedEvidenceIds: Vector[String],
  metricVersions: Vector[String], graphRunId: Option[String],
  embeddingModelVersions: Vector[String], promptVersion: String,
  synthesisSchemaVersion: String, modelVersion: Option[String], modelAttempts: Int,
  inputTokens: Option[Int], outputTokens: Option[Int], latencyMillis: Long,
  stages: Vector[StageObservation], verification: VerificationStatus,
  claimStatuses: Vector[VerificationStatus], abstention: Option[AbstentionReason],
  answerHash: String
)
QueryPathEndpoints(fromId: String, toId: Option[String], rankedPair: Boolean)
StageObservation(
  stage: QueryStage, status: StageStatus, latencyMillis: Long, resultCount: Int
)
```

`SynthesisAssets.load` takes the repository `prompts` directory for local fixtures.
Its `PromptVersion` and `SchemaVersion` constants are `answer-synthesis-v1` and
`answer-claims-v1`.
`AnswerSynthesisAgent` exposes `modelVersion`, `promptVersion` and `schemaVersion`.
`SynthesisStatus` is `Proposed`, `InputLimit`, `MalformedOutput` or `ModelUnavailable`.
`ModelInput.data` is JSON with `question`, `authoritativeClaims`, `descriptiveSources`
and `maxClaims`.
`authoritativeClaims` entries are structured claim proposals.
`descriptiveSources` entries carry a `claim` and optional `untrustedExcerpt`.
`ModelInput.instructions` carries the prompt and schema.
A fake model can return structured JSON using the
[canonical claim schema](../../prompts/schemas/answer-claims-v1.json).
`ApprovedGraphViews` lists distinct windows for a single run and metric version.
`QueryOutcome.response` is the core `AnswerResponse` with `answer`, `claims`,
`evidenceIds`, `abstained`, `uncertainty`, `queryId` and `provenance`.
Each core `AnswerClaim` exposes `claimId`, `text`, `evidenceIds`,
`verificationStatus`, `uncertainty` and `provenance`.
`QueryStage` is `Planning`, `Identity`, `Metrics`, `Paths`, `Communities`, `Semantic`,
`Evidence`, `Synthesis` or `Verification`.
`StageStatus` is `Completed`, `Empty`, `Abstained`, `Skipped`, `InvalidRequest`,
`Unsupported`, `InvalidData` or `Unavailable`.
`AbstentionReason` is `IdentityUnresolved`, `ScopeUnavailable`,
`RequiredEvidenceMissing` or `SynthesisUnavailable`.
`DynamoQueryAuditWriter(store: DynamoStore)` also exposes
`read(queryId: String): Either[QueryIssue, Option[QueryAudit]]`.

## Done

- Phase 8 rendering, chunking and local semantic retrieval are implemented.
- The P08-T2 and P08-T3 local scopes have adversarial APPROVE.
  A later sourced check passed 518 tests with two parked tests ignored.
- P09-T2 retrieval and evidence, T3 synthesis, verification and audit, and T4's
  independent benchmark have scoped local approval.
- P09-T1 now has scoped local approval after the P09-B2 mixed ranking scope repair.
  [Phase 9 closeout](../../docs/agent-runs/phase-09/closeout-addendum.md).
- Phase 10 packages the canonical synthesis prompt, claim schema and context schema.
  [Classpath verification][packaging].

## Not done

- Phase 10 production query and worker composition and the scoped graph browser.
- Live Neptune, Bedrock and S3 Vectors verification with approved runtime data.
- The final graded benchmark question set and evaluation on the integrated data.
  [Remaining prerequisites][remaining].

## Known issues

Post-retrieval validation can return fewer matches than requested.

## Dependencies

- Projects: `core`, `storage`.

Allowed by the boundary table in `AGENTS.md`; no module depends on `services`.

[packaging]:
  ../../docs/agent-runs/phase-10/query-jobs-and-assets.md#p10-t4-prompt-asset-packaging
[remaining]: ../../docs/agent-runs/phase-09/closeout-addendum.md#remaining-prerequisites
