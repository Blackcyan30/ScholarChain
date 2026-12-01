HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5)

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P15-T68, make the query startup failure carry its reason
FILES CREATED: none
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/runtime/ProductionRuntime.scala
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
COMMANDS RUN: sbt scalafmtAll services/test
TEST RESULTS: sbt scalafmtAll services/test - pass (107 passed, 0 failed)
VALIDATION RESULTS:
- InvalidPublication now carries Option[QueryIssue]; the fold at the BoundedGraphReaders.load site passes it on.
- start() prints one JSON line on stderr before returning the failure: event graph_publication_load_failed, issueKind, message (the rag issue message, no secrets). Test checks the line and the exception message.
ASSUMPTIONS: rag issue messages hold no secrets (they are fixed strings or export validation text).
RISKS: the exit code and StartupIssue.InvalidGraphPublication are unchanged; the actual cause fix is not done (waits on rag diagnostic).
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: redeploy, read the line in CloudWatch
