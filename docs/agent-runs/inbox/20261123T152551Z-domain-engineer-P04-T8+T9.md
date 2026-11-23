HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: BLOCKED-ON
OWNER: domain-engineer
WORK ORDER: P04-T8+T9
FILES CREATED:
- `modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala`
- `tests/module-unit/core/scholarchain/core/ExactLinkRecordsSuite.scala`
- Under `tests/module-unit/core/resources/wire/`:
  - `ExactIndexEntry.v1.json`, `ExactIndexEntry.v2.json`, `ExactIndexEntry.v3.json`
  - `ExactIndexEntry.v4.json`, `ExactIndexEntryMention.v4.json`
  - `ExactIndexEntryOrcid.v3.json`, `ExactIndexEntryOrcid.v4.json`
  - `ExactLinkEvidence.v1.json`, `ExactLinkEvidence.v2.json`, `ExactLinkEvidence.v3.json`
  - `ExactLinkEvidence.v4.json`, `ExactLinkEvidence.v5.json`
FILES MODIFIED: none tracked
COMMANDS RUN: `source toolchain/env.sh` and `sbt -Dsbt.task.cpus=1` with the target below.
`scalafmt --test` on the two Scala paths above.
TEST RESULTS: `core/testOnly scholarchain.core.ExactLinkRecordsSuite`
- Draft reproduction: `Failed: Total 10, Failed 4, Errors 0, Passed 6`.
- Final: `Passed: Total 13, Failed 0, Errors 0, Passed 13`.
VALIDATION RESULTS:
- Focused suite passed wire v4/v5, frozen ID formulas, pair order, and source binding.
- Scoped formatting: `All files are formatted with scalafmt :)`
ASSUMPTIONS: Exact evidence requires one native source key, as committed J04 does.
Work subjects use native IDs and mentions carry their zero-based positions.
RISKS: J03, J04 and Phase 5 consumers still use the existing `ExactIdentifierKey` v1.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: orchestrator
BLOCKED-ON EVIDENCE: "Hadoop driver source is still evolving, so no aggregate yet."
NEXT GATE: Coordinated locked `sbt check` and independent review.
