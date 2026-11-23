HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: BLOCKED-ON
OWNER: hadoop-engineer
WORK ORDER: P04-T7, first review repair
FILES CREATED: none
FILES MODIFIED:
  `modules/hadoop/src/main/scala/scholarchain/hadoop/source/SourceNormalizeJob.scala`
  `tests/module-unit/hadoop/SourceNormalizeJobSuite.scala`
  `modules/hadoop/JOBS.md` (J02 hunk only)
COMMANDS RUN: Sourced `toolchain/env.sh` for sbt and released the shared lock.
TEST RESULTS: `sbt -Dsbt.task.cpus=1 'hadoop/testOnly *SourceNormalizeJobSuite --
  *declared*'` before the fix - 1 failed, with `10.1234/old` in the output.
  `sbt -Dsbt.task.cpus=1 'hadoop/testOnly *SourceNormalizeJobSuite
  *WholeFileReaderSuite *OpenAlexNormalizerSuite *OrcidNormalizerSuite'` - 23 passed.
  `sbt -Dsbt.task.cpus=1 check` - failed, with one entity-resolution assertion and two
  Hadoop timeouts in DblpXmlRecordReaderSuite and GraphExportSuite.
  Isolated retry under lock using `sbt -Dsbt.task.cpus=1 'hadoop/testOnly
  *DblpXmlRecordReaderSuite -- *two-way*' 'hadoop/testOnly *GraphExportSuite --
  *empty*pairs*'` - both passed, one test per suite.
VALIDATION RESULTS: Focused MapReduce - pass. The two declared glob matches produced
  2 accepted rows and 0 rejects, with the declared snapshot provenance.
  The inherited file previously produced a third accepted row.
  Across both checks, four sample jobs produced equal logical outputs.
  Bounded DBLP comparison in `check` - pass, 264 accepted J09 rows per run.
ASSUMPTIONS: none
RISKS: J02 awaits review and a green aggregate check.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: entity-resolution-engineer
BLOCKED-ON EVIDENCE: `ResolutionBatchSuite` failed
  `a completed J06 partition must contain the number of rows its counters report`.
  `failures: Vector[Option[String]] = Vector(None, None)`.
NEXT GATE: Review J02 and obtain a green aggregate check after the entity repair.
