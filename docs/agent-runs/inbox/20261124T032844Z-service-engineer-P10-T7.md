HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P10-T7 C3 third circuit repair
FILES CREATED:
- tests/module-unit/services/scholarchain/services/query/CompletedQueryFixture.scala
FILES MODIFIED:
- Under modules/services/src/main/scala/scholarchain/services/:
  http/DependencyCircuit.scala and read/ReadExecutor.scala
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
COMMANDS RUN: Pinned toolchain; C20-locked sbt with -Dsbt.task.cpus=1;
services/scalafmt and services/Test/scalafmt passed.
TEST RESULTS:
- `services/testOnly *PackagedStartupSuite` red: 10 passed, 1 failed.
  Fourth authorized explain request returned 504 where 503 was expected.
- Same command green: 11 passed, 0 failed.
- `sbt -Dsbt.task.cpus=1 check` first run failed in QueryRoutesSuite.scala:718,
  where a queued-job expiry assertion received 429 for expected 202.
- `sbt -Dsbt.task.cpus=1 check` final: 1,272 passed, 6 ignored, 0 failures or errors.
VALIDATION RESULTS:
- `services/assembly` and `shasum -a 256` passed for the service assembly.
  59fe26e8b785f175583d4a8aef4577c9e2e34bc31fa121a70c7b8c372ef39f8d
- `git diff --check -- modules/services tests/module-unit/services` passed.
- Scoped bearer explain via DynamoStore returns traced 504 for three timed-out
  operations, then 503 with six total attempts. The half-open probe and next request
  both reach storage after recovery. Route contracts and deadlines are unchanged.
ASSUMPTIONS: Circuit accounting settles once per protected operation as it unwinds.
RISKS: The queued-job expiry test can observe durable expiry before lease release.
MANUAL ACTION REQUIRED: Packaged DynamoDB wire proof remains parked under P10-B3.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Fresh C3 re-review.
