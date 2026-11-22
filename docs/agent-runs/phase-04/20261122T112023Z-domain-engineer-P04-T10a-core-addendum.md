HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: P04-T10a-core; addendum to 20261122T111908Z-domain-engineer-P04-T10a-core.md
FILES CREATED: modules/core/src/main/scala/scholarchain/core/model/CoauthorPairCandidateV3.scala;
  tests/module-unit/core/scholarchain/core/CoauthorPairCandidateV3Suite.scala;
  tests/module-unit/core/resources/wire/CoauthorPairCandidate.v3.json
FILES MODIFIED: none
COMMANDS RUN: source toolchain/env.sh && sbt check;
  source toolchain/env.sh && sbt 'core/testOnly scholarchain.core.CoauthorPairCandidateV3Suite'
TEST RESULTS: sbt check - passed: core 107, Hadoop 55, contracts 708, zero failures;
  focused core test - passed: 1, zero failures.
VALIDATION RESULTS: sbt check - passed formatting, compilation and tests.
  The frozen v3 JSON is the sample; its tests verify provenance, ordering and version isolation.
  Existing IDs, canonical ordering and configuration precedence remain unchanged.
ASSUMPTIONS: teamSize counts deduplicated researchers; positions may have gaps.
RISKS: modules/core/MODULE.md needs the new API and v3 fixture recorded.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: independent review and documentation update.
