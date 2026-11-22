HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: P04-T7b
FILES CREATED: modules/core/src/main/scala/scholarchain/core/model/SourceWorkMetadata.scala;
tests/module-unit/core/scholarchain/core/SourceWorkMetadataSuite.scala;
tests/module-unit/core/resources/wire/SourceWorkMetadata.v1.json; this report.
FILES MODIFIED: none
COMMANDS RUN: rg, pwd, git branch --show-current, cat, sed, head, date -u,
git status --short; source toolchain/env.sh && sbt 'core/testOnly *SourceWorkMetadataSuite';
source toolchain/env.sh && sbt check.
TEST RESULTS: focused test - PASS: 1 test; sbt check - PASS: 106 core, 55 Hadoop,
708 contracts; 0 failures.
VALIDATION RESULTS: sbt check - PASS: frozen v1 round trip, version rejection,
source key, work ID, snapshot, provenance, identifier and topic validation; OpenAlex
sample confirms MAG and topic values.
Sample serialized record: tests/module-unit/core/resources/wire/SourceWorkMetadata.v1.json.
Stable ID: existing StableIds.workId(source, sourceRecordId); no new ID formula.
Pair canonicalization and configuration precedence unchanged.
ASSUMPTIONS: abstractText is optional inline content; its fixture text is synthetic.
RISKS: MODULE.md needs the new v1 API, including optional abstractText and the
source-derived work ID requirement; no producer integration was in this task.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: independent review; route API to J02 and documentation-engineer.
