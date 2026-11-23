HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: P04-T7, shard identity and ORCID encoding repair
FILES CREATED: this report
FILES MODIFIED:
  modules/hadoop/src/main/scala/scholarchain/hadoop/source/SourceNormalizeJob.scala
  modules/hadoop/src/main/scala/scholarchain/hadoop/source/WholeFileInputFormat.scala
  tests/module-unit/hadoop/SourceNormalizeJobSuite.scala
  modules/hadoop/JOBS.md (J02 hunk)
COMMANDS RUN: Sourced `toolchain/env.sh` for sbt and released the C20 lock twice.
TEST RESULTS: `sbt -Dsbt.task.cpus=1 'hadoop/testOnly *SourceNormalizeJobSuite --
  --tests *same*immutable*snapshot* --tests *malformed*UTF-8*'` - 2 expected failures.
  `sbt -Dsbt.task.cpus=1 'hadoop/testOnly *SourceNormalizeJobSuite *WholeFileReaderSuite
  *OpenAlexNormalizerSuite *OrcidNormalizerSuite'` - 25 passed.
  `sbt -Dsbt.task.cpus=1 check` - 1,127 passed, 6 ignored, 3 MUnit timeouts in DBLP
  reader, link and graph export suites (`/tmp/scholarchain-p04-t7-check.RIke12`).
  Same command, isolated retry - 1,130 passed, 6 ignored, 0 failures
  (`/tmp/scholarchain-p04-t7-retry.Eg4kJg`).
VALIDATION RESULTS: Aggregate retry - J02 samples accepted 46 with 0 rejects.
  The invalid UTF-8 fixture yielded 1 accepted, 1 malformed and 1 versioned reject.
  Qualified selectors distinguish runs and appear in the validated manifest.
  J02 mapper, reducer and output path contracts are in `modules/hadoop/JOBS.md`.
  Bounded sample comparison passed with 264 accepted and 0 J09 rejects per run.
  Gzip output inspection found maximum team 8, pair expansion 28 and block size 9.
ASSUMPTIONS: Selected files and glob membership are immutable within a snapshot.
RISKS: Existing J02 inputs compute new run IDs after adding the selector.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Fresh independent J02 review.
