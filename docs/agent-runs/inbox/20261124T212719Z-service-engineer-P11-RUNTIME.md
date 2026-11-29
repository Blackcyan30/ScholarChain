HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P11-RUNTIME
FILES CREATED:
- modules/services/src/main/scala/scholarchain/services/runtime/EmbeddingWorker.scala
- modules/services/src/main/scala/scholarchain/services/runtime/ProductionGraph.scala
- modules/services/src/main/scala/scholarchain/services/runtime/ProductionQuery.scala
- modules/services/src/main/scala/scholarchain/services/runtime/ProductionRuntime.scala
- tests/module-unit/services/packaged_smoke.py
- tests/module-unit/services/scholarchain/services/runtime/EmbeddingWorkerSuite.scala
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/read/ReadDocuments.scala
- modules/services/src/main/scala/scholarchain/services/runtime/Main.scala
- modules/services/src/main/scala/scholarchain/services/runtime/ServiceConfig.scala
- modules/services/src/main/scala/scholarchain/services/runtime/ServiceRuntime.scala
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
COMMANDS RUN:
- scripts/locked-check.sh services/scalafmt services/Test/scalafmt services/test
- scripts/locked-check.sh services/assembly
- python3 -u tests/module-unit/services/packaged_smoke.py --java $JAVA_HOME/bin/java
  --jar target/services/services-0.1.0-SNAPSHOT.jar
TEST RESULTS:
- Baseline Java 17 package: query, graph and worker each exited 1.
- services/testOnly *PackagedStartupSuite: expected RED, 13 passed and 1 failed.
- services/test: 69 passed, zero failed or ignored.
- packaged_smoke.py: passed with loopback SDK protocols and synthetic credentials.
VALIDATION RESULTS:
- Verified graph-only ranking and HTTP retrieval of evidence:2278bf2889d25377e9eed86ed74f2621.
- Evidence role returned the same citation; idempotent replay preserved the answer.
- Scoped Neptune read, worker publication and fused retrieval passed.
- Invalid configuration and artifact hash blocked startup; malformed work remained unacknowledged.
- JAR SHA-256: f2bba61d218fc603c949b050b05895b113d7d2245df9183e9c5c0549c00892b0.
ASSUMPTIONS: ECS task identity and deployment-pinned graph artifacts.
RISKS: Graph neighbors and vector-only mode require follow-up; AWS remains untested.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent scoped review and orchestrator's integrated queued check.
