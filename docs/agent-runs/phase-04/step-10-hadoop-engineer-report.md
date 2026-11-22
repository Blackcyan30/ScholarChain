HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), standard tier

STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: P04-T6b, switch J07 and J08 to core v2 PublicationTeam and CoauthorPairCandidate.
FILES CREATED: none
FILES MODIFIED:
- modules/hadoop/src/main/scala/scholarchain/hadoop/team/TeamBuilder.scala (typed mentionIds and positions, provenance [workId], parseMember removed)
- modules/hadoop/src/main/scala/scholarchain/hadoop/team/CoauthorPairExpansionJob.scala (expand returns an Iterator, typed mention and position follow the researcher, convention reject removed)
- tests/module-unit/hadoop/TeamJobsSuite.scala (typed field asserts, swap case, bad team now has misaligned mentionIds)
- modules/hadoop/JOBS.md (provisional key, J07, J08 sections)
COMMANDS RUN: sbt fmt; sbt hadoop/test core/test; sbt check (once)
TEST RESULTS:
- sbt hadoop/test core/test - pass (hadoop 55, core 103, 0 failed)
- sbt check - FAIL only in tests/contracts: scholarchain.contracts.WireContractSuite (8 tests: PublicationTeam and CoauthorPairCandidate, v1 fixture) and scholarchain.contracts.RejectionContractSuite (10 tests, same two records, "unsupported schemaVersion 1"); 18 failed of 626, no other suite failed.
VALIDATION RESULTS:
- Sample unchanged: 15 teams, 107 pairs, largest team 8 (28 pairs).
- Swap case tested: pairs with positionA > positionB and positionA < positionB both occur; mention and position equal those of the researcher in canonical order.
ASSUMPTIONS: team provenance sourceRecordIds = [workId]; pair provenance the same.
RISKS: none. MODULE.md note: J07 teams and J08 pairs are core schema v2.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: test-engineer fixes tests/contracts v2 fixtures; then sbt check.
