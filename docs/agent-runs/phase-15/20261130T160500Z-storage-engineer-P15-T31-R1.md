HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), standard tier

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: P15-T31-R1, retry a 403 from a non-primary region elsewhere

FILES CREATED: none
FILES MODIFIED:
- /Users/talha/dev/ScholarChain-t1/modules/storage/src/main/scala/scholarchain/storage/embeddings/BedrockTitanEmbedder.scala
- /Users/talha/dev/ScholarChain-t1/tests/module-unit/storage/scholarchain/storage/embeddings/MultiRegionEmbedderSuite.scala

COMMANDS RUN: sbt fmt; sbt storage/test (one sbt at a time).

TEST RESULTS:
- sbt storage/test - pass, 142 passed, 1 ignored (MultiRegionEmbedderSuite now 8, 2 new).
- sbt check not run, per the machine instruction.

VALIDATION RESULTS:
- A 403 from a non-primary region, when another healthy region exists and attempts remain, marks that region unhealthy for the process. It counts the denial and retries elsewhere. It uses the same deadline and attempt cap.
- Unhealthy regions are skipped by dispatch; if every region were unhealthy the full list is used again, so nothing deadlocks.
- A 403 from the primary, or from the last healthy region, is not retried and fails fast with the AccessDenied error.
- New evidence accessors: `unhealthyRegions(): Set[String]` and `deniedPerRegion(): Map[String, Long]`, next to `attemptsPerRegion()`.
- Tests with the fake clock: the denied region is called once over 30 embeds and ends up unhealthy; all-regions-403 makes at most 2 calls; a primary 403 makes 1 call and marks nothing.

ASSUMPTIONS: AccessDeniedException in the SDK carries statusCode 403 (the test builds it that way, as the existing suite does).
RISKS: unhealthy is never cleared in-process, by design. A region fixed by IAM needs a worker restart. For MODULE.md: the two new accessors.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: service-engineer wiring; log `unhealthyRegions()` and `deniedPerRegion()` with `attemptsPerRegion()`.
