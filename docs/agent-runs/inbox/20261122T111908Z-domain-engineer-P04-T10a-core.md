HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: BLOCKED-ON
OWNER: domain-engineer
WORK ORDER: P04-T10a-core
FILES CREATED: modules/core/src/main/scala/scholarchain/core/model/CoauthorPairCandidateV3.scala;
  tests/module-unit/core/scholarchain/core/CoauthorPairCandidateV3Suite.scala;
  tests/module-unit/core/resources/wire/CoauthorPairCandidate.v3.json
FILES MODIFIED: none
COMMANDS RUN: source toolchain/env.sh && scalafmt on the two created Scala files
TEST RESULTS: sbt check - not run; awaiting exclusive sbt grant
VALIDATION RESULTS: scalafmt - passed; fixture freezes schema 3 and source provenance;
  pair ordering and other validation delegate to the existing v2 validator.
ASSUMPTIONS: teamSize counts deduplicated researchers; positions may have gaps.
RISKS: The new API and fixture are unverified until sbt check passes.
  modules/core/MODULE.md needs a v3 API and fixture update after verification.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: orchestrator
BLOCKED-ON EVIDENCE: Work order: "do not run sbt or repo-wide format until orchestrator grants it."
NEXT GATE: Grant sbt access, then run sbt check and review.
