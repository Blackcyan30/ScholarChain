HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), effort per work order

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P15-T33, wire multi-region Titan embedding (from P15-T31)
FILES CREATED: none
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/runtime/ServiceConfig.scala
- modules/services/src/main/scala/scholarchain/services/runtime/ProductionRuntime.scala
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
COMMANDS RUN:
- sbt scalafmtAll "services/testOnly ...PackagedStartupSuite"
- sbt services/test
TEST RESULTS:
- PackagedStartupSuite: 14 passed, 0 failed
- services/test: see digest line (full result below)
VALIDATION RESULTS:
- SCHOLARCHAIN_EMBEDDING_REGIONS parsed with EmbeddingRegions.parse(text, data region); absent or blank gives the data region alone; Left maps to InvalidWorkerConfig.
- Worker uses ProductionRuntime.workerEmbedding (createMultiRegion); query call site unchanged, single region (tested).
- Rate comment now per region, bounds 4 to 60 unchanged.
- Log: one JSON line per shard on stderr in a finally (event, runId, attemptsPerRegion), counters only.
ASSUMPTIONS:
- Default region list is the data region (AWS_REGION) rather than the literal us-east-2.
- Per-shard line (not per slice) is enough evidence.
RISKS:
- Worker is one thread, so only one region is in use at a time; throughput gain needs more workers or threads (EmbeddingWorker not changed).
- Resources and embedding widened to private[runtime] for tests.
- MODULE.md note: new env var SCHOLARCHAIN_EMBEDDING_REGIONS; RPM is per region.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: orchestrator runs sbt check
