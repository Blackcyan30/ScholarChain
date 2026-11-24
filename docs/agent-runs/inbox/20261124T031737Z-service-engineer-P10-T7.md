HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P10-T7 C3 second circuit repair
FILES CREATED:
- tests/module-unit/services/scholarchain/services/http/BoundedReadinessFixture.scala
FILES MODIFIED:
- Under modules/services/src/main/scala/scholarchain/services/:
  http/DependencyCircuit.scala, query/QuerySessions.scala, read/QueryArchive.scala,
  read/ReadExecutor.scala, runtime/ServiceRuntime.scala
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
COMMANDS RUN: Pinned toolchain; C20-locked sbt with -Dsbt.task.cpus=1;
services/scalafmt, services/Test/scalafmt.
TEST RESULTS:
- `services/testOnly *PackagedStartupSuite` red: 7 passed, 2 failed, 0 ignored.
  Alternating table failure returned 502 for expected 503; readiness returned 503
  on an authorized lookup for expected 404.
- `services/testOnly *PackagedStartupSuite` green: 9 passed, 0 failed, 0 ignored.
- `sbt -Dsbt.task.cpus=1 check`: 1,270 passed, 6 ignored, 0 failures, 0 errors.
VALIDATION RESULTS:
- `services/assembly`: pass, `target/services/services-0.1.0-SNAPSHOT.jar`.
- `shasum -a 256` on the assembly: pass.
  831adb948f424e1e59699fc00974b8d764c198ec2ae6b4d0b8a0b2c6bed519e2
- `git diff --check -- modules/services tests/module-unit/services`: pass.
- Packaged routes and scoped bearer access follow `modules/services/MODULE.md`.
  Authorized reads use `DynamoStore` with two-second total budget, one timeout
  retry per operation and traced 502/504/503. Each table opens after three failures,
  with one traffic probe after 30 seconds. Readiness has 250 ms and observes cooldowns.
ASSUMPTIONS: Each operation counts once after timeout retry. A missing row is a
successful response for that table. Interrupted traffic releases its probe permit.
RISKS: Packaged DynamoDB wire proof remains parked in the first P10-T7 report.
MANUAL ACTION REQUIRED: Human-only packaged wire proof remains separate.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Fresh C3 re-review of both regressions and resulting service diff.
