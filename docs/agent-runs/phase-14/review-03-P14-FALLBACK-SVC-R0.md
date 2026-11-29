HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier)

**Verdict: REQUEST_CHANGES.** Every finding is MINOR, but V5 fails because nothing in the services tests checks V4.

| Req | Result |
|---|---|
| V1 Config | PASS |
| V2 Composition, SigV4, api-key rejected | PASS |
| V3 Metrics | PASS |
| V4 Provenance | PASS |
| V5 Tests | FAIL |

Notes on the passes:
- **V1:** the error that unknown and mismatched values get is vague (F4).
- **V2:** credentials come from `DefaultCredentialsProvider`, which picks up the task role. Nothing secret is in the config or the logs.
- **V3:** namespace, names and the `Environment` dimension match `observability.tf`, and no dimension can grow without bound. The infra owner changed the alarm to `Sum` while I was reviewing.
- **V4:** the audit records the model as `<model>/<version>` for both providers.

Findings, all NEW:
- **F1 MINOR (ApiDispatcher.scala:81,112; QueryService.scala:372,379), service-engineer.** Each time a stored failure is replayed, `ApiErrors` goes up again.
  - Repro: a sync query fails with 503 (retryable). The client retries the POST 5 times with the same Idempotency-Key, which gives 6 counts and trips the alarm on a single failure.
  - An async failure that nobody fetches is never counted.
- **F2 MINOR (MeteredVectorPort.scala:38,65), service-engineer.** `VectorRetries` counts the last failed attempt and query failures, which are never retried (VectorStore.scala:314,346). `VectorRejected` misses rejections the store makes itself (VectorStore.scala:257-284,360).
- **F3 MINOR (ApiDispatcher.scala:115), service-engineer.** No alarm or dashboard reads `ApiClientErrors`. Every 4xx, including a scanner's 401s, still writes a log line and adds a billed metric.
- **F4 MINOR (ServiceConfig.scala:161-245), service-engineer.** An unknown provider, a model ID in the wrong form and api-key auth all fail with the same message: "Invalid answer or embedding model configuration."
- **F5 MINOR (AnswerProviderSuite.scala:145-159), service-engineer.** The composition test only checks which adapter class is built. It never checks `version`, so a broken label at AnswerModels.scala:21 would pass.
- **F6 MINOR (AnswerModels.scala:13), service-engineer.** The 20 s mantle timeout is longer than the 15 s sync deadline, so a slow Luna reply is billed and still ends in a 504.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P14-FALLBACK-SVC
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git status, git diff (services scope); read JUnit XML
TEST RESULTS: modules/services/target/test-reports - 10 suites, 0 failures, 0 errors; ApiMetricsSuite 6/6, AnswerProviderSuite 8/8, VectorMetricsSuite 6/6; the reports are newer than the sources
VALIDATION RESULTS: REQUEST_CHANGES; F1-F6 MINOR. Probes that held: an empty provider, a Nova ID under mantle, a Luna ID under converse, api-key auth, a sink that throws, `/readyz` returning 503, the EMF timestamp token, the label length bound.
ASSUMPTIONS: ujson writes a whole-number double as an integer token
RISKS: I did not review the rag `MantleAnswerModel` internals or any live behaviour.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: service-engineer fixes F5 at least, then a re-review
