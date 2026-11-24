# Module `storage`

## Purpose

Loaders and adapters for S3, Neptune, DynamoDB, S3 Vectors and optional OpenSearch.

## Owner and paths

- Owner: storage-engineer (documentation-engineer owns only this file).
- sbt project: `storage`; folder: `modules/storage`.
- Source root: `modules/storage/src/main/scala`.
- Unit-test root: `tests/module-unit/storage/` (never `src/test`).

## Public API

The unparked local implementation passed adversarial review.
The API sources are the P07-T4, P07-T5 and P07-T6 storage-engineer attachments in
`docs/agent-runs/phase-07/`.

### Ordinary S3 and Neptune

`scholarchain.storage.s3` exposes `Zone`, `ObjectPath`, `ObjectInput`, `StoredObject`,
`ObjectStore`, `WriteOutcome`, `ImmutableObjects` and `S3ObjectStore`.
`ObjectPath` joins zone, run ID, version and name into a key.
`ImmutableObjects.write` hashes bytes, writes conditionally and compares existing
bytes, hash and source references on replay.
`writeRunManifest` validates the core manifest and binds it to the path's run ID.
`S3ObjectStore` uses an injected S3 client for if-absent writes and metadata.
It has no retry policy or verification against current service limits.
`ObjectPath(bucket, zone, runId, version, name)` rejects malformed UTF-16 and U+001F
in key segments.
`ObjectInput(bytes, sourceReferences)` requires nonempty, distinct source references.
`StoredObject(bytes: Vector[Byte], hash: String, sourceReferences: Vector[String])`
is the object port record.
`ObjectStore.get(bucket: String, key: String): Option[StoredObject]` reads it.
`ObjectStore.putIfAbsent(bucket: String, key: String, value: StoredObject): Boolean`
conditionally writes it.
`ImmutableObjects.write(path, input)` returns `Created` or `Unchanged` and rejects a
conflicting existing object.
`writeRunManifest(path, manifest, sourceReferences)` writes distinct sorted input
snapshot IDs and run IDs and sorted parameter keys.
`S3ObjectStore.get` validates returned content hash and source metadata and raises
`ObjectIntegrityException` on integrity failure.
Source metadata decoding rejects malformed UTF-8 and malformed UTF-16 source strings.

`scholarchain.storage.neptune` exposes `ReadQueries`, `GraphBatch`, `BulkRelationship`,
`LoaderConfig` and `NeptuneAdapter`.
`ReadQueries.researcher` binds a validated researcher ID as a query parameter.
`GraphBatch` validates core graph records, endpoint presence and coauthor support,
including the selected window and representative work IDs.
`GraphBatch(nodes, edges, coauthors, works)` requires validated work records and
AUTHORED graph relationships for both coauthor endpoints and representative works.
`COAUTHORED_WITH` graph edges trigger the evidence checks.
The `coauthors` collection supplies auxiliary `CoauthorEdge` support for those edges.
Its constructor takes `nodes: Vector[GraphNode]`, `edges: Vector[GraphEdge]`,
`coauthors: Vector[CoauthorEdge]` and `works: Vector[WorkRecord]`.
Construction performs validation and raises `IllegalArgumentException` on violations.
Each representative work needs a year in the selected window and in the recorded
first-to-last collaboration interval.
Complete evidence must include both endpoint years.
For partial evidence, each missing distinct endpoint year requires an unsampled work.
`LoaderConfig(roleArn: String, region: String)` supplies the load role and region.
`NeptuneAdapter` uses an injected Neptune data client.
`LoadCoordinator(adapter, verifier, ledger).submit(manifest, expected, config)` checks
the verified artifact URI, hash, record count and decoded graph before claiming a load.
`ArtifactVerifier.verify(manifest): VerifiedArtifact` must bind decoded graph records to
immutable S3 bytes, returning `VerifiedArtifact(uri, contentHash, recordCount, graph)`.
`SubmissionLedger.claim(manifest): Claim` returns `Acquired`, `InProgress`, `Submitted`,
`Unknown` or `Conflict`.
`submitted(manifest: LoadManifest, response: Map[String, String]): Unit` and
`unknown(manifest: LoadManifest): Unit` record outcomes.
`submit` returns `Submitted`, `InProgress`, `AlreadySubmitted`, `Unknown` or `Conflict`.
`DynamoSubmissionLedger(store: DynamoStore)` implements the ledger in `06e6ee4`.
Its six focused tests passed offline.
The production S3 verifier and cluster-scoped loader wiring remain open under P07-B5.
A response without a nonblank valid `loadId` is recorded as unknown.
The durable ledger's unknown claim prevents automatic replay.
AWS service limits and loader documentation are summarized in
`docs/agent-runs/phase-07/aws-service-limits.md`.
The G4 local CSV encoder and its hand-checked fixture passed independent review in
`docs/agent-runs/phase-08/review-g1-g4-report.md`.

### DynamoDB

`scholarchain.storage.dynamodb.DynamoPort` exposes `get`, `putIfAbsent` and
`putIfRevision`.
`AwsDynamoPort` takes an injected DynamoDB client and physical table names.
It stores `pk` and `sk` strings, `payload` string, `revision` number and optional
numeric `expiresAt`, with strongly consistent reads.
The SDK client owns retries, timeouts, credentials and lifecycle.

`TableKey` supports run entries, source and policy links, per-query sessions, evidence
bundles by query and bundle, and artifacts by ID and version.
Its constructors are `runLedger(runId, entryId)`, `entityLink(sourceId, policyVersion)`,
`querySession(queryId, entryId)`, `evidenceBundle(queryId, bundleId)` and
`artifact(artifactId, version)`.
`StoredItem(key: TableKey, payload: String, revision: Long, expiresAt: Option[Long])`
is the port record.
`DynamoPort.get(key): Option[StoredItem]`, `putIfAbsent(item): Boolean` and
`putIfRevision(item, expected: Long): Boolean` expose conditional storage.
`DynamoStore.create` conditionally creates revision one and reports `Written`,
`Replayed` for identical stored fields, or `Conflict`.
Its signature is `create(item: StoredItem): WriteResult`.
`replace` compares the expected prior revision and distinguishes exact retries from
conflicts.
Its signature is `replace(item: StoredItem, expectedRevision: Long): WriteResult`.
Only query sessions may have an epoch-seconds expiry.
The caller validates serialized records and provenance.
Embedding attempt records identify run, vector and attempt, and include text hash,
model version, status, optional failure and source pointers.
`claimEmbedding` binds a vector key to text hash and model version across runs.
Callers consult outcomes before treating a claimed vector as complete and must retry
failure-recording errors.
`EmbeddingAttempt(runId, vectorKey, textHash, modelVersion, attempt, status, failure,
sourcePointers)` uses `SUCCEEDED`, `FAILED` or `UNKNOWN` status.
It also has `portAttempts: Int = 0` and `storedVectorKey: String = ""`.
Failed and unknown attempts require nonblank failure detail.
`recordEmbeddingAttempt(entry): WriteResult` requires a matching immutable claim.
`embeddingAttempt(runId, vectorKey, attempt): Option[EmbeddingAttempt]` validates the
row and claim, raising `IllegalStateException` for corruption.
`markEmbeddingPublished(runId, vectorKey, attempt): WriteResult` accepts a recorded
successful attempt after write verification.
`publishedEmbedding(vectorKey): Option[EmbeddingAttempt]` validates the publication,
successful attempt and current claim.
Generic create and replace reject the reserved embedding keys.
`DynamoPort.get` implementations must provide strongly consistent reads.

### S3 Vectors

`VectorIndex` identifies the five specified v1 indexes and their document types.
Its cases are `Researcher`, `Community`, `Paper`, `Path` and `TopicInstitution`.
`VectorPolicy(batchSize, metadataBytes, dimension, maxAttempts, maxTopK,
maxRequestBytes, filterFields)` takes positive caller-supplied limits and filter fields.
The request budget measures logical vector-array UTF-8 JSON, excluding the SDK envelope.
`VectorInput` contains a validated semantic document, model version, float vector and
additional compact string metadata.
`VectorKey.derive(documentId, textHash, modelVersion, textS3Uri)` is the legacy key.
`VectorKey.deriveCurrent(documentId, textHash, modelVersion, textS3Uri,
windowStartYear, windowEndYear)` is the window-aware key used for new writes.
Both use SHA-256 over length-prefixed UTF-8 fields.
Metadata includes document ID, document type, entity ID, window, text URI, hash, model,
run, source and available policy or prompt version.
`VectorMetadata` validates ID kinds, source, hash, model, provenance version, ordered
integer years, S3 URI and the rederived key, and rejects unknown metadata fields.
Current writes include `vectorSchemaVersion = "2"`, `sourcePointersHash` and the
entity's identity selector, even when that selector is not enabled for filtering.
Generic query validation accepts schema-less Phase 7 hits with the legacy key.
An unversioned hit containing a source-pointer hash is rejected.
Version 2 hits require the source-pointer hash and matching current key.
When present, researcher, community, work, topic or institution identity selectors
must match the corresponding entity ID.
Query matches require a finite distance.

`VectorStore(port, bucket, policy).write(index, inputs: Vector[VectorInput])` validates
inputs and sorts unique keys.
It packs batches by count and logical UTF-8 JSON array size, including delimiters and
commas, and rejects individually oversized vectors while continuing with other items.
Explicitly classified transient failures are retried up to the configured limit.
`VectorStore.query(index, vector, topK, filters)` checks dimensions, finite floats,
caller-capped `topK` and typed filters.
Filters use numeric year values or string equality values for supported fields.
String equality filters on `embeddingModel` and `vectorSchemaVersion` are accepted
when each is enabled in `VectorPolicy.filterFields`.
Years must be finite in-range integers, source and document type must match core enums
and the selected index, and selector values must match the corresponding ID kind.
`VectorPort` provides bucket, index, write and query operations.
Its `createBucket(name: String): Unit` creates a bucket.
Its `createIndex(bucket: String, index: VectorIndex, dimension: Int, distance: String)`
returns `Unit`.
Its `put(bucket, index, vectors: Vector[StoredVector]): Unit` submits a batch.
Its `query(bucket, index, vector, topK, filters): VectorQueryResult` returns hits.
`VectorInput(document, modelVersion, values: Vector[Float], attributes)` exposes `key`.
`StoredVector(key, values, metadata)` carries typed `ujson.Value` metadata.
`VectorRejection(key: Option[String], reason: String, attempts: Int)` describes failures.
`AwsVectorPort` uses an injected S3 Vectors SDK client.
The content-derived key does not detect changed vector values or metadata across calls.
`VectorWriteResult(written, rejected, unknown)` distinguishes local rejection from a
failed port call whose write outcome is unknown, including exhausted transient retries.
It also carries per-key `attempts: Map[String, Int]`.
Unknown entries include key and attempt count for recovery.
`RejectedVectorWrite` denotes a definitive failed submission; the SDK adapter maps
`NotFoundException` to it and the affected keys are rejected with attempt counts.
Other uncertain failures, including transient retry exhaustion, remain unknown.
`VectorQueryResult(matches, rejected)` isolates malformed hits from valid results.
Both the SDK port and `VectorStore` reject malformed query hits individually.
The SDK port also isolates individual null hits.
Write and read share provenance content validation, including policy and prompt versions.
The SDK adapter parses year decimals exactly as integers before JSON conversion.
Replay sends the vector again and an interrupted retry may leave a write unacknowledged.
The Phase 8 ingestion worker adds conditional work state; unknown outcomes remain
quarantined until reconciliation exists.

### Phase 8 embedding ingestion

The local scope passed adversarial review.
Its source is `20261122T100252Z-storage-engineer-P08-T3-api.md` in phase 08 records.
`scholarchain.storage.embeddings.Embedder` exposes `modelVersion: String` and
`embed(normalizedText: String): Vector[Float]`, receiving NFC-normalized text.
The caller supplies a model and revision version string.
The Phase 8 worker requires `modelId@revision#dimensions` using the RAG model token
rules, with positive decimal dimensions equal to `VectorStore.dimension` before claims.
The generic vector store continues to accept its existing model version values.
`BoundedTextReader.get(bucket, key, maxBytes): Option[StoredObject]` is the bounded
read seam for ingestion and retrieval.
`S3BoundedTextReader(client)` reads at most the byte bound plus one and validates the
stored hash and source metadata.
It aborts the SDK response when the read does not reach EOF within that bound.

`EmbeddingBatch(objects, reader, ledger, vectors, embedder, allowedBuckets, limits)`
uses positive caller-provided `BatchLimits(maxJobs, maxTextBytes, maxAttempts)`.
The constructor types are `ObjectStore`, `BoundedTextReader`, `DynamoStore`,
`VectorStore`, `Embedder`, `Set[String]` and `BatchLimits`, respectively.
`EmbeddingJob(document: SemanticDocument, attributes: Map[String, String])` supplies a
job and `EmbeddingManifest(runId: String, jobs: Vector[EmbeddingJob])` requires each
document run ID to match the manifest.
`run(manifest: EmbeddingManifest): Vector[JobResult]` returns ordered
`JobResult(key: Option[String], status: JobStatus, detail: String)` values with status
`Published`, `Skipped`, `Failed`, `Unknown`, `InProgress` or `Conflict`.
Malformed job, document, model or key preflight failures return `Failed` before ledger
mutation, embedding or vector writes.
`VectorStore.validateSelectors(index, document, attributes): Unit` checks selectors
against the configured write policy before reservation.
`runLoadManifest(manifest: LoadManifest, maxManifestBytes: Int): Vector[JobResult]`
reads bounded UTF-8 NDJSON of v1
`SemanticDocument` envelopes from S3.
It validates destination, artifact hash, sources, count and run IDs before work.
`storeText(document: SemanticDocument, path: ObjectPath, text: String): WriteOutcome`
writes NFC source bytes to the document pointer.

The batch groups work by index and uses the caller-bounded vector writer.
It reserves `(work identity, embedding-work-v1)` in the DynamoDB artifact table.
`EmbeddingBatch.workIdentity(document, model)` includes vector bucket and index,
document type, entity, window, ordinal, text hash and model version.
Source version and text pointer do not change this work identity.
The vector key remains pointer-bound, and a skip returns the originally published key.
Failed work may retry up to the configured limit through a new revision.
Recorded terminal results recover if the work-state update was interrupted.
For definitive failures with zero port attempts, interrupted receipt recording retries
the same immutable receipt at most three times and restores the interruption flag.
The owner reports cleanup continues across jobs after a second interruption, preserving
the primary exception and exposing exhausted recovery as a suppressed exception.
An unrecorded reservation stays in progress on replay.
The final [review](../../docs/agent-runs/phase-08/review-g3-reopened-03-report.md)
approved the local recovery, including preservation of the original interruption.
In-progress or unknown reservations are quarantined for future reconciliation.
If a transient submission is followed by a definitive rejection, the outcome stays
`Unknown` because the earlier attempt may have written.
P08-B3 parks real-service reconciliation and has a tagged pending test.
A ledger error after a possible vector write returns `Unknown`.
`VectorStore.write` attaches a safely derived key to each rejected input when its
document and key material are valid.
The worker assigns a rejection only to its matching key; missing outcomes stay unknown.
`EmbeddingAttempt.selectors: Map[String, String]` records canonical and supplied
selector bindings in a successful publication receipt.
Later requested selector bindings missing or different from the published receipt
return `Conflict` with a reindex instruction.
Omitted optional bindings do not change the receipt.
`VectorProvenance.sourcePointersHash(sources: Vector[String]): String` hashes sorted,
distinct, length-prefixed UTF-8 source references with SHA-256.
Version 2 vector metadata requires this hash; legacy schema-less generic reads remain
supported under the legacy key rule above.
`VectorStore.bucket` and `supportsFilter(field)` expose the configuration.
NDJSON ingestion derives enabled identity selectors except path-end selectors, which
are absent from the core path document.
`BedrockTitanEmbedder.create(builder, config)` builds a Titan V2 embedder from an SDK
builder and `BedrockEmbeddingConfig`.
It validates NFC input and response dimensions and bounds throttling retries.
The adapter and its SDK wiring passed local review.
Unknown-outcome reconciliation is not implemented.
Live vector limits and Bedrock remain parked under P07-B5 and P08-B2.
The infra-engineer report `20261122T100311Z-infra-engineer-P08-B1.md` records an
offline Phase 15 preflight whose live execution remains blocked pending the reviewed
  runner and live authorization.
Offline preparation commits are `e8390cd`, `d3c3dc3` and `625a400`.

## Verification and open work

The P07-T6 final repair report records a sourced `sbt check` passing 34 storage,
107 core and 347 contract tests, for 488 tests with no failures and one ignored.
The P08-T3 round 5 report records a sourced check with 518 passed and two ignored.
The storage local scope has adversarial APPROVE.
The Neptune CSV encoder and documented limits passed local review.
Artifact-to-graph validation and real-service replay remain open.
Production activation needs a ledger namespace for the intended Neptune cluster,
loader-side IAM, and reconciliation for uncertain or stranded submissions.
[P07-B5 follow-up](../../docs/agent-runs/phase-07/follow-up-p07-b5-2026-11-23.md).
Service-verified request caps and delayed backoff remain absent.
The vector adapter reads only the first query response page.
Live AWS checks are deferred under P07-B1.
Infra-engineer must configure the loader role, runtime read-only graph access, five
DynamoDB tables, query session TTL, physical names and least-privilege clients.
Optional OpenSearch has not been implemented.

## Known issues

If loaders later run as their own EMR step or task, the project needs assembly settings.
It would also need an entry in `packageJobs` (`build.sbt`, packaging comment).

## Dependencies

- Project: `core`.
- AWS SDK Java v2 clients `s3`, `neptunedata`, `dynamodb`, `s3vectors` and
  `bedrockruntime`, version 2.59.7.
  The SDK brings shaded Jackson protocol machinery transitively.
  The build report notes an slf4j eviction warning requiring runtime validation.
- Bundled into the services jar through `rag` and `services`; it is not a job jar.

Allowed by the boundary table in `AGENTS.md`; no module depends on `services`.
