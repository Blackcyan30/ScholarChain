HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: BLOCKED-ON
OWNER: domain-engineer
WORK ORDER: P04-T8+T9, second repair
FILES CREATED: this addendum to `20261123T152551Z-domain-engineer-P04-T8+T9.md`
FILES MODIFIED:
- `modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala`
- `tests/module-unit/core/scholarchain/core/ExactLinkRecordsSuite.scala`
COMMANDS RUN: `source toolchain/env.sh`; `sbt -Dsbt.task.cpus=1` with the target below;
`scalafmt` and `scalafmt --test` on the two Scala paths above.
TEST RESULTS: `core/testOnly scholarchain.core.ExactLinkRecordsSuite`
- Before repair: `Failed: Total 21, Failed 3, Errors 0, Passed 18`.
- After repair: `Passed: Total 21, Failed 0, Errors 0, Passed 21`.
VALIDATION RESULTS:
- `scalafmt --test` on both paths: `All files are formatted with scalafmt :)`.
- Focused suite passed wire v4/v5 fixtures, lone-surrogate rejection, and raw,
  percent-escaped, mixed, and bare DOI checks against independently derived IDs.
ASSUMPTIONS: Scope is exact-link evidence validation. The validator checks raw
identifier Unicode and uses the shared resolver rules after encoding supplementary
characters as UTF-8 escapes. The schemas and public API retain their existing shape.
RISKS: Hadoop `OrcidNormalizer` builds `workIds` via `StableIds.workId` on the raw DOI.
That path uses the committed decoder and can still derive `??` from a raw
supplementary resolver URL. A producer-level fix requires separate coordination.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: orchestrator
BLOCKED-ON EVIDENCE: "Focused red/green and scoped formatting only, then send stable
readiness before coordinated aggregate."
NEXT GATE: Coordinated locked `sbt check` and independent re-review.
