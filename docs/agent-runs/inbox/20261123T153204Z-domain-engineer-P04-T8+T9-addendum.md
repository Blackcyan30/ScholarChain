HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: BLOCKED-ON
OWNER: domain-engineer
WORK ORDER: P04-T8+T9
FILES CREATED: this addendum to `20261123T152551Z-domain-engineer-P04-T8+T9.md`
FILES MODIFIED:
- `modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala`
- `tests/module-unit/core/scholarchain/core/ExactLinkRecordsSuite.scala`
COMMANDS RUN: `source toolchain/env.sh` and `sbt -Dsbt.task.cpus=1` with the target below.
`scalafmt --test` on the two Scala paths above.
TEST RESULTS: `core/testOnly scholarchain.core.ExactLinkRecordsSuite`
- Before repair: `Failed: Total 17, Failed 4, Errors 0, Passed 13`.
- After repair: `Passed: Total 17, Failed 0, Errors 0, Passed 17`.
VALIDATION RESULTS:
- Focused suite rejected the DOI `10.1234/\uD800` with the literal `?` ID
  `evidence:7b17ba46d492323695d2dc22d13d4281`.
- The suite also rejected malformed mention source keys and link policies before
  hashing, preserved valid supplementary characters, and matched wire v4/v5 fixtures.
- Scoped formatting: `All files are formatted with scalafmt :)`
ASSUMPTIONS: Reused the existing hash-field predicate for the additive exact records.
RISKS: The repository-wide validation is pending alongside P04-T10.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: hadoop-engineer
BLOCKED-ON EVIDENCE: "Aggregate assigned to the Hadoop owner after their bounded CLI."
NEXT GATE: P04-T10 and coordinated locked `sbt check`, then independent re-review.
