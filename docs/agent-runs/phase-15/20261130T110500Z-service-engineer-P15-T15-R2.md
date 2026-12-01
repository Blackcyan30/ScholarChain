HARNESS: claude-code
MODEL: claude-sonnet-5-5 (standard tier)

STATUS: BLOCKED-ON
OWNER: service-engineer
WORK ORDER: P15-T15-R2 query call timeout and rpm floor
FILES CREATED: none
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/runtime/ProductionRuntime.scala (query callTimeoutMillis = QueryEmbeddingTimeoutMs, 2500)
- modules/services/src/main/scala/scholarchain/services/runtime/ServiceConfig.scala (rpm floor 4)
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
COMMANDS RUN: source toolchain/env.sh && bash scripts/locked-check.sh check
TEST RESULTS:
- locked-check.sh check - FAIL: "(storage / Test / test) sbt.TestsFailedException", 3 failed in BedrockTitanEmbedderSuite (storage).
- services PackagedStartupSuite: 14 total, 0 failed; services suite passed.
VALIDATION RESULTS:
- Query embedder: callTimeoutMillis 2500, asserted in test, so a return to the 10000 default fails it.
- rpm: 4 to 60; 0, 1, 2, 3, negative, 61, text, empty refused. Test pins that 60000/4 is under the 17000 ms deadline and 60000/3 is not.
ASSUMPTIONS: none
RISKS: Services work is untested end to end under the full check until storage is green.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: storage-engineer
BLOCKED-ON EVIDENCE: failing tests, all in tests/module-unit/storage (uncommitted storage files, not edited by me): "pacing holds calls at or below the configured rate, retries included" (BedrockTitanEmbedderSuite.scala:278, "120 calls in one minute"); "the pacing wait counts toward the deadline and a refused wait takes no slot" (:321, calls count); "one pacer reserves distinct, evenly spaced slots across threads" (:373).
NEXT GATE: storage-engineer fixes the suite or embedder, then rerun the check
