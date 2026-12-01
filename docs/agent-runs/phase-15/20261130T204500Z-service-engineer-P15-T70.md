HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5)

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P15-T70, long-timeout S3 client for the startup graph replay
FILES CREATED: none
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/runtime/ProductionRuntime.scala
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
COMMANDS RUN: sbt scalafmtAll services/test
TEST RESULTS: sbt scalafmtAll services/test - pass (107 passed, 0 failed)
VALIDATION RESULTS:
- loadGraphReaders builds a dedicated S3 client (replaySdkSettings) per tenant load and closes it in a finally; the request-time client stays sdkSettings(3000), unchanged.
- Timeouts: apiCallTimeout 180 s, apiCallAttemptTimeout 120 s (two thirds of the call limit, one third headroom), one attempt, and under rag's 8 min LoadDeadline.
- Test asserts replay 180000/120000 ms and request 3000/2900 ms.
ASSUMPTIONS: one attempt (no SDK retry) is kept; rag's own deadline bounds the total.
RISKS: the test checks the settings values, not a live S3 call; the load path has only the one call site, so it cannot take the short client. The ECS task may need more start time for the replay (infra).
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: redeploy and watch the query service start
