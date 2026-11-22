HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), standard tier

STATUS: COMPLETE (core green; whole-build `sbt check` is red only because modules/hadoop J08 and tests/contracts must follow, see RISKS)
OWNER: domain-engineer
WORK ORDER: P04-T6a, typed author position and mention ID on CoauthorPairCandidate

FILES CREATED:
- tests/module-unit/core/resources/wire/CoauthorPairCandidate.v2.json (frozen v2 example)
- this report

FILES MODIFIED:
- modules/core/src/main/scala/scholarchain/core/model/Records.scala
- modules/core/src/main/scala/scholarchain/core/validation/Validation.scala
- modules/core/src/main/scala/scholarchain/core/wire/Wire.scala
- tests/module-unit/core/scholarchain/core/Fixtures.scala
- tests/module-unit/core/scholarchain/core/wire/WireSuite.scala
- tests/module-unit/core/scholarchain/core/validation/ValidationSuite.scala
(CoauthorPairCandidate.v1.json is kept untouched as history.)

COMMANDS RUN:
- sbt fmt
- sbt check
- sbt core/test

TEST RESULTS:
- `sbt core/test`: pass, 101 passed, 0 failed.
- `sbt check`: FAIL at compile of modules/hadoop CoauthorPairExpansionJob.scala:189 (missing mentionIdA); expected, hadoop is not mine and is switched in the next task. Not retried.

VALIDATION RESULTS:
New public API (Records.scala):
`CoauthorPairCandidate(researcherA, researcherB, workId, year: Option[Int], mentionIdA: String, positionA: Int, mentionIdB: String, positionB: Int, provenance)`.
- Choice: schema v2 of the same record, not a new record. Same meaning and key, one fewer record to join, and a v1 pair carries no mention or position, so none can be derived.
- `RecordCodec[CoauthorPairCandidate]` = ("CoauthorPairCandidate", 2, `RecordCodec.V2 = Set(2)`). Readers accept only v2; v1 gives `UnsupportedSchemaVersion("CoauthorPairCandidate", 1, Set(2))` (tested). No v1 data was ever released.
- Canonicalization: researcherA < researcherB by String order (`canonicalPair`); mentionIdX and positionX belong to researcherX and swap with it, never follow author order.
- Validator adds: mentionIdA/B are mention IDs (MalformedId); positions >= 0 (Range); mentionIds distinct and positions distinct (Consistency); existing PairOrder and work/provenance rules unchanged.
- Wire field order: recordType, schemaVersion, researcherA, researcherB, workId, year, mentionIdA, positionA, mentionIdB, positionB, provenance.
- Golden: CoauthorPairCandidate.v2.json; Fixtures/Samples use it (goldenResource follows codec version).

ASSUMPTIONS:
- Positions on one work are distinct, so equal positions are rejected.
- Mention ID is not recomputed (needs the source record ID, unavailable in the pair).

RISKS:
- Consumers broken until updated: modules/hadoop J08 (CoauthorPairExpansionJob.scala:189, tests/module-unit/hadoop/TeamJobsSuite, JOBS.md J08 row, which hadoop-engineer/doc own).
- tests/contracts (test-engineer, not edited): resources/wire/CoauthorPairCandidate.v1.json is a frozen fixture and ContractSupport.wireText reads `$name.v1.json` for every family, so WireContractSuite decodes it with the v2 codec and fails. Needs a v2 fixture (also regenerate via fixtures-gen/make_wire_fixtures.py, which builds the record without the new fields) and a version-aware wireText; RejectionContractSuite mutates this record and follows.
- Track 2 contracts: not affected (consumes only phase 6 exports, not pair candidates).
- Not done: PublicationTeam still carries positions in provenance ("<position>:<mentionId>"); same hidden-encoding issue, left alone (out of scope), could be a later v2.
- MODULE.md notes (documentation-engineer): CoauthorPairCandidate record line and field list; "21 givens, V1" now also V2; schema versions: CoauthorPairCandidate 2; frozen examples 25 files (v1 kept).

MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: hadoop-engineer switches J08 (and its suite, JOBS.md), test-engineer updates tests/contracts; then `sbt check`.
