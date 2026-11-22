HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), effort default

STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: P04-T2 (Test-scope Hadoop runtime for hadoop, job jar evidence)
FILES CREATED: tests/module-unit/hadoop/LocalMapReduceSmokeSuite.scala
FILES MODIFIED: build.sbt (hadoop project, one Test dependency; shared change, additive)
COMMANDS RUN: sbt fmt; sbt "hadoop/testOnly *Smoke*"; sbt check; sbt packageJobs; unzip -l on the hadoop jar
TEST RESULTS:
- sbt check - pass (314 contract/adversarial/core tests plus smoke 1/1; markTestRun: 10 project runs passed)
- sbt packageJobs - pass (hadoop, entityResolution, sparkAnalytics jars built)
VALIDATION RESULTS:
- Added `hadoop-client-runtime % Versions.hadoop (3.4.1) % Test`; no new ledger value. Shaded jar carries common, mapreduce-client-core/-common/-jobclient (LocalJobRunner), so it is the smallest set (one artifact, same version as client-api).
- LocalMapReduceSmokeSuite runs a real word-count job (mapreduce.framework.name=local, file:///) on darwin-arm64 Corretto 17.0.21: pass, about 6 s.
- No fork, no --add-opens, no native libs needed. Only an slf4j NOP warning (no provider on Hadoop test classpath; harmless; core has no binding, hadoop-client-runtime brings none).
- Jar target/jobs/hadoop-0.1.0-SNAPSHOT.jar: 0 entries matching hadoop or org/apache; 3599 scala/ entries (scala/Predef.class, scala/runtime/LazyVals*, Scala 3 library plus 2.13 library); 377 upickle/ entries; 0 smoke test classes.
- Module graph unchanged; env inputs unchanged; plugins added: none.
- Scala 3 risk: Test classpath only; Hadoop API is Java, no Scala-version coupling.
ASSUMPTIONS: smoke test placed in tests/module-unit/hadoop (tests/build is shell-only, not an sbt project). hadoop-engineer may keep or delete it once real job tests exist.
RISKS: none
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: P04-T5 (hadoop-engineer)
