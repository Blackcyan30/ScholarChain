HARNESS: claude-code
MODEL: claude-sonnet-5-5 (standard tier)

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: P15-T12-R1, repair of the MAJOR on the BedrockTitanEmbedder deadline.
FILES CREATED: none
FILES MODIFIED:
- modules/storage/src/main/scala/scholarchain/storage/embeddings/BedrockTitanEmbedder.scala
- tests/module-unit/storage/scholarchain/storage/embeddings/BedrockTitanEmbedderSuite.scala
COMMANDS RUN:
- sbt "storage/testOnly scholarchain.storage.embeddings.*"
- bash scripts/locked-check.sh fmt, then check
TEST RESULTS:
- storage embeddings tests: pass, 59 passed, 0 failed, 1 ignored (13 in the Bedrock suite, 4 new).
- bash scripts/locked-check.sh check: pass, "markTestRun: 10 project test runs passed", [success] (first run failed scalafmt, fixed with fmt).
VALIDATION RESULTS:
- Deadline is hard: `totalDeadlineMillis` is measured from embed start.
- Pacer `acquire(deadline)` refuses a wait that passes it and reserves no slot.
- A call starts only with at least 100 ms left.
- Each call carries apiCallTimeout and apiCallAttemptTimeout = min(callTimeoutMillis, time left).
- Backoff is skipped unless backoff + 100 ms fits.
- On a stop the last 5xx or throttling error is thrown; a first wait that does not fit throws a local ThrottlingException.
- New config field `callTimeoutMillis` (default 10000); default deadline stays 60000.
- Tests: slow brownout (timeouts 10000 and 6750, total at most 17 s); pacing wait counts and a refused wait takes no slot; clamp passed through; 4 threads x 6 calls at 600 per minute never closer than 60 ms.
ASSUMPTIONS: 100 ms minimum call time; the SDK honors the per-request apiCallTimeout (unit-verified on the request only, not live).
RISKS:
- modules/storage/MODULE.md not updated: it is outside my territory (documentation-engineer). Note for it: BedrockEmbeddingConfig gains callTimeoutMillis; totalDeadlineMillis is now a hard bound on pacing, backoff and calls; the call timeout is clamped; the error thrown on a deadline stop is the last 5xx or throttling error.
- The worker still passes 60000: the ~17 s setting is in ProductionRuntime.scala embeddingConfig (services, service-engineer), and PackagedStartupSuite line 159 asserts 60000 and needs updating with it. Until then the lease defect is not closed end to end.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: service-engineer sets totalDeadlineMillis = 17000 (and the suite); documentation-engineer updates MODULE.md; re-review.
