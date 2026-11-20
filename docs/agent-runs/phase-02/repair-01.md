# Phase 02 repair round 1

## What started the round

The fresh code-reviewer (T8, `review-report.md`) returned REQUEST_CHANGES with two
MAJOR and seven MINOR findings.

## Routing (orchestrator, 2026-11-20 05:07 CST)

| Finding | Severity | Owner | Where it is handled |
|---|---|---|---|
| 1 black-box base-folder sources and target/ in the test root | MAJOR | build-engineer | this round |
| 2 no target JVM pin; env surface claim wrong | MAJOR | build-engineer | this round |
| 3 `check` runs tests twice | MINOR | build-engineer | this round |
| 4 app.jar writable by the runtime user | MINOR | build-engineer | this round |
| 5 `MergeStrategy.first` fallback | MINOR | build-engineer | this round |
| 6 stale LEDGER.md and STATUS.md text | MINOR | toolchain-engineer, documentation-engineer | LEDGER.md this round; STATUS.md in T9 |
| 7 STATUS.md packageJobs text; services jar in target/jobs | MINOR | documentation-engineer, build-engineer | jar path this round; text in T9 |
| 8 Docker base pin missing from the Versions.scala header | MINOR | build-engineer | this round |
| 9 no automated test of the build's own behaviour | MINOR | test-engineer | after this round, before re-review |

The repair briefs are the reviewer's, verbatim, in `review-report.md`.

## Fix reports

### toolchain-engineer (finding 6, LEDGER.md half)

Full report: `step-15-toolchain-engineer-report.md`.
STATUS: COMPLETE.

### build-engineer (findings 1 to 5, 8 and the jar note in 7)

The first build-engineer was stopped by the human by accident at about 05:13 CST with
partial edits and no report.
A fresh build-engineer finished the same work order from the files on disk.
Its report, verbatim:

```text
HARNESS: claude-code
MODEL: sonnet (standard tier, default effort)

STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: phase 02, repair loop round 1, review findings 1-5, 8 and the note in 7 (resumed)

FILES CREATED: none
FILES MODIFIED:
- /home/talha/dev/ScholarChain/docker/services/Dockerfile (this session: finding 4)
- Already edited by the stopped agent. I read them, verified them and left them unchanged:
  /home/talha/dev/ScholarChain/build.sbt and /home/talha/dev/ScholarChain/project/Versions.scala

COMMANDS RUN (all successful output observed):
- Scratch copy at /tmp/claude-1000/-home-talha-dev-ScholarChain/21fb69bc-424d-4cfa-bddc-83fa4efc5c53/scratchpad/r
  (all scratch proofs ran in that copy):
  - `sbt -batch check` with a top-level MUnit suite in tests/contracts/ plus a bad .scala
    under tests/contracts/target/
  - the same with a failing assertion
  - `core/compile` with the system JDK 25, no env.sh
  - `core/compile` with the pinned JDK 17 and a Java 21 API call
- Repo (after `source toolchain/env.sh`):
  - `sbt clean Test/compile`
  - `sbt check`
  - `sbt packageJobs services/assembly`
  - `sbt dockerLocal`
  - `unzip -l` on every jar

TEST RESULTS:
- Repo `sbt check`: green, "markTestRun: 10 project test runs passed".
- Marker mtime before: 05:13:42.289. After: 05:15:47.546.
- Scratch, passing top-level suite: "Passed: Total 1, Failed 0", so it ran exactly once.
- Scratch, failing MUnit test: "Failed: Total 1, Failed 1". The marker stayed at its
  pre-set 2020 mtime.

VALIDATION RESULTS, by finding:
1. PROVEN.
   - `sourcesInBase := false` is in `testRootSettings`, so it covers both modules and
     the black-box projects.
   - Black-box output goes to `target/tests/<folder>` and `Compile / unmanagedSourceDirectories`
     is `Nil`.
   - Scratch evidence: a `TopSuite.scala` directly in tests/contracts/ compiled and ran.
     `tests/contracts/target/scala-3.3.9/x/Bad.scala` (not valid Scala) was not compiled
     and not format-checked.
   - A stale `target` under the test root is also excluded by the filter.
2. PARTLY PROVEN. I could not reproduce the exact expected outputs on JDK 25.
   - Pins: `Versions.jvmRelease = "17"`; scalac `-release 17`; javac `--release 17`,
     compile-scoped for Compile and Test; a fail-fast at load.
   - Header: the environment input surface is rewritten truthfully (see the list below).
   - JDK 25 with no env.sh: the system JDK 25 (/usr/lib/jvm/java-25-openjdk-amd64) has no
     `lib/ct.sym`, so the fail-fast stops the build at load. The message is "JDK 25 ...
     cannot enforce --release 17 (too old, or no lib/ct.sym); run `source toolchain/env.sh`
     ...". So no `getFirst` compile error or class version 61 appeared on that JDK.
   - No JDK with `ct.sym` and a version above 17 exists on this machine, so
     `--release` enforcement on a newer JDK is unproven here.
   - JDK 17 (env.sh): `l.getFirst` gives "value getFirst is not a member of
     java.util.List[Int]". The Java file's class version is 61, checked with od.
     Both of those would also hold with no `--release` flag on JDK 17, so they do not
     test the flag.
3. DONE. The alias is `scalafmtCheckAll; scalafmtSbtCheck; compile; Test/compile;
   markTestRun`. Tests run once. The comment says check runs the tests via markTestRun.
   Marker proven on a pass and on a real MUnit failure (see TEST RESULTS).
4. DONE. `COPY --chown=0:0 --chmod=0644 app.jar ...`; comment rewritten to say the jar is
   explicitly root-owned and 0644. NOT verified by a docker build, because there is no
   docker here. `--chmod` on COPY needs BuildKit, which is the default in current Docker.
5. DONE. The fallback is the plugin default, `old(x)`. Every jar has 0
   org/apache/spark and 0 org/apache/hadoop entries.
   - Jars in target/jobs: entityResolution-0.1.0-SNAPSHOT.jar 8726389 bytes,
     hadoop-0.1.0-SNAPSHOT.jar 8726382 bytes, sparkAnalytics-0.1.0-SNAPSHOT.jar 8726390
     bytes.
   - target/services/services-0.1.0-SNAPSHOT.jar: 9660557 bytes.
6. (finding 8) DONE. The "Other pins" header in project/Versions.scala names "Docker base
   image tag and digest: docker/services/Dockerfile (FROM line)". The tag and digest
   themselves stay once, in the Dockerfile. Your list calls this item 6 but the review
   calls it finding 8.
7. DONE (note only). The services jar goes to target/services/. dockerLocal copies the
   `assembly` result, so it needs no path change. `sbt dockerLocal` still fails cleanly
   without docker: "dockerLocal needs the docker CLI on PATH and a running daemon ...
   Nothing was built." The image build itself was not exercised.

Version ledger (project/Versions.scala): scala3 3.3.9; jvmRelease 17; hadoop 3.4.1;
spark 3.5.9; upickle 4.4.3; munit 1.3.6; slf4j 2.0.20; logback 1.5.38;
pluginSbtScalafmt 2.6.2; pluginSbtAssembly 2.5.0. sbt 1.13.1 is in build.properties.

Module graph: core -> none; hadoop, entityResolution, sparkAnalytics, storage -> core;
rag -> core, storage; services -> core, rag, storage; contractTests and
adversarialTests -> all modules (test-only); root aggregates everything. No cycles.

Environment input surface for the human (new and documented in the build.sbt header):
- Ledger value: `Versions.jvmRelease = "17"`.
- JAVA_HOME and PATH, set by toolchain/env.sh, which pick the JDK sbt runs on.
- DOCKER_HOST and DOCKER_CONTEXT, read by the docker CLI itself and only for `dockerLocal`.
- The build reads no other environment variable.

Plugins: none added this round.

ASSUMPTIONS:
- A JDK older than 17, or one without ct.sym, should stop the build. That is why the
  system OpenJDK 25 is refused.

RISKS:
- Item 2 on JDK 25 behaves differently from your expectation: the build refuses to load
  there instead of compiling with a `getFirst` error. This is stricter. A machine
  with a full JDK 21+ that has ct.sym would load and enforce `--release 17`, but I could
  not test that here.
- Stale, git-ignored `tests/contracts/target` and `tests/adversarial/target` folders from
  the old layout remain. They sit in test-engineer's territory, which I must not touch.
  They are harmless now, because they are excluded and output moved. `sbt clean` does
  not remove them, and the human or test-engineer can delete them.
- The Spark/Scala 2.12 vs 2.13 issue is untouched (open human decision).
- I did not touch toolchain/** or STATUS.md.
- Not changed: finding 6 and finding 7's STATUS.md text (other owners), and finding 9
  (no automated test of build behaviour; the manual scratch evidence above stands in).

MANUAL ACTION REQUIRED: the human should see the environment input surface above at the
phase report.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer fresh re-review of findings 1-5 and 8, then the human gate.
```

## Rerun evidence (orchestrator)

- 2026-11-20 05:16 CST, `source toolchain/env.sh && sbt -batch check`: no error lines,
  `[info] markTestRun: 10 project test runs passed, touched .../.claude/.last-test-run`,
  marker mtime `2026-11-20 05:16:35`.
- `build.sbt` 281-282: `check` = `scalafmtCheckAll; scalafmtSbtCheck; compile;
  Test/compile; markTestRun`.
- `docker/services/Dockerfile` 14: `COPY --chown=0:0 --chmod=0644 app.jar
  /opt/scholarchain/app.jar`.

## Still open after this round

- Finding 9 goes to test-engineer next.
- Findings 6 and 7 (STATUS.md text) go to documentation-engineer in T9.
- Then a fresh code-reviewer re-reviews the whole phase.
