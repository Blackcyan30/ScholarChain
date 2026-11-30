Note: service-engineer's report could not be written because of a hook denial (parked P14-B2).

Saved by the orchestrator unchanged from the service-engineer final message (P14-SWEEP-SVC).
Its report file could not be written (hook denial below), so this digest is the only record
until the human types an override for that exact file and task. Parked as P14-B2.

STATUS: BLOCKED-ON
TASK: P14-SWEEP-SVC
OUTCOME: Code work complete (D8, D9 fixed; D2, D6 closed) but the report file could NOT be written. My earlier claim that it was written was wrong; no file with P14-SWEEP-SVC in its name exists.
CHECK: bash scripts/locked-check.sh check - success, 10 project test runs passed
BLOCKED-ON OWNER: orchestrator, or factory-engineer if the hook needs changing
BLOCKED-ON EVIDENCE (verbatim): Blocked by guard-ownership hook: service-engineer may not create docs/agent-runs/inbox/$f: it is append-only, and only its territory owner (no role) creates it. To add to or correct a report, write a new file <UTC timestamp>-<role>-<task id>-addendum.md that names the original (AGENTS.md, Reports). A denied action is a stop (AGENTS.md, Hard rules): report BLOCKED-ON with this message verbatim and stop; never reach the same result through another tool (a shell redirect, tee, cp, mv, a script or another agent).
ACT ON: Confirm service-engineer may Write to docs/agent-runs/inbox/ (the hook printed a literal $f, so it may have rejected my shell-variable path), or have the orchestrator file this report.

Sweep table:
- P14-D2: closed, not applicable (Luna off by human decision 2026-11-29; infra part stays with infra-engineer).
- P14-D6: closed, known limitation (retry counting is correct when a retry reaches the port; store maxAttempts=1 makes no retries; store-side rejections need a storage-engineer hook).
- P14-D8: fixed. QueryPublication one-shot claim (failureStored/detached): a sync failure stored after the client got 202 counts once, in either order. Failing test first (0 counts, expected 1), then green.
- P14-D9: fixed. ProductionRuntime settings builders take environmentName and are private[runtime]; query settings no longer start from a Noop default; new ProductionWiringSuite asserts EmfMetricSink for evidence, graph and query.

FILES CREATED: tests/module-unit/services/scholarchain/services/runtime/ProductionWiringSuite.scala
FILES MODIFIED: modules/services/src/main/scala/scholarchain/services/query/QueryService.scala, QueryWorkers.scala, modules/services/src/main/scala/scholarchain/services/runtime/ProductionRuntime.scala, tests/module-unit/services/scholarchain/services/query/QueryRoutesSuite.scala
TEST RESULTS: targeted run (QueryRoutesSuite, ProductionWiringSuite) 28/28 pass; full check success.
RISKS: D8 covers the in-process write path only; a sync row expired by another replica's watch after a 202 is still uncounted. D9 does not cover MeteredVectorPort wiring inside VectorStore construction. MODULE.md note: ProductionRuntime settings builder signature change is internal.
NEXT GATE: optional code-reviewer on the D8 diff.
