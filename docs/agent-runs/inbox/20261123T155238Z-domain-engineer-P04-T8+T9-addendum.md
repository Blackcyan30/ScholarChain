HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: BLOCKED-ON
OWNER: domain-engineer
WORK ORDER: P04-T8+T9 ASCII rules and producer normalization API
FILES CREATED:
- `modules/core/src/main/scala/scholarchain/core/ids/OrcidWorkIdentifiers.scala`
- This addendum to `20261123T154512Z-domain-engineer-P04-T8+T9-addendum.md`
FILES MODIFIED:
- `modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala`
- `tests/module-unit/core/scholarchain/core/ExactLinkRecordsSuite.scala`
COMMANDS RUN: `source toolchain/env.sh`; `sbt -Dsbt.task.cpus=1` with target below;
`scalafmt` and `scalafmt --test` on the three Scala files above.
TEST RESULTS: `core/testOnly scholarchain.core.ExactLinkRecordsSuite`
- Before repair: `Failed: Total 23, Failed 2, Errors 0, Passed 21`.
- After repair: `Passed: Total 24, Failed 0, Errors 0, Passed 24`.
VALIDATION RESULTS:
- `scalafmt --test`: `All files are formatted with scalafmt :)`.
- Focused suite passed v4/v5 fixtures, wire rejection for `%３Ｆ` and `doı`, and
  canonical DOI and arXiv work IDs from the new helper.
ASSUMPTIONS: `OrcidWorkIdentifiers.normalize` returns `Either[Rejection, Normalized]`.
`Normalized` provides `idType`, `value`, and `workId`. Callers enforce relationships.
RISKS: J02 still uses the committed resolver path pending Hadoop integration.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: orchestrator
BLOCKED-ON EVIDENCE: "Focused tests + format, no full aggregate until root assigns."
NEXT GATE: Hadoop integration, locked aggregate, and independent re-review.
