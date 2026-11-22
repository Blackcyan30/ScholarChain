HARNESS: codex
MODEL: gpt-6.2-sol, reasoning effort high

STATUS: COMPLETE
OWNER: spark-engineer
WORK ORDER: Addendum to `20261122T142414Z-spark-engineer-P05-T1.md`.
FILES CREATED: `20261122T142721Z-spark-engineer-P05-T1-addendum.md`
FILES MODIFIED: none
COMMANDS RUN: `curl -fsSL` (Spark 3.5.9 build guide and tagged scripts).
TEST RESULTS: none
VALIDATION RESULTS:
- `bash -n <corrected invocation>` - PASS, Bash syntax.
- `curl -fsSL <Spark 3.5.9 build guide and tag>` - PASS, both sequences change the
  Scala binary suffix before setting the profile.

Replace the build invocation in `20261122T142414Z-spark-engineer-P05-T1-analysis.md`
with this sequence from the root of a fresh, verified Spark `v3.5.9` source tree.
The first script switches the POM artifact IDs and Scala-conditioned dependencies.
The distribution build then enables the Scala 2.13 and Hadoop-provided YARN profiles.

```bash
./dev/change-scala-version.sh 2.13 && \
  ./dev/make-distribution.sh --name scholarchain --tgz \
    -Pyarn -Pscala-2.13 -Phadoop-provided \
    -Dhadoop.version=3.4.2 -Dscala.version=2.13.18
```

[Spark 3.5.9 build guide][guide], [Scala switch script][switch],
[Apache release build][release], [Distribution builder][distribution].

ASSUMPTIONS: A clean upstream source tree and Linux runner with Java 17.
RISKS: Bash syntax and upstream sources were checked. The build and EMR run are pending.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Review the correction and retain the Phase 6 validation plan.

[guide]: https://spark.apache.org/docs/3.5.9/building-spark.html#change-scala-version
[switch]: https://github.com/apache/spark/blob/v3.5.9/dev/change-scala-version.sh
[release]:
  https://github.com/apache/spark/blob/v3.5.9/dev/create-release/release-build.sh
[distribution]:
  https://github.com/apache/spark/blob/v3.5.9/dev/make-distribution.sh
