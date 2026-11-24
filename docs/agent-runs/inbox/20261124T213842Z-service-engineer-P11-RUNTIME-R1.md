HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P11-RUNTIME-R1
FILES CREATED: none
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/runtime/EmbeddingWorker.scala
- modules/services/src/main/scala/scholarchain/services/runtime/ProductionGraph.scala
- modules/services/src/main/scala/scholarchain/services/runtime/ProductionQuery.scala
- modules/services/src/main/scala/scholarchain/services/runtime/ProductionRuntime.scala
- modules/services/src/main/scala/scholarchain/services/runtime/ServiceConfig.scala
- tests/module-unit/services/packaged_smoke.py
- tests/module-unit/services/scholarchain/services/runtime/EmbeddingWorkerSuite.scala
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
COMMANDS RUN:
- scripts/locked-check.sh services/scalafmt services/Test/scalafmt services/test services/assembly
- python3 -u tests/module-unit/services/packaged_smoke.py --java $JAVA_HOME/bin/java
  --jar target/services/services-0.1.0-SNAPSHOT.jar
TEST RESULTS:
- Baseline package: neighbors and vector-only returned 422.
- Baseline worker polled nine jobs with zero writes and no acknowledgement.
- Baseline query rejected the real Spark-style manifest URI before startup.
- services/test: 71 passed, zero failed or ignored.
- packaged_smoke.py: passed every retained and new assertion.
VALIDATION RESULTS:
- Two one-row graph pages and cursor mismatch rejection passed.
- Nine rows produced nine unique vectors over one failed embedding and one redelivery.
- Both deliveries renewed the lease for each slice, and only the completed one was acknowledged.
- Vector-only returned text evidence and abstained from ranking without calling Neptune or Converse.
- Graph-only citation evidence:02c50faf82d4d9a4d3c77d4827546324 was read through both APIs.
- JAR SHA-256: 3eeaaab2a4065790e5055c7ef5e1e59bfcf15a9e8dcac2ec1e40254591a7d0ba.
ASSUMPTIONS: At most 1,024 rows and 8 MiB per shard, using eight-job leased slices.
RISKS: Delivery time is checked at slice boundaries. Live AWS behavior remains unverified.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Shared queued check and C22 re-review.
