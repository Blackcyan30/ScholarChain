HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE
OWNER: dependency-updater
WORK ORDER: C24 Step 7, P06-B2 preparation
FILES CREATED: this report
FILES MODIFIED: none
COMMANDS RUN: `rg` on POMs, `shasum -a 256`, `python3 -B` jar and trace audit,
  `git diff --exit-code -- build.sbt project/Versions.scala`, WebFetch
TEST RESULTS: none
VALIDATION RESULTS:
- POMs verified. Spark core/SQL request Scala library and reflect 2.13.17 and
  Hadoop 3.4.2. Scala 3.3.9 requests scala-library 2.13.18.
- SHA-256 matches P06-B2 handoff. The assembly includes Scala 3, Scala library
  2.13.18 and uPickle. Spark, Hadoop and scala-reflect classes are absent.
- Trace audit passed. All 1,140 Scala library and 960 reflect class loads used
  external 2.13.17. The earlier local probe put those jars first.
- `git diff --exit-code -- build.sbt project/Versions.scala` passed.
- Propose only `Versions.spark` 3.5.9 to 4.1.3 for [EMR 8.2.0][emr].
  Upstream latest is 4.3.0, with 4.1.4 carrying newer security fixes.
  [Releases][releases], [advisories][security], [SQL migration][sql].
ASSUMPTIONS: Keep runtime-first loading. Build-engineer owns a Spark-only Scala
  library exclusion if provider-only packaging is required or runtime shadowing
  is observed. A global Scala override would affect unrelated modules.
RISKS: Aggregate and managed runtime remain unverified for the proposed pin.
MANUAL ACTION REQUIRED: Major Provided upgrade requires the human decision.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: After Phase 5 and aggregate-failure disposition, queue:
  `scripts/locked-check.sh sparkAnalytics/test`
  `scripts/locked-check.sh check`
  `scripts/locked-check.sh sparkAnalytics/assembly`
  Build from the reviewed SHA. Hash the jar and replay [P06-B2][probe] with Spark
  4.1.3, Scala library/reflect 2.13.17, class origins and independent hash readback.

[emr]: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark820-release.html
[releases]: https://spark.apache.org/downloads.html
[security]: https://spark.apache.org/security.html
[sql]: https://spark.apache.org/docs/4.1.3/sql-migration-guide.html
[probe]: 20261124T022538Z-build-engineer-P06-B2-inventory-bridge-handoff.md
