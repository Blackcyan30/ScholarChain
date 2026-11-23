HARNESS: codex
MODEL: gpt-6.2-sol, high
STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: P04-T10 + P04-T7 locale repair
FILES CREATED: none
FILES MODIFIED:
  modules/hadoop/src/main/scala/scholarchain/hadoop/source/SourceNormalizeJob.scala
  modules/hadoop/src/main/scala/scholarchain/hadoop/export/LocalBoundedPipeline.scala
  tests/module-unit/hadoop/SourceNormalizeJobSuite.scala
COMMANDS RUN: Hadoop scoped scalafmt, testOnly, forked runMain, locked sbt check,
  Python gzip readback and git diff --check.
TEST RESULTS:
  `hadoop/testOnly scholarchain.hadoop.SourceNormalizeJobSuite -- --tests *affiliation*`
  with `-Duser.language=tr -Duser.country=TR` - one failed before, two passed after.
  `sbt -Dsbt.task.cpus=1 check` - 1,166 passed, 3 ignored, 1 failed (P04-B11).
  Approved unchanged retry - 1,167 passed, 3 ignored, 0 failures or errors.
VALIDATION RESULTS:
  `hadoop/Test/runMain scholarchain.hadoop.graphoutput.LocalBoundedPipeline`
  with the four sources from `modules/hadoop/JOBS.md` - Turkish red wrote
  `MENTİONS_WRITTEN=61` and failed on `MENTIONS_WRITTEN=0, lines=61`.
  Turkish and ordinary green - 15 stages each, with 15 cross-locale reuses.
  Python readback - identical counters and 747 J09 rows, including 107 pairs.
  63 directories, 65 gzip parts, 1 J01 reject, 0 J09 rejects.
  Maximum team 8, pair expansion 28, block 28. Scoped `git diff --check` passed.
  Outputs, commands and logs are under `/private/tmp/scholarchain-p04-locale.pATlou`.
ASSUMPTIONS: none
RISKS: Prior outputs with localized counter names require a fresh output base.
  P04-B11 recurred in `job_local456122838_0006`. The preserved first-run log and
  JUnit XML contain the outer exception only. The stock retry passed that test.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent Hadoop re-review.
