HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: BLOCKED-ON
OWNER: service-engineer
WORK ORDER: P10-T3
FILES CREATED:
- modules/services/src/main/scala/scholarchain/services/
  - http/DependencyCircuit.scala
  - read/GraphReadService.scala
  - read/QueryArchive.scala
  - read/ReadContracts.scala
  - read/ReadDocuments.scala
  - read/ReadExecutor.scala
  - read/ReadScope.scala
  - runtime/ServiceRuntime.scala
- tests/module-unit/services/scholarchain/services/read/ReadRoutesSuite.scala
- 20261123T164300Z-service-engineer-P10-T3-validation.md
- 20261123T164300Z-service-engineer-P10-T3-repair-validation.md
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/query/QueryService.scala
- modules/services/src/main/scala/scholarchain/services/query/QueryWorkers.scala
COMMANDS RUN:
- Scoped scalafmt, service testOnly, C20 check, git diff --check.
TEST RESULTS:
- `services/testOnly *ReadRoutesSuite` failed as expected, 3 of 11.
- Service testOnly, 47 passed (12 read, 24 query, 11 dispatcher).
- `sbt -Dsbt.task.cpus=1 check` passed, 1,237 passed and six ignored.
- The combined run included 10 passing lifecycle contract tests.
VALIDATION RESULTS:
- Scoped scalafmt passed, 11 paths. `git diff --check` passed.
- Initial route table, statuses and dependency wiring are in the validation companion.
- Publication, circuit and timeout refinements are in the repair validation companion.
- `sbt -Dsbt.task.cpus=1 services/assembly` failed, no new jar.
- Deduplicate found different file contents in the following:
  META-INF/io.netty.versions.properties in ten Netty dependencies.
- Check and assembly logs are under /tmp/scholarchain-p10-t3.86L3RW/.
ASSUMPTIONS: An owner's first promoted successful citation supplies the direct view.
RISKS: Failed staged rows can persist. Production binding depends on P09-B2 and graph
data access. Module notes need the revised runtime and visibility policies.
MANUAL ACTION REQUIRED: Select the deployment credential verifier at the human gate.
BLOCKED-ON OWNER: service-engineer, fresh C2 context
BLOCKED-ON EVIDENCE:
> effective natural topic/institution/venue selectors serialized in the plan disappear
> and metadata instead reflects empty original request arrays.
NEXT GATE: Fresh service re-review and C20 verification. Build-engineer owns assembly.
