HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), effort per work order default

STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: P04-T1 (shared change, additive)
FILES CREATED:
- modules/core/src/main/scala/scholarchain/core/model/PipelineEnums.scala
- modules/core/src/main/scala/scholarchain/core/model/PipelineRecords.scala
- tests/module-unit/core/scholarchain/core/PipelineRecordsSuite.scala
- tests/module-unit/core/resources/wire/{MatchCandidate,ExactIdentifierKey,RejectRecord}.v1.json
- docs/agent-runs/inbox/20261122T095040Z-domain-engineer-P04-T1-api.md (API, ID formulas, key rules)
FILES MODIFIED:
- modules/core/src/main/scala/scholarchain/core/ids/StableIds.scala (candidate, reject IDs)
- modules/core/src/main/scala/scholarchain/core/validation/Validation.scala (3 validators)
- modules/core/src/main/scala/scholarchain/core/wire/Wire.scala (3 codecs)
- tests/module-unit/core/scholarchain/core/Fixtures.scala, wire/WireSuite.scala (21 to 24 records)
COMMANDS RUN: sbt fmt; source toolchain/env.sh && sbt check
TEST RESULTS: sbt check - pass (core 99 tests, contracts 314, 0 failed)
VALIDATION RESULTS: see -api attachment. Pair rule: leftId < rightId by String.compareTo.
candidate ID has the block key in it (same pair in two blocks = two candidates; phase 5 groups
by leftId,rightId). features is a name-sorted Vector (byte-stable). Extra records: ExactIdentifierKey
(J03 join unit), RejectRecord (J02 reject output); counters are job metrics, not records.
DBLP key regex for P04-T3: ^(?!homepages/)[a-z]+(/[^\s/]+)+$ - the manifest already has exactly this.
OpenAlex: leading zero rejected, regex ^[WASIPFGT][1-9][0-9]*$, manifest already agrees.
ASSUMPTIONS: leftSource/rightSource carried so cross-source pairs audit without a join.
RISKS: stable repository URL is not an ExactIdType (no selected dataset needs it). Notes for
MODULE.md in the -api file; known issue on DBLP/OpenAlex rules is resolved (no mismatch left).
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: P04-T2, P04-T3
