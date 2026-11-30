HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5)

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P15-T50, wire ReplayScope into the query service
FILES CREATED: none
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/runtime/ServiceConfig.scala
- modules/services/src/main/scala/scholarchain/services/runtime/ProductionRuntime.scala
- tests/module-unit/services/scholarchain/services/runtime/PackagedStartupSuite.scala
COMMANDS RUN: sbt scalafmtAll services/test
TEST RESULTS: sbt scalafmtAll services/test - pass (107 passed, 0 failed)
VALIDATION RESULTS:
- Env var for infra: SCHOLARCHAIN_GRAPH_REPLAY_SCOPE on the query task, values full or metrics-only; absent or blank means full; anything else gives InvalidGraphConfig at startup (the graph component reads it too, same rule).
- BoundedGraphReaders.load receives the scope; when supportsPaths is false the path answer is Unsupported "not loaded (metrics-only replay scope)" under metrics-only, else the old message.
- One startup line {"event":"graph_replay_scope","replayScope":...} on stderr per query task start.
ASSUMPTIONS:
- Community answers are gated inside rag (ReplayCommunities) and already say Unsupported with their own reason; I changed only the path gate in services.
- An invalid value maps to InvalidGraphConfig (query config error), not InvalidWorkerConfig.
RISKS: none. MODULE.md note: new env var SCHOLARCHAIN_GRAPH_REPLAY_SCOPE.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: orchestrator runs sbt check
