HARNESS: claude-code
MODEL: claude-sonnet-5-5 (standard tier)

STATUS: COMPLETE (F2 store-side part needs storage-engineer)
OWNER: service-engineer
WORK ORDER: P14-FALLBACK-SVC-R1 (fixes F1-F6 of review-P14-FALLBACK-SVC-R0)
FILES CREATED: none
FILES MODIFIED: modules/services http/{ApiContracts,ApiDispatcher,MetricSink}.scala; query/QueryService.scala; runtime/{AnswerModels,MeteredVectorPort,ServiceConfig,ServiceRuntime}.scala; tests/module-unit/services QueryRoutesSuite, ApiMetricsSuite, AnswerProviderSuite, VectorMetricsSuite
COMMANDS RUN: bash scripts/locked-check.sh fmt; bash scripts/locked-check.sh check (3 runs, tests written first)
TEST RESULTS: bash scripts/locked-check.sh check - pass (services 102/102, all modules green)
VALIDATION RESULTS: only 5xx counts as ApiErrors, 4xx emit nothing, NotReady excluded; mantle timeout 12 s is below the 15 s sync deadline, pinned by a test.
ASSUMPTIONS: sync failures are counted by the dispatcher in the first response; async failures by QueryService when the terminal row is written.
RISKS:
- F1: `RequestContext.storedFailure` marks replays and result fetches, so they are not recounted. A sync session expired by another request is not counted.
- F2: only partly fixed. VectorRetries counts a put repeating a just-failed batch; it never fires today (maxAttempts=1). Query failures no longer count as retries.
- F2 remainder: VectorRejected still misses rejections made inside VectorStore (VectorStore.scala:257-284,360), which has no metrics hook. storage-engineer must add one.
- F3: ApiClientErrors is removed; the line in the infra handoff (...P14-FALLBACK-SVC-infra.md) is stale.
- MODULE.md notes: QueryService takes a MetricSink; new StartupIssues UnknownAnswerProvider, InvalidAnswerModelForProvider, UnsupportedMantleAuth.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: storage-engineer (F2 remainder only)
BLOCKED-ON EVIDENCE: VectorStore.scala:257-284,360 rejections are built inside the final class with no hook.
NEXT GATE: re-review
