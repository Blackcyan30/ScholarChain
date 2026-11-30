HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), standard tier

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: P15-T29, read-only analysis of a switch to a batch embedding model (Cohere Embed v3 or v4)

FILES CREATED: this report only
FILES MODIFIED: none
COMMANDS RUN: grep, sed and cat reads of the storage, rag and services sources; git show --stat ff95744 df85fa5; aws-docs reads of the Cohere Embed v3 and v4 request pages
TEST RESULTS: not run (read-only, no source change)
VALIDATION RESULTS: Cohere v3 (https://docs.aws.amazon.com/bedrock/latest/userguide/model-parameters-embed-v3.html): max 96 texts per call, 2048 chars (512 tokens) per text, 1024 dims, truncate default END (silent). Cohere v4 (.../model-parameters-embed-v4.html): max 96 texts, ~128k tokens, output_dimension 256/512/1024/1536 with default 1536. Both: input_type required.

## 1. Places that assume one text per call or the Titan shape

All paths under modules/.
- storage/.../embeddings/EmbeddingBatch.scala:32-37 `Embedder` trait: `embed(text)` and `embedCounted(text, onAttempt)` take one text and return one vector.
- EmbeddingBatch.scala:358-461 `prepare`: reserve, read text and embed are one sequential per-job step. The embed call is at :434 and its attempt counting at :416 and :434.
- EmbeddingBatch.scala:290-350 `run`: `jobs.zipWithIndex.foreach(prepare)` assumes the embed happens inside prepare; the interrupt `cancel` at :297 only knows items already prepared.
- EmbeddingBatch.scala:230-247 `runLoadManifestBatched` groups by `limits.maxJobs`, which is the per-slice job count.
- storage/.../embeddings/BedrockTitanEmbedder.scala:24-35 `BedrockEmbeddingConfig`: Titan defaults and the Titan-only dimension set 256/512/1024 (:40).
- BedrockTitanEmbedder.scala:107-109 `embed` and `embedCounted`: one text, inputText bytes limit :117-120.
- BedrockTitanEmbedder.scala:121-126 request body `inputText`, `dimensions`, `normalize`, `embeddingTypes`.
- BedrockTitanEmbedder.scala:175-185 `decode` reads a singular `"embedding"` key.
- BedrockTitanEmbedder.scala:102 `modelVersion` is built from modelId, revision and dimensions.
- BedrockTitanEmbedder.scala:56-76 `RequestPacer` is generic and reusable as is.
- services/.../runtime/EmbeddingWorker.scala:12 `JobsPerSlice = 8` (also :79-82 `deliveryBudget`, which is derived from it).
- ProductionRuntime.scala:200 `BatchLimits(maxJobs = EmbeddingWorker.JobsPerSlice ...)`.
- ProductionRuntime.scala:263-293 `embeddingConfig`, `WorkerEmbedDeadlineMs = 17000` (comment: 8 jobs times it must fit the 150 s slice), and :295-308 `embedding(...)` which is typed `BedrockTitanEmbedder`.
- ProductionRuntime.scala:124 hardcodes revision "v2" in `EmbeddingModelVersion(binding.vectors.model, "v2", dim)`. The embedder revision default is also "v2". They only match by accident.
- ServiceConfig.scala:427-434 allowlists `amazon.titan-embed-text-v2:0` only and :428-431 allows dimensions 256/512/1024. ServiceConfig.scala:240-246 `embeddingRpm` is documented as a share of the 60 rpm Titan quota (floor 4).
- Test fakes: tests/module-unit/storage/.../EmbeddingBatchSuite.scala:143-160 (FakeEmbedder) and overrides at :238, :283, :345, :390, :477. Also rag fakes: RetrievalEvidenceSuite.scala:499, GroundedAnswerSuite.scala:1107. Also contracts: tests/contracts/.../EmbeddingRetrievalContractSuite.scala:120, SparkFixtureReplay.scala:571.
- Outside Scala: infra data.tf:59-66 (Titan dimension validation text), Bedrock IAM model ARN in data_access.tf, `experiments/phase15-course/c-embedding-backlog.json` (embedding_model_id titan). These belong to infra-engineer and the experiment owner.

## 2. Smallest correct change in the storage worker path

a) Trait: add to `Embedder` (defaults keep Titan and every fake working):
`def embedBatch(texts: Vector[String], onAttempt: () => Unit): Vector[Vector[Float]] = texts.map(embedCounted(_, onAttempt))`
and `def maxBatch: Int = 1`. Keep `embed` meaning "query" (search_query for Cohere), and make the document path call `embedBatch` (search_document). Name this explicitly so the two cannot be mixed.

b) New class `BedrockCohereEmbedder` (do not edit the Titan class). Reuse `RequestPacer`, the retry and deadline loop (extract it to a private shared helper, about 40 lines moved, no behavior change). Differences are the request `{input_type, texts, embedding_types:["float"], truncate:"NONE"}` plus `output_dimension` for v4, and the decode. With `embedding_types` set the response is `embeddings_by_type` (`embeddings.float`), so decode must read `embeddings.float` and also accept a flat array, then check the count equals the number of texts and each length equals dimensions. Use truncate NONE and a local length check. Silent END truncation would embed different text than the stored `textHash` describes, which breaks iron law 3.

c) `EmbeddingBatch.run` becomes two phases. Phase 1: for every job do the existing prepare steps (validate, work identity, `claimEmbedding`, `publishedEmbedding`, `reserve`, read text) and produce `Ready(job, doc, text, logical, row, state)` or an early `Left(result)` (Skipped, Conflict, InProgress, Failed). Phase 2: chunk the Ready list by `min(embedder.maxBatch, 96)` and a request byte budget, call `embedBatch` once per chunk, and zip vectors back by position. Each attempt of the batch call increments `embeddingAttempts` of every item in it, so `EmbeddingAttempt.embeddingAttempts` stays meaningful. Then the existing per-index `vectors.write` and `record` run unchanged. The result vector still keeps input order, so `results.size == recordCount` (EmbeddingWorker.scala:40) holds.

d) Failure isolation. A request-level failure (throttle past the deadline, 5xx) fails or marks every item FAILED via the existing `record(... "FAILED")`. That consumes one of `maxAttempts = 3` for 96 items, acceptable for transient errors. For a non-retryable ValidationException, retry that chunk once as single-text calls so one poison text cannot burn the attempt budget of 95 neighbours. This is bounded: at most 96 extra calls, only on a validation error.

e) Interrupts: extend the `cancel` path (:297-312) to also record "embedding interrupted" for Ready-not-yet-embedded items, as it already does for prepared ones.

f) Idempotency: no change in the scheme. `workIdentity` (EmbeddingBatch.scala:157-163) and `VectorKey.deriveForRun` both include the model string, so Cohere gets fresh ledger rows and fresh vector keys and can never collide with Titan keys. Replay with the same model still skips through `publishedEmbedding`. A vector does not depend on its batch neighbours, so batch composition cannot change what a key refers to.

g) SQS and accounting: unchanged. The queue still carries 16 shard messages of up to 1024 jobs (`MaxShardJobs`); `minChunks`/`maxChunks` (10000/10500) are manifest-level dataset requirements and `recordCount` sums, none of which touch the embedder. Services side: set `JobsPerSlice` to 96 so one slice is one request; `deliveryBudget` then needs about 11 slices for a full shard (was 128), which only shortens it. Pacing: `embeddingRpm` now means requests per minute. 60 rpm times 96 gives a theoretical 5760 texts per minute, so the DynamoDB ledger work in phase 1 (about 4 to 5 calls per job) becomes the bottleneck, roughly 10 to 25 s per 96 jobs, far inside the 150 s slice. Raise `WorkerEmbedDeadlineMs` only if Cohere latency per 96 texts needs it; 17 s is likely enough. The "8 jobs times deadline fits the slice" comment must be rewritten. Expected ingestion of 10000 vectors drops from about 216 min to the ledger-bound range of roughly 10 to 20 min per worker, to be confirmed by the infra quota check (the Cohere requests-per-minute and tokens-per-minute quotas decide the real number).

## 3. Query-time change (rag or services owner, not mine)

- rag: modules/rag/src/main/scala/scholarchain/rag/runtime/WorkflowSemantic.scala:126 calls `embedder.embed(...)`; with the trait above it already becomes `search_query` if `embed` is defined as the query call, so likely no rag edit besides tests. Check :50 `embedder.modelVersion == model.wire`.
- services: ProductionRuntime.scala:124 must derive the revision from the embedder or config instead of the hardcoded "v2"; :295-308 must build the Cohere embedder per configured model id; ServiceConfig.scala:434 and :427-431 allowlists must include the chosen model and its dimensions; ServiceConfig.scala:240-246 rpm doc; query path stays one attempt, no pacing, 2.5 s timeout (ProductionRuntime.scala:292). Cohere v4 must send `output_dimension = 1024`, otherwise the default 1536 does not match the 1024 index.

## 4. Tests to change or add (tests/module-unit/storage/)

- New `BedrockCohereEmbedderSuite`: request shape (input_type, texts, truncate NONE, output_dimension for v4), `embeddings.float` and flat-array decode, count mismatch, dimension mismatch, non-finite value, NaN, empty and oversize text rejected locally, over 96 texts rejected, throttle retry with pacing and deadline (port the Titan cases at BedrockTitanEmbedderSuite.scala), one pacing slot per request not per text.
- EmbeddingBatchSuite: new cases for phase split (batch of N yields one `embedBatch` call), skip paths mixed with ready jobs keep positions, partial duplicates, a failing batch records FAILED for all and counts one attempt each, ValidationException single-call fallback isolates the poison text, interrupt between prepare and embed records every reserved row, idempotent replay produces zero embed calls, attempt counters per item. Existing tests keep passing through the default `embedBatch`; FakeEmbedder (:143) gets a `maxBatch` option.
- Contracts: tests/contracts EmbeddingRetrievalContractSuite and SparkFixtureReplay fakes need no change with defaults.
- services (later owner): EmbeddingWorker slice and budget tests with `JobsPerSlice = 96`, `PackagedStartupSuite` for the model allowlist, `embeddingConfig` tests, revision equality test at ProductionRuntime.scala:124.
- rag: a test that the query call is the query-typed one.

## 5. Estimate in minutes (storage first, then services, strictly in sequence)

- Storage: Cohere embedder 25, trait plus two-phase `run` with isolation and cancel 35, tests 30, `sbt check` 10 to 15 with one fix cycle: about 100 min (range 80 to 125).
- Services (after storage is done and its check passes): config, runtime wiring, rpm and slice constants, tests 30 plus `sbt check` 10 to 15: about 45 min (range 35 to 60).
- Total in sequence: about 145 min (range 115 to 185), plus review. The saving only pays if the first embed call can start well before the Titan path would finish; the Titan backlog stays about 216 min. Break-even is about 70 min of remaining Titan work.

## 6. Does anything stored or evaluated break

- No schema version bump. The metadata field `embeddingModel` already carries the full model string; vector keys and the work ledger already include it, `textHash` is unchanged and the metadata size is unchanged. VectorMetadata (:52-67, :75, :133) validates the string by a generic token pattern and accepts `cohere.embed-english-v3@v3#1024`.
- Queries filter by `embeddingModel` equal to the model wire string (SemanticRetrieval.scala:148), so Titan vectors already in the index are invisible to Cohere queries and cannot pollute them. They would be dead weight: the 10000 vectors must be fully re-embedded under the new model. Do not delete the old ones (my rule); the human decides.
- Same model string must be used for documents and queries (WorkflowSemantic.scala:50), so `input_type` cannot be encoded in the revision.
- Index dimension is fixed at 1024 cosine (data.tf:317-335): v3 fits; v4 needs `output_dimension = 1024`.
- Text length is the real risk. Cohere v3 allows 2048 chars (512 tokens) per text; the worker currently reads up to 8192 bytes (`maxTextBytes`, ProductionRuntime.scala:200). If any chunk exceeds 2048 characters, NONE truncation fails it. I did not find the actual chunk size in the Spark export; check the max chunk text length in the shards before choosing v3. v4 (128k tokens) removes this risk.
- Evaluation: retrieval quality baselines, the phase 15 experiment pin `embedding_model_id` (c-embedding-backlog.json) and any recall fixtures measured with Titan are not comparable; the evaluation must be rerun or re-baselined, and `QueryAudit.embeddingModelVersions` will show the new string. English-only v3 vs multilingual v3 is a quality choice for the human.

ASSUMPTIONS: Cohere request quota is requests per minute (infra-engineer confirms); chunk text is within 2048 characters or v4 is chosen.
RISKS: nothing done; estimate is untested. No code changed.
MANUAL ACTION REQUIRED: choose v3 or v4 once infra reports quotas and the max chunk length is known.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: max chunk text length in the Spark shards; Cohere quotas (infra-engineer)
NEXT GATE: orchestrator decision on go or no-go for the switch, then storage work order, then services
