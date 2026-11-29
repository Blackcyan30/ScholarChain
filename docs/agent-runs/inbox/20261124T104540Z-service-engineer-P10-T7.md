HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P10-T7 queued expiry
FILES CREATED: none
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/query/QueryService.scala
- tests/module-unit/services/scholarchain/services/query/QueryRoutesSuite.scala
COMMANDS RUN: C23 format and test targets below, plus `git diff --check`.
TEST RESULTS:
- `scripts/locked-check.sh services/test` before the repair passed 64 and failed 1.
  `QueryRoutesSuite.scala:718` returned 429 for the second expected 202.
- `scripts/locked-check.sh 'services/testOnly *QueryRoutesSuite'` passed 24/24.
- `scripts/locked-check.sh services/test` after the repair passed 65/65.
  `PackagedStartupSuite` passed 12/12 and `ReadExecutorSuite` passed 3/3.
VALIDATION RESULTS:
- `services/scalafmt` and `services/Test/scalafmt` via C23 passed.
- `services/scalafmtCheck` and `services/Test/scalafmtCheck` via C23 passed.
- `git diff --check` passed. Index empty.
- The route, status code, module dependency and scoped bearer contracts remain in
  `modules/services/MODULE.md`. Durable expiry and lease release are independent.
  The fixture awaits the deadline callbacks and confirms both slots admit new jobs
  while one persistence read and the original worker are still blocked.
ASSUMPTIONS: The fixture holds replacement leases through the two admission assertions.
RISKS: The explain timeout uses direct dispatch. The existing HTTP loopback covers query
  and evidence composition. The branch aggregate remains pending.
MANUAL ACTION REQUIRED: Human approval to land the draft.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Orchestrator runs the pending C12 branch aggregate and routes review.
