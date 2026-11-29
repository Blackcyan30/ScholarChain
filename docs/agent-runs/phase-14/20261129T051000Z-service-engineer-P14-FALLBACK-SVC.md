HARNESS: claude-code
MODEL: claude-sonnet-5-5 (Sonnet)

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P14-FALLBACK-SVC (provider switch wiring; ApiErrors and Vector* metrics)

FILES CREATED:
- modules/services/src/main/scala/scholarchain/services/http/MetricSink.scala
- modules/services/src/main/scala/scholarchain/services/runtime/AnswerModels.scala
- modules/services/src/main/scala/scholarchain/services/runtime/MeteredVectorPort.scala
- tests/module-unit/services/scholarchain/services/http/ApiMetricsSuite.scala
- tests/module-unit/services/scholarchain/services/runtime/AnswerProviderSuite.scala
- tests/module-unit/services/scholarchain/services/runtime/VectorMetricsSuite.scala
- docs/agent-runs/inbox/20261129T051000Z-service-engineer-P14-FALLBACK-SVC-infra.md

FILES MODIFIED: ApiDispatcher.scala, ServiceConfig.scala, ServiceRuntime.scala,
ProductionRuntime.scala (all under modules/services/src/main/scala/scholarchain/services/).

COMMANDS RUN: sbt services/testOnly (3 suites), sbt services/scalafmtAll,
`bash scripts/locked-check.sh check`.

TEST RESULTS: services/testOnly of the 3 new suites - 20 total, 19 passed, 1 failed
first (EMF Timestamp was a string; fixed, then the full check passed).
`bash scripts/locked-check.sh check` - pass (10 project test runs passed).

VALIDATION RESULTS:
- Metrics match observability.tf: namespace `ScholarChain`, dimension `Environment`,
  names `ApiErrors`, `VectorWrites`, `VectorQueryDurationMs`, `VectorRejected`,
  `VectorRetries`.
- Status mapping: 5xx -> ApiErrors; typed 4xx -> ApiClientErrors; NotReady excluded.
- Config: provider absent or empty = bedrock-converse; mantle accepts only the no-colon ID.

ASSUMPTIONS:
- No services metrics port existed, so I added `MetricSink` with an EMF stdout
  implementation, like `NeptuneQueryMetrics`.
- Vector metrics come from a `VectorPort` decorator in services, so no rag or storage edit.
- Mantle timeout is 20 s, connect 2 s; to tune after the first approved live smoke.

RISKS:
- `api-key` mantle auth is rejected: no Secrets Manager SDK in build.sbt (build-engineer).
- `VectorRetries` counts retryable failures at the port; retries are not visible there.
- The `query-errors` alarm uses Maximum with threshold 5, so it never fires (infra file).
- Notes for MODULE.md: new `MetricSink`, `EmfMetricSink`, `ServiceRuntimeSettings.metrics`,
  new env keys, the 8 `SCHOLARCHAIN_ANSWER_PROVIDER` and `SCHOLARCHAIN_MANTLE_*` settings.
- Not done: no live Bedrock or mantle call (offline only); nothing committed.

MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none (one shell write of this report was denied for an unexpanded
`${ts}` path; a literal-name Write was used instead).
NEXT GATE: code-reviewer on the diff, then infra-engineer per the companion file.
