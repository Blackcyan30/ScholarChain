HARNESS: claude-code
MODEL: claude-sonnet-5-5 (standard tier)

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P15-T15-R1, addendum to 20261130T102800Z-service-engineer-P15-T15-R1.md (which was BLOCKED-ON; human C14 override applied)
FILES CREATED: none
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/runtime/ProductionRuntime.scala
- modules/services/src/main/scala/scholarchain/services/runtime/EmbeddingWorker.scala
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
COMMANDS RUN: pgrep (no locked-check running); source toolchain/env.sh && bash scripts/locked-check.sh check
TEST RESULTS: locked-check.sh check - pass: "markTestRun: 10 project test runs passed", services 134 passed, 0 failed
VALIDATION RESULTS:
- Worker embedder: totalDeadlineMillis = WorkerEmbedDeadlineMs = 17000, callTimeoutMillis 8000, SDK timeout 10000. Query path unchanged (1 attempt, no pacing).
- New assertion: 17000 x JobsPerSlice (8) = 136 s is at most SliceNanos (150 s, now private[runtime]), so drift fails the test.
ASSUMPTIONS: callTimeoutMillis 8000 leaves room for a second call inside the 17 s deadline.
RISKS: Image rebuild needed. MODULE.md note: worker embed deadline 17 s, call timeout 8 s.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: re-review
