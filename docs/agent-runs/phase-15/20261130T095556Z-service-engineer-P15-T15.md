HARNESS: claude-code
MODEL: claude-sonnet-5-5 (standard tier)

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P15-T15 wire retrying, paced Titan embedder into the ingestion worker
FILES CREATED: none
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/runtime/ServiceConfig.scala
- modules/services/src/main/scala/scholarchain/services/runtime/ProductionRuntime.scala
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
COMMANDS RUN: source toolchain/env.sh && bash scripts/locked-check.sh check
TEST RESULTS: locked-check.sh check - pass: "markTestRun: 10 project test runs passed", services Passed 141, 0 failed
VALIDATION RESULTS:
- Env var: SCHOLARCHAIN_EMBEDDING_RPM, worker only, integer 1 to 60, default 50. 0, negative, 61, non-numeric, empty and decimals fail at config load with InvalidWorkerConfig.
- Worker embedder: maxAttempts 5, backoff 500 to 8000 ms, deadline 60 s, rpm from env, SDK apiCallTimeout 10000 ms (was 2500).
- Query embedder: maxAttempts 1, rpm 0 (no pacing), timeout 2500 ms unchanged.
- Tests (PackagedStartupSuite): rpm bounds, worker config, query config.
ASSUMPTIONS: Query pacing off, since the query service keeps single attempts and the 10 rpm headroom is not enforced in-process.
RISKS: Pacing is per process, so the 60 rpm quota is only respected if the sum of rpm over all running worker tasks is at most 60 (the quota is account-wide). Image must be rebuilt. MODULE.md note: ServiceBinding.Worker gained embeddingRpm; new env SCHOLARCHAIN_EMBEDDING_RPM.
MANUAL ACTION REQUIRED: Infra sets in release tfvars for the worker task: SCHOLARCHAIN_EMBEDDING_RPM = "50" for one worker (25 each for two). Rebuild image.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: infra-engineer tfvars, image rebuild
Autoscaling: yes, the worker maximum must be 1 at rpm 50. With N workers set rpm to floor(50/N), and the autoscaling maximum times rpm must stay at or below 50 (60 minus query headroom). Extra workers add no throughput.
