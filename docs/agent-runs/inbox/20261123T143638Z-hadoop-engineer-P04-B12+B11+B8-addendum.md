HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: P04-B12/B11/B8, first repair after
`20261123T142447Z-hadoop-engineer-P04-B12+B11+B8.md`.
FILES CREATED: this addendum and its `-contract.md` attachment.
FILES MODIFIED:
- `modules/hadoop/src/main/scala/scholarchain/hadoop/link/ExactIdentifierJoinJob.scala`.
- `tests/module-unit/hadoop/LinkJobsSuite.scala`.
COMMANDS RUN: `source toolchain/env.sh`, sbt checks below, scoped `scalafmt`,
`git diff --check`, Python Hadoop counter readback.
TEST RESULTS:
- `hadoop / testOnly scholarchain.hadoop.LinkJobsSuite -- *verified*` - expected red.
  Fresh overlap ran and wrote one candidate. Warm overlap skipped and reused two.
- `hadoop / testOnly` for LinkJobsSuite and DblpExtractJobSuite - 19 passed.
- `hadoop / scalafmtCheck` and `hadoop / Test / scalafmtCheck` - passed.
- Locked `sbt -Dsbt.task.cpus=1 check` - 1,133 passed, 4 ignored, 0 failures.
  Phase4HadoopSuite passed 6. No retry.
VALIDATION RESULTS: Fresh and warm overlaps were refused before output reuse.
Disjoint selectors produced one work and one researcher candidate.
The contract attachment records the exact counters, inventory behavior and replay.
ASSUMPTIONS: The fingerprinted input files and Hadoop expansion stay immutable across
the metadata check, cache lookup and job submission.
RISKS: B11 did not recur and remains open.
Alias identity was tested with LocalJobRunner.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: independent re-review.
