HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: BLOCKED-ON
OWNER: domain-engineer
WORK ORDER: P04-T8+T9, P04-B6 and P04-B7.
FILES CREATED:
- `modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala`
- `tests/module-unit/core/scholarchain/core/ExactLinkRecordsSuite.scala`
- `tests/module-unit/core/resources/wire/ExactIndexEntry.v1.json`
- `tests/module-unit/core/resources/wire/ExactIndexEntry.v2.json`
- `tests/module-unit/core/resources/wire/ExactIndexEntry.v3.json`
- `tests/module-unit/core/resources/wire/ExactIndexEntryOrcid.v3.json`
- `tests/module-unit/core/resources/wire/ExactLinkEvidence.v1.json`
- `tests/module-unit/core/resources/wire/ExactLinkEvidence.v2.json`
- `tests/module-unit/core/resources/wire/ExactLinkEvidence.v3.json`
- `tests/module-unit/core/resources/wire/ExactLinkEvidence.v4.json`
- `docs/agent-runs/inbox/20261123T110228Z-domain-engineer-P04-T8+T9-api.md`
FILES MODIFIED: none.
COMMANDS RUN: `source toolchain/env.sh`; `sbt -Dsbt.task.cpus=1 'core/testOnly *ExactLinkRecordsSuite'`.
TEST RESULTS: `core/testOnly *ExactLinkRecordsSuite` - 5 passed, 0 failed.
VALIDATION RESULTS: Before repair the relabeled ORCID snapshot was accepted.
The focused suite now verifies mismatched source, snapshot, profile, put-code,
identifier and relationship, plus v3/v4 wire examples and canonical pair order.
Stable ID formulas remain unchanged and the API attachment describes producer binding.
ASSUMPTIONS: Source records supplied to the producer are themselves authoritative.
RISKS: The untracked draft requires review, producer integration and MODULE.md update.
Full `sbt check` is blocked by the separate P04-B13 J02 regression failures.
MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: hadoop-engineer.
BLOCKED-ON EVIDENCE: `STATUS.md` P04-B13 records the automated screening denial.
NEXT GATE: Fresh review of the v3/v4 draft; integrate only after checks and approval.
