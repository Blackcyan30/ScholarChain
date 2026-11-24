HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P10-T7 C3 repair
FILES CREATED:
- modules/services/src/main/resources/logback.xml
- Under the service Scala root: runtime/Main.scala, runtime/ServiceConfig.scala
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
FILES MODIFIED: Under modules/services/src/main/scala/scholarchain/services/
- http/ApiDispatcher.scala, http/DependencyCircuit.scala, http/HttpJson.scala
- query/QueryService.scala, query/QuerySessions.scala
- read/QueryArchive.scala, read/ReadExecutor.scala, runtime/ServiceRuntime.scala
COMMANDS RUN: C20-locked sbt, Java 17 source launcher, unzip, cmp, shasum, git diff.
TEST RESULTS:
- `services/testOnly *PackagedStartupSuite`: red 4 failed, final 7 passed.
- `sbt -Dsbt.task.cpus=1 check`: 1,265 passed, 6 ignored, 0 failures, 0 errors.
VALIDATION RESULTS:
- `services/assembly`: pass, `target/services/services-0.1.0-SNAPSHOT.jar`.
  SHA-256 6375ecd1c54435f6715c95657f9e3b76e1f298070e94d573e43f8846beea33b4
- `unzip -tq`, `cmp`, offline `java --source 17`: pass.
  Manifest main resolves and SDK, Apache, Netty, and JDK HTTP logging are off.
- `git diff --check`: pass.
- Evidence and explain use scoped bearer authorization and DynamoStore via the SDK.
  Two-second read budget, one timeout retry, traced 502/504 and open-circuit 503.
  Three failures open for 30 seconds. Readiness shares the breaker.
ASSUMPTIONS: Assembly and full check include the concurrent P10-T8 source.
RISKS: Evidence/explain and operations are packaged. Query, graph, and worker bindings
and packaged DynamoDB wire proof remain open. The original denial is recorded in
`20261124T023331Z-service-engineer-P10-T7.md`.
MANUAL ACTION REQUIRED: Human-only packaged DynamoDB wire proof.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Fresh C3 review of the service diff.
