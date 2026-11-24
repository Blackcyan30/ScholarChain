HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: BLOCKED-ON
OWNER: service-engineer
WORK ORDER: P10-T7 C22 half-open probe repair
FILES CREATED: none
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/read/ReadExecutor.scala
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
COMMANDS RUN: C23 commands below and `git diff --check`.
TEST RESULTS:
- `scripts/locked-check.sh 'services/testOnly *PackagedStartupSuite'` failed as expected.
  Passed 12, failed 1. Expected `(503, 4)`, obtained `(404, 5)`.
- `services/testOnly *PackagedStartupSuite *ReadExecutorSuite` via C23 passed 16/16.
- `services/test` via C23 passed 66/66, with zero failures or ignored tests.
VALIDATION RESULTS:
- `services/scalafmt` and `services/Test/scalafmt` via C23 passed.
- `git diff --check` passed. Index empty.
- Startup dispatch verified scoped bearer explain, typed 504 and 503, and matching IDs.
  The route table, status mappings and dependencies are in `modules/services/MODULE.md`.
  The fixture uses a 1 s read deadline and a 30 s circuit cooldown.
ASSUMPTIONS: Evidence dependencies run synchronously on the read worker.
RISKS: Branch aggregate and assembly are pending for the new draft. Zero AWS calls.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: orchestrator
BLOCKED-ON EVIDENCE: P10-T7 full branch recheck pending, assigned to the orchestrator.
NEXT GATE: Queued branch check and assembly, followed by fresh C22 review.
