HARNESS: claude-code
MODEL: claude-sonnet-5-5 (standard tier, default effort)

STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: P04-T6d, fix the flaky DblpExtractJobSuite timeout (group 4B)
FILES CREATED: none
FILES MODIFIED: tests/module-unit/hadoop/HadoopTestSupport.scala, tests/module-unit/hadoop/DblpExtractJobSuite.scala
COMMANDS RUN: source toolchain/env.sh && sbt "hadoop/testOnly ..." (reproduce, profile), sbt check x9 (3 consecutive green after each of the last two edits, plus 3 mid-way)
TEST RESULTS:
- sbt check x3 after the final change - pass x3 (all [success])
- DblpExtractJobSuite 10.8s / 6.1s / 9.8s, TeamJobsSuite 11.8s / 7.5s / 11.3s (was 42s alone, 74-83s under load)
VALIDATION RESULTS:
- Reproduced: DblpExtractJobSuite alone took 42s (over munit's 30s default), TeamJobsSuite 74s.
- Root cause: Job.waitForCompletion(false) polls with mapreduce.client.completion.pollinterval, default 5000 ms. Each tiny LocalJobRunner job lasted a multiple of 5s; the split-size test runs 2 extra jobs, so it sat near 30s and crossed it under CPU load. Not a shared-state bug.
- Shared state check: the suites use unique temp dirs and random LocalJobRunner job ids, so no collision. But hadoop.tmp.dir and the staging root defaulted to the shared /tmp/hadoop-<user>, and the FileSystem cache is JVM-wide. localConf now sets per-job hadoop.tmp.dir, mapreduce.jobtracker.staging.root.dir and disables the file FS cache.
- Fix: completion.pollinterval = 50 ms in localConf. Timeout not raised.
- The split-size test used 200 and 37 byte splits on a 12.6 KB file (about 340 map tasks); now 1500 and 301 (9 and 42 splits, still multi-split and off record boundaries). Boundary coverage at tiny splits stays in DblpXmlRecordReaderSuite.
ASSUMPTIONS: the production driver keeps the 5s default (harmless on EMR); only the test conf changes.
RISKS: the production job drivers are untouched. Note for MODULE.md: tests must lower mapreduce.client.completion.pollinterval for LocalJobRunner, and no build.sbt change is needed.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: reviewer
