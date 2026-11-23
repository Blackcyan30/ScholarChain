HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: P04-B8 within P04-B12/B11/B8.
FILES CREATED: this report.
FILES MODIFIED:
- modules/hadoop/src/main/scala/scholarchain/hadoop/link/ExactIdentifierJoinJob.scala
- tests/module-unit/hadoop/LinkJobsSuite.scala
COMMANDS RUN: sourced toolchain, scoped `scalafmt`, checks below and Python gzip readback.
TEST RESULTS:
- `hadoop/testOnly scholarchain.hadoop.LinkJobsSuite -- *selected*reject*` failed red.
  Job-name expansion caused warm reuse and a cold URI error.
  Stage expansion changed cold location, reject ID and evidence ID for the same run ID.
- `hadoop/testOnly scholarchain.hadoop.LinkJobsSuite scholarchain.hadoop.GraphExportSuite`
  passed 20, ignored 1, failed 0.
- Locked `sbt -Dsbt.task.cpus=1 check` passed 1,133, ignored 4, failed 1.
  `DblpXmlRecordReaderSuite` hit its 30-second timeout.
  Log `/tmp/scholarchain-p04-j04-static-check.WmBvW4`.
- Same command on the isolated C20 retry passed 1,134, ignored 4, failed 0.
  Log `/tmp/scholarchain-p04-j04-static-retry.K2Hcsy`.
VALIDATION RESULTS:
- `git diff --check` passed.
- Bounded DBLP and gzip readback passed twice.
  J04 shuffled Text pairs by subject then identifier, two reducers per stage.
  Stage counters accepted 55 then 19, with 36 deferred and zero rejects.
  Outputs used `snapshot=dblp.sample/run_id=*/J04-*`.
  Each sample emitted 107 pairs and 264 exports. Max team 8, expansion 28, block 9.
ASSUMPTIONS: Snapshot files and listing policy stay immutable during submission.
RISKS: Module docs should record that J04 index and work selectors reject `${...}`
before cache lookup. Hadoop globs remain supported.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Fresh independent review.
