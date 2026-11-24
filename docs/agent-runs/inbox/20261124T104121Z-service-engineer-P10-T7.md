HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: BLOCKED-ON
OWNER: service-engineer
WORK ORDER: P10-T7
FILES CREATED:
- tests/module-unit/services/scholarchain/services/read/ReadExecutorSuite.scala
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/http/DependencyCircuit.scala
- modules/services/src/main/scala/scholarchain/services/read/ReadExecutor.scala
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
COMMANDS RUN: C23 checks below and `git diff --check`.
TEST RESULTS:
- `scripts/locked-check.sh 'services/testOnly *PackagedStartupSuite'`
  Baseline 11 passed, 1 failed. Expected `(503, 6)`, obtained `(504, 8)`.
- `scripts/locked-check.sh 'services/testOnly *ReadExecutorSuite'`
  Baseline 2 passed, 1 failed. Late success cleared the prior timeout.
- `scripts/locked-check.sh 'services/scalafmt' 'services/Test/scalafmt' 'services/test'`
  Both format tasks passed. Service tests 64 passed, 1 failed at queued expiry.
- `scripts/locked-check.sh 'services/testOnly *PackagedStartupSuite *ReadExecutorSuite'`
  Final scoped target 15 passed, 0 failed.
VALIDATION RESULTS:
- `services/scalafmtCheck`, `services/Test/scalafmt` via C23 passed.
- `git diff --check` passed. Index empty.
- Explain direct dispatch confirmed traced 504, then 503 during retry cleanup.
  The existing route, dependency and scoped bearer contracts are in `MODULE.md`.
ASSUMPTIONS: Current datastore operations are synchronous within each read task.
RISKS: Draft only. Transport loopback and the branch aggregate remain unverified.
MANUAL ACTION REQUIRED: Human approval to land the draft.
BLOCKED-ON OWNER: service-engineer
BLOCKED-ON EVIDENCE: `QueryRoutesSuite.scala:718`
  => Obtained
  429
  => Diff (- expected, + obtained)
  -202
  +429
NEXT GATE: Orchestrator's C12 aggregate and review. Separate queued-expiry scope if needed.
