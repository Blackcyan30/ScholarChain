HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: BLOCKED-ON
OWNER: service-engineer
WORK ORDER: P10-T2
FILES CREATED:
- `modules/services/src/main/scala/scholarchain/services/query/` contains
  `QueryRequest.scala`, `QueryResponses.scala`, `QueryService.scala`,
  `QuerySessions.scala`, and `QueryWorkers.scala`.
- `tests/module-unit/services/scholarchain/services/query/QueryRoutesSuite.scala`
- This report.
FILES MODIFIED: none
COMMANDS RUN:
- `sbt -Dsbt.task.cpus=1 services/scalafmtCheck services/Test/scalafmtCheck services/test`
- `git grep` against HEAD contracts and `shasum -a 256` over the scoped manifest.
TEST RESULTS: `services/test` passed 24, failed 0 (13 query, 11 HTTP foundation).
VALIDATION RESULTS:
- `services/scalafmtCheck services/Test/scalafmtCheck` passed.
- `git grep` confirmed committed QueryRoutes, core result, and DynamoStore dependencies.
- `services/test` passed dispatcher authentication, route/status, and deadline checks.
- Scoped SHA-256: `072a02ec64ea7d7a8e12004a2d4414d0168d2b36750b81031a82bac536546cd6`.
ASSUMPTIONS: In-flight synchronous replays return 202. Async replays retain the job URL.
RISKS: Expired pending rows reconcile on access. Partial executions are never rerun.
Production runtime composition is pending. `QueryService.authorizeQuery` enforces
ownership for evidence and explain. The execution adapter must honor the deadline.
MANUAL ACTION REQUIRED: Coordinate the C20 full check under the shared lock.
BLOCKED-ON OWNER: orchestrator
BLOCKED-ON EVIDENCE: Work order says "then ask before C20 full check under lock once."
NEXT GATE: C20 full check and fresh scoped review.
