HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), standard tier

Addendum to docs/agent-runs/inbox/20261122T103323Z-domain-engineer-P04-T6a.md (extends P04-T6a to PublicationTeam).

STATUS: COMPLETE (core green; full `sbt check` red until hadoop and tests/contracts follow)
OWNER: domain-engineer
WORK ORDER: P04-T6a extension, typed mention IDs and positions on PublicationTeam

FILES CREATED:
- tests/module-unit/core/resources/wire/PublicationTeam.v2.json
- this addendum

FILES MODIFIED:
- modules/core/src/main/scala/scholarchain/core/model/Records.scala
- modules/core/src/main/scala/scholarchain/core/validation/Validation.scala
- modules/core/src/main/scala/scholarchain/core/wire/Wire.scala
- tests/module-unit/core/scholarchain/core/Fixtures.scala
- tests/module-unit/core/scholarchain/core/wire/WireSuite.scala
- tests/module-unit/core/scholarchain/core/validation/ValidationSuite.scala
(PublicationTeam.v1.json kept untouched.)

COMMANDS RUN: sbt fmt; sbt core/test

TEST RESULTS: `sbt core/test`: pass, 103 passed, 0 failed.

VALIDATION RESULTS:
New API line: `PublicationTeam(workId, year: Option[Int], researcherIds: Vector[String], mentionIds: Vector[String], positions: Vector[Int], teamSize: Int, provenance)`; codec ("PublicationTeam", 2, V2 = Set(2)), readers accept only 2 (v1 gives UnsupportedSchemaVersion, tested).
- Shape: two vectors parallel to researcherIds, not a nested record: smallest change, same style as researcherIds, one flat JSON shape; the validator enforces the alignment.
- Validator adds: mentionIds are mention IDs and distinct; mentionIds and positions sizes equal researcherIds size; positions >= 0 and strictly ascending (author order); existing teamSize and researcherIds rules kept.
- Wire order: recordType, schemaVersion, workId, year, researcherIds, mentionIds, positions, teamSize, provenance.

ASSUMPTIONS: element i is the first mention of researcherIds(i), as J07 already documents; empty team stays invalid (existing rule).

RISKS:
- Consumers to update: hadoop J07 (TeamBuilder and its provenance "<position>:<mentionId>" convention, JOBS.md J07 row), J08 reading the team, TeamJobsSuite; their provenance can drop the packed strings.
- tests/contracts (test-engineer): PublicationTeam.v1.json frozen there plus fixtures-gen script and wireText `.v1.json` break the same way as the pair.
- Track 2 contracts: not affected.
- MODULE.md: PublicationTeam line and field list; schema versions PublicationTeam 2; frozen examples 26 files (v1 kept).

MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: hadoop-engineer (J07, J08), test-engineer (tests/contracts), then `sbt check`.
