HARNESS: claude-code
MODEL: sonnet (standard tier, per work order)

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P14-SWEEP-SVC, sweep of the phase 14 deferred metric items D2, D6, D8, D9. Written late under the human C14 override; code is in commit 0f32377.
FILES CREATED: tests/module-unit/services/scholarchain/services/runtime/ProductionWiringSuite.scala (14 lines)
FILES MODIFIED: modules/services/src/main/scala/scholarchain/services/query/QueryService.scala, modules/services/src/main/scala/scholarchain/services/query/QueryWorkers.scala, modules/services/src/main/scala/scholarchain/services/runtime/ProductionRuntime.scala, tests/module-unit/services/scholarchain/services/query/QueryRoutesSuite.scala
COMMANDS RUN: git show 0f32377 --stat (this write, observed now); earlier in the task: bash scripts/locked-check.sh check, targeted QueryRoutesSuite and ProductionWiringSuite run.
TEST RESULTS: from the saved digest, not rerun now: targeted run 28/28 pass; bash scripts/locked-check.sh check - success, 10 project test runs passed.
VALIDATION RESULTS: no route, status-code, timeout or auth change. D8 fixed: a sync failure stored after the client got 202 counts once, in either order (one-shot claim); failing test first (0 counts, expected 1), then green. D9 fixed: settings builders take environmentName and are private[runtime], the query settings no longer start from a Noop default, and ProductionWiringSuite asserts EmfMetricSink for evidence, graph and query. D2 closed, not applicable (Luna off by human decision 2026-11-29; the infra part stays with infra-engineer). D6 closed as a known limitation (store maxAttempts=1 makes no retries; store-side rejections need a storage-engineer hook).
ASSUMPTIONS: none
RISKS: D8 covers the in-process write path only; a sync row expired by another replica's watch after a 202 is still uncounted. D9 does not cover MeteredVectorPort wiring inside VectorStore construction. MODULE.md note: the ProductionRuntime settings builder signature change is internal, not public API.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none (earlier hook denial on a shell-variable path, parked P14-B2, is resolved by the C14 override)
NEXT GATE: review 08 already filed (docs/agent-runs/phase-14/review-08-P14-SWEEP.md); phase 14 gate.
