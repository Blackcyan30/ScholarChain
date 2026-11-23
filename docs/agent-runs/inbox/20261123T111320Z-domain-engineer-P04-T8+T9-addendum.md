HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: BLOCKED-ON
OWNER: domain-engineer
WORK ORDER: P04-T8+T9 review repairs.
FILES CREATED: this addendum.
FILES MODIFIED: `modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala`,
`tests/module-unit/core/scholarchain/core/ExactLinkRecordsSuite.scala`.
COMMANDS RUN: `source toolchain/env.sh`; `sbt -Dsbt.task.cpus=1 'core/testOnly *ExactLinkRecordsSuite'`.
TEST RESULTS: `core/testOnly *ExactLinkRecordsSuite` - 6 passed, 0 failed.
VALIDATION RESULTS: Native ORCID, OpenAlex, S2, Crossref and arXiv keys must match
their source subject's native key; cross-source identifier types remain allowed.
Semantic Scholar snapshots use the producer's `snapshot:s2:` prefix.
Tests reject mismatched ORCID and OpenAlex native keys, accept a cross-source DOI,
and validate the canonical S2 snapshot. Wire schemas and ID formulas are unchanged.
ASSUMPTIONS: Producers supply validated source records and source provenance.
RISKS: The existing uncommitted v3/v4 draft awaits fresh review and integration.
Full `sbt check` remains blocked by P04-B13 and is outside this work order.
MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: hadoop-engineer.
BLOCKED-ON EVIDENCE: `STATUS.md` P04-B13 records the automated screening denial.
NEXT GATE: Fresh scoped re-review, then full check after J02 is repaired.
