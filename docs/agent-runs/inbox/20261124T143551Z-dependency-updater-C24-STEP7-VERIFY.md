HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: BLOCKED-ON
OWNER: dependency-updater
WORK ORDER: C24-STEP7-VERIFY
FILES CREATED: this report
FILES MODIFIED: none
COMMANDS RUN: queued command below, `git diff`, `git rev-parse`, `git hash-object`,
  `stat`, `shasum -a 256`, `cmp`, `python3 -I -B` SHA-256, `unzip`, `rg`, `curl`, WebFetch.
TEST RESULTS:
- `scripts/locked-check.sh 'sparkAnalytics/test' 'sparkAnalytics/assembly' check`
  exited 0. Focused 25/25. Assembly passed. Check passed 1,424, ignored 3, failed 0.
  `markTestRun` passed for 10 projects. `stat` verified 2026-11-24T08:35:44-0600.
VALIDATION RESULTS:
- `git diff --check -- project/Versions.scala` passed. Human pin 3.5.9 to 4.1.3
  aligns with EMR Spark 8.2.0. HEAD `02ee268e8dd9ae9ecb1d80bdbd190d645c12764b`.
- `shasum -a 256` and Python matched per artifact. `cmp` differed at byte 7585450.
  Worktree assembly includes P11 producer bytecode, confirmed by `unzip -l`.
  `target/jobs/sparkAnalytics-0.1.0-SNAPSHOT.jar`
  `d87a01d3d35e65cb80bfed43990fab9c02d3f6eb45d01fcfaa730a830ea9cdfd`
  `target/c24-p05-aggregate/target/jobs/sparkAnalytics-0.1.0-SNAPSHOT.jar`
  `74a923768c7e342268adf79d71d2809359dd2def35e13aa2bc7d47523188312f`
- Maven and compile classpath verified `spark-sql_2.13:4.1.3` and Scala 2.13.18.
  EMR 8.2.0 documents Spark 4.1.3-amzn-0 and Scala 2.13.17. [AWS][emr]
  Upstream 4.3.0 is newer. 4.1.4 carries security fixes. [Apache][release]
ASSUMPTIONS: none
RISKS: Legacy EMR 7.14.0 workflow selects Spark 3.5.8-amzn-0 and Scala 2.12.18.
  Managed loading remains unverified. [AWS][legacy]
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: orchestrator
BLOCKED-ON EVIDENCE: Role entry says `create any other file` under `Must never`.
  Section 2 grants `orchestrator                allow    target/**`.
NEXT GATE: Archive exact HEAD plus pin alone, queue the same targets, then C22 review.

[emr]: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark820-release.html
[legacy]: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-7140-release.html
[release]: https://spark.apache.org/releases/spark-release-4-1-4.html
