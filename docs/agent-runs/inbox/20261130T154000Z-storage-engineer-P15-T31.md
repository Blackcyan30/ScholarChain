HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), standard tier

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: P15-T31, multi-region Titan embed calls in the worker path

FILES CREATED:
- /Users/talha/dev/ScholarChain-t1/tests/module-unit/storage/scholarchain/storage/embeddings/MultiRegionEmbedderSuite.scala

FILES MODIFIED:
- /Users/talha/dev/ScholarChain-t1/modules/storage/src/main/scala/scholarchain/storage/embeddings/BedrockTitanEmbedder.scala

COMMANDS RUN: sbt compile and testOnly for the two embedder suites; sbt check (once, under load); sbt "storage/testOnly *S3NeptuneArtifactVerifierSuite"; sbt storage/test.

TEST RESULTS:
- sbt "testOnly *MultiRegionEmbedderSuite *BedrockTitanEmbedderSuite" - pass, 19 of 19 (6 new, 13 old unchanged).
- sbt storage/test - pass, 140 passed, 1 ignored.
- sbt "storage/testOnly *S3NeptuneArtifactVerifierSuite" - pass, 26 of 26 (58 s alone).
- sbt check - FAIL under 2 concurrent sbt JVMs (1804 s): S3NeptuneArtifactVerifierSuite (storage, passes alone, timing under load) and 6 hadoop tests (GraphExportSuite, DblpXmlRecordReaderSuite, ExactIdentifierIndexSuite; hadoop untouched by me). Not rerun, per the load instruction. A quiet rerun of `sbt check` is needed to close the gate.

VALIDATION RESULTS:
- Design: `BedrockTitanEmbedder` gets two optional trailing constructor params, `region` (default "us-east-2") and `extraRegions`. One client and one `RequestPacer` per region, each at `maxRequestsPerMinute`.
- Dispatch: per attempt, the region with the smallest pacer wait (new non-reserving `RequestPacer.waitNanos()`). Ties rotate round-robin.
- Retry: a region that just throttled or returned 5xx is avoided for the next attempt. Timeouts (ApiCallTimeout and ApiCallAttemptTimeout) are retried only when more than one region exists, so the single-region behavior is unchanged.
- Deadline: the same 17 s hard deadline and `maxAttempts` cap apply across all regions.
- `modelVersion` is unchanged and carries no region. `attemptsPerRegion(): Map[String, Long]` gives the evidence for the run log.
- Validation: `EmbeddingRegions.parse(csv)` and `.validate` refuse an empty list, duplicates, blank entries, uppercase or malformed names and more than 8 regions. A blank csv means `Vector("us-east-2")`. The constructor requires the same.
- Factory: `BedrockTitanEmbedder.createMultiRegion(builderFor: String => BedrockRuntimeClientBuilder, regions, config)`, with the SDK retry strategy forced to 1 attempt as in `create`.
- Limits: 60 rpm and 300k tpm per region, per the work order. I did not re-check the Bedrock quota docs given the time target.

ASSUMPTIONS: Titan v2 on-demand uses the same model ID in us-east-1 and us-west-2. The IAM resource for it in each region is infra-engineer's.

RISKS:
- Not done: no logging of `attemptsPerRegion` (service-engineer must emit it). No change to Terraform, services, spark or scripts.
- Cross-region latency is not measured.
- Round-robin start uses a shared counter, so ordering under heavy threads is approximate. Pacing correctness does not depend on it.
- For MODULE.md: new public `EmbeddingRegions`, `BedrockTitanEmbedder.createMultiRegion` and `attemptsPerRegion`.

MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none

NEXT GATE: service-engineer wiring, then a quiet `sbt check`.

## For service-engineer
File: /Users/talha/dev/ScholarChain-t1/modules/services/src/main/scala/scholarchain/services/runtime/ProductionRuntime.scala.
- `embedding(...)` at line 295 returns `BedrockTitanEmbedder.create(builder, embeddingConfig(...))`.
- Worker call site is line 189: `embedding(region, binding.vectors, resources, Some(binding.embeddingRpm))`.
- Query call site (line 108, `None`) must stay single-region and unchanged.
- For the worker case, call `BedrockTitanEmbedder.createMultiRegion(r => BedrockRuntimeClient.builder().region(Region.of(r)).overrideConfiguration(sdkSettings(WorkerEmbeddingTimeoutMs)), regions, embeddingConfig(config, workerRpm))`. The regions list comes from a new `ServiceConfig` field.
- New env var `SCHOLARCHAIN_EMBEDDING_REGIONS`, for example `us-east-2,us-east-1,us-west-2`. Parse it in ServiceConfig near `embeddingRpm` (line 241) with `EmbeddingRegions.parse(text)`. Map a `Left` to `InvalidWorkerConfig`. Absent means `Vector("us-east-2")`, with the primary equal to the data region.
- `embeddingRpm` (floor 4, max 60) now means the rate per region. The model allowlist at ServiceConfig line 433 is unchanged.
- The return type of `embedding` is still `BedrockTitanEmbedder`. Log `attemptsPerRegion()` at worker shutdown or per slice.
- The `WorkerEmbedDeadlineMs` comment (8 jobs per slice) is unchanged. Effective throughput is regions x rpm, subject to the 8-job-per-slice sequencing: one worker thread embeds one text at a time, so more parallel workers or threads are needed to use more than one region at once. Check that EmbeddingWorker concurrency matches the region count.

## For infra-engineer
- Env var `SCHOLARCHAIN_EMBEDDING_REGIONS` (comma-separated, ordered, first is the primary) on the worker task.
- `SCHOLARCHAIN_EMBEDDING_RPM` is per region.
- Rule per region: (concurrent workers using that region) x rpm <= 55 (`EmbeddingRegions.MaxPerRegionRate`). us-east-2 keeps its headroom for query-time embeds.
- IAM bedrock:InvokeModel on `amazon.titan-embed-text-v2:0` foundation-model ARNs in every listed region. Network egress to bedrock-runtime in those regions.
