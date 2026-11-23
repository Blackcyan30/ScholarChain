HARNESS: claude-code
MODEL: opus (claude-opus-5-5), high tier

STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: P04-T6c, version-aware contract fixtures for v2 PublicationTeam and CoauthorPairCandidate
FILES CREATED:
- tests/contracts/resources/wire/PublicationTeam.v2.json
- tests/contracts/resources/wire/CoauthorPairCandidate.v2.json
- this report
FILES MODIFIED:
- tests/contracts/fixtures-gen/make_wire_fixtures.py (SCHEMA_VERSIONS, HISTORY, pair derived from team by the documented swap rule)
- tests/contracts/scholarchain/contracts/ContractSupport.scala (schemaVersions, historyFixtures, wireTextAt)
- tests/contracts/scholarchain/contracts/WireContractSuite.scala
- tests/contracts/scholarchain/contracts/RejectionContractSuite.scala
v1 files and expected-ids.json regenerate byte-identical (no git diff).
COMMANDS RUN: python3 -I tests/contracts/fixtures-gen/make_wire_fixtures.py; sbt contractTests/Test/scalafmt contractTests/test; sbt check (twice)
TEST RESULTS:
- sbt contractTests/test - Passed: Total 708, Failed 0 (Wire 124, Rejection 215, Normalizer 312, StableId 36, Config 21)
- sbt check run 1 - [success], core 103, contracts 708, hadoop 55, 0 failed
- sbt check run 2 - FAIL: hadoop DblpExtractJobSuite "J01 logical output does not depend on split size or reducer count": TimeoutException after 30 seconds (36.0s); contracts 708 passed
VALIDATION RESULTS: protected now: v2 codec version and supported set, file version, field order, round trip; v1 history rejected (UnsupportedSchemaVersion, Set(2)); v1 body relabelled v2 is a decode error; misaligned vectors, malformed or duplicate mention IDs, negative, equal and descending positions; author-order pair is PairOrder; swapped pair and gapped team accepted.
ASSUMPTIONS: rule for non-ascending team positions accepted as Consistency or Range (not documented).
RISKS: flake, not mine: munit default 30s timeout with hadoop suites running in parallel (TeamJobsSuite 83s at the same time); no munitTimeout override. Owner hadoop-engineer. Gap: core cannot detect canonical endpoints with mentions left in author order (mention IDs not recomputed); only J08 unit tests cover it.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer; hadoop-engineer for the timeout flake
