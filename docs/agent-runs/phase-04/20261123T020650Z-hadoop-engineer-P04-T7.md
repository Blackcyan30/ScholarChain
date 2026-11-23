HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: P04-T7, P04-B2 and P04-B4.
FILES CREATED:
- `modules/hadoop/src/main/scala/scholarchain/hadoop/source/` six Scala files.
- `tests/module-unit/hadoop/SourceNormalizeJobSuite.scala`.
- `tests/module-unit/hadoop/scholarchain/hadoop/source/` three Scala files.
FILES MODIFIED: `modules/hadoop/JOBS.md`, J02 section only.
COMMANDS RUN: Scoped sbt scalafmt, focused test, `sbt check`.
TEST RESULTS:
- `sbt 'hadoop/testOnly *SourceNormalizeJobSuite *WholeFileReaderSuite'` - 11 passed.
- `sbt check` - failed with 30-second timeouts in `DblpXmlRecordReaderSuite` and
  `GraphExportSuite`; 100 Hadoop tests passed, 2 failed, 3 ignored.
- `sbt -Dsbt.task.cpus=1 check` - PASS, 10 project test runs passed, Hadoop 102 passed,
  3 ignored.
VALIDATION RESULTS:
- Focused tests exercise real LocalJobRunner source jobs and versioned rejects for bad
  gzip CRC and oversize profiles; filesystem failure propagation has a unit test.
- The real ORCID profile `0000-0001-7348-5625` yields a source-bound author observation
  and DOI assertion `10.1145/2463209.2488788` with relationship `self`.
  The OpenAlex sample observation `A5062800747` retains the same ORCID.
  These are source observations, not a completed J04 author match.
- Sample J02 output used zero reducers; ORCID input 3, accepted 3, rejected 0,
  assertions 38. Other samples accepted 20 OpenAlex works, 3 OpenAlex authors and
  20 Crossref works. Output paths and remaining counters appear in the test output.
ASSUMPTIONS: Configured maximum profile size is at most 64 MiB; default is 16 MiB.
RISKS: Fresh review and J04 linkage remain pending. `JOBS.md` also has an unrelated
  parked J09/driver hunk; stage only the J02 hunk. `MODULE.md` needs the J02 API.
MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: none.
NEXT GATE: Fresh P04-T7 code review; commit only its named files and J02 hunk.
