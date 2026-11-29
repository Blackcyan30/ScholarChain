HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier)

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P14-FALLBACK-SVC-R1
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git status, git diff (services and tests), grep, stat; read the JUnit XML
TEST RESULTS: modules/services/target/test-reports - 10 suites, 102 tests, 0 failures, 0 errors. The reports (05:28) are newer than every source file (latest 05:27:39). The compile errors in `target/streams` (05:27:21) come from an earlier draft.
VALIDATION RESULTS: APPROVE. All six findings are closed except F2, which is partly open by design.
- F1 CLOSED. The two new tests cover 6 sync retries giving 1 count, and an async failure giving 1 count.
- F2 PARTIAL. Retries are now counted correctly. Rejections that VectorStore decides itself are deferred until storage adds a hook.
- F3 CLOSED. ApiClientErrors appears nowhere in the repo, and `observability.tf` reads only ApiErrors.
- F4 CLOSED.
- F5 CLOSED. The test asserts both version labels.
- F6 CLOSED. The timeout is 12 s and a test checks it stays under the 15 s deadline.
- REGRESSION MINOR, QueryService.scala:179,228-232,411-413, service-engineer. The input is a sync query whose result write starts just before the deadline. The client gets 202. The row is written FAILED but is not counted, because it is sync. `GET /result` then marks it as stored. Net effect: 0 counts, where R0 counted it on fetch.
- Checks that held:
  - Replay safety: `storedFailure` is not part of equality, hashCode or copy. Nothing copies, serializes or compares a RequestContext. Replay depends only on queryId and digest.
  - The multi-replica expiry winner counts once.
  - Admission-rejected rows count once.
  - Sync 504 and expiry do not double count.
  - Every QueryService and dispatcher in production is built with an EmfMetricSink.
ASSUMPTIONS: none
RISKS: No test covers the ProductionRuntime sink wiring, and the defaults fall back to Noop. Deferred: the F2 store-side rejections and the regression above. I did not review the rag internals.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: The orchestrator routes the regression to service-engineer or defers it.
