HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5)

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P15-T79, drop the replay S3 client and lengthen the Neptune loader submit timeout
FILES CREATED: none
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/runtime/ProductionRuntime.scala
- modules/services/src/main/scala/scholarchain/services/runtime/NeptuneLoadConfig.scala
- modules/services/src/main/scala/scholarchain/services/runtime/NeptuneLoadCommand.scala
- tests/module-unit/services/scholarchain/services/runtime/NeptuneLoadConfigSuite.scala
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
COMMANDS RUN: sbt scalafmtAll services/test
TEST RESULTS: sbt scalafmtAll services/test - pass (108 passed, 0 failed)
VALIDATION RESULTS:
- P15-T70 replay client removed; the load uses the original S3 client again; the graph_publication_load_failed log is kept.
- Neptune client: 60 s per call, 59 s per attempt, one attempt, when SCHOLARCHAIN_NEPTUNE_LOAD_MAX_SECONDS is not the 35 s sample value; the sample keeps 4 s and 3 s, as the S3 client does.
- New test: a fake loader (local HTTP server) acknowledges after 3.5 s; the client built by neptuneSettings returns the loadId.
ASSUMPTIONS: the test checks the client acknowledgement; the Submitted-versus-Unknown mapping is in storage and unchanged.
RISKS: the new test sleeps 3.5 s inside the fake server (needed to exceed the old limit). The 35 s sample mode still has the 3 s attempt bound.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: redeploy loader and rerun
