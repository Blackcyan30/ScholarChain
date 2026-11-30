HARNESS: claude-code
MODEL: claude-sonnet-5-5 (standard tier)

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: P15-T12 Titan V2 retry and pacing in BedrockTitanEmbedder
FILES CREATED: none
FILES MODIFIED:
- modules/storage/src/main/scala/scholarchain/storage/embeddings/BedrockTitanEmbedder.scala
- tests/module-unit/storage/scholarchain/storage/embeddings/BedrockTitanEmbedderSuite.scala
- tests/module-unit/storage/scholarchain/storage/embeddings/EmbeddingBatchSuite.scala (pacing off in one config)
COMMANDS RUN: source toolchain/env.sh && bash scripts/locked-check.sh check (after one scalafmt fix)
TEST RESULTS: locked-check.sh check - pass: "10 project test runs passed", storage Passed 152 (the 4 new Titan tests among them), 0 failed
VALIDATION RESULTS:
- Retry: ThrottlingException, status 429 and status >= 500 only; ValidationException, AccessDenied and bad responses are never retried. Defaults: maxAttempts 3, backoff 100 to 1000 ms, jitter 50-100% of delay, totalDeadlineMillis 60000 (new).
- Pacing: new maxRequestsPerMinute (default 50, 0 disables). Spacing is 60000/rate ms in-process, retries take slots too. Tests use a fake clock and a fake Bedrock client; at 50 rpm no 60 s window holds more than 50 calls.
- Limits: Titan V2 60 rpm account-wide (P15-T10 evidence).
ASSUMPTIONS: 50 rpm leaves 10 rpm for the query service. 11,000 chunks take 3.67 h, 10,000 take 3.33 h, so both fit in 4 h. The quota is account-wide, so a second worker adds no throughput. Two workers must use 25 each. The default is for one worker.
RISKS: The worker loop is in modules/services/.../ProductionRuntime.scala (embedding(), line ~267), which I did not edit. It still passes maxAttempts = 1, so no retry happens in production until service-engineer changes it. Public API note for MODULE.md: BedrockEmbeddingConfig gained totalDeadlineMillis and maxRequestsPerMinute, and the constructor gained nanoTime and random.
MANUAL ACTION REQUIRED: Rebuild the image: the code ships in the runtime image (storage dependency of services). Release tfvars: set the worker env value for requests per minute (50 for one worker, 25 each for two) once service-engineer wires a name.
BLOCKED-ON OWNER: service-engineer
BLOCKED-ON EVIDENCE: Exact change for service-engineer in ProductionRuntime.embedding(): for the ingestion worker pass BedrockEmbeddingConfig(modelId, dimensions, maxAttempts = 5, initialBackoffMillis = 500, maxBackoffMillis = 8000, totalDeadlineMillis = 60000, maxRequestsPerMinute = <env, default 50>); raise the worker SDK apiCallTimeout above 2500 ms (about 10000). Keep the query service at maxAttempts = 1 and its own rate setting (default 50 would pace queries, so use 0 there or a small separate value). The pacer is per process: workers need the split above.
NEXT GATE: service-engineer wiring, infra-engineer tfvars, then image rebuild
