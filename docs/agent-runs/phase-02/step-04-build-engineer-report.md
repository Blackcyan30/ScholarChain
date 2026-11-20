HARNESS: claude-code
MODEL: sonnet (standard tier default; effort per .agents/models.json)

STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: phase 02, task T3 (build definition; packaging, docker/ and aliases packageJobs and dockerLocal are left for T4)

FILES CREATED (all in /home/talha/dev/ScholarChain):
- build.sbt
- project/build.properties (sbt.version=1.13.1)
- project/Versions.scala
- project/plugins.sbt
- .scalafmt.conf (version "3.11.5", runner.dialect = scala3, maxColumn 100)
FILES MODIFIED:
- .gitignore: /secrets/ anchored; added spark-warehouse/, metastore_db/, derby.log. .claude/settings.local.json untouched. No other build output was introduced (target/, project/target/ were already ignored).
- Created at runtime and ignored by git: .claude/.last-test-run.

COMMANDS RUN (each after `source toolchain/env.sh`, all observed):
- `sbt -batch Test/compile`: success.
- `sbt -batch check`: first run failed at scalafmtSbtCheck (Versions.scala unformatted); the marker file was NOT created. I ran `sbt fmt`, and `sbt check` then succeeded.
- `sbt -batch update` and `show sparkAnalytics/Test/dependencyClasspath`: resolution of Spark through for3Use2_13 works.
- Failure demonstration (below), then a final green `sbt check`.

TEST RESULTS:
- No test sources exist yet, so there are 0 tests. `test` ran across 9 project test runs (7 modules, contractTests, root) and passed vacuously. No marker test file is needed for `check` to pass.
- Marker, passing run: mtime set to 2020-01-01 before, 2026-11-20 04:46:19 after (the touch happened).
- Marker, failing run: I appended a badly formatted line to project/Versions.scala and set the mtime to 2020-01-01. `check` failed with "[error] scalafmt: 1 files must be formatted" and the marker mtime stayed 2020-01-01. I restored the file, and the next `check` was green and the marker was updated to 2026-11-20 04:47:06.
- Wiring: `markTestRun` depends on `(Test / test).all(ScopeFilter(inAnyProject)).value`, so a failing test aborts the task before it touches the file. The `check` alias also stops at the first failing step.
- I could not demonstrate an actual failing unit test, because that would need a test file inside another owner's territory. It is reasoned from the wiring above.

VALIDATION RESULTS:

1. Version ledger. Everything is in project/Versions.scala, exact pins.
   - scala3 = 3.3.9 (LTS line)
   - hadoop = 3.4.1 (hadoop-client-api, Provided)
   - spark = 3.5.9 (spark-sql_2.13 via CrossVersion.for3Use2_13, Provided)
   - upickle = 4.4.3
   - munit = 1.3.6 (Test)
   - slf4j = 2.0.20 (slf4j-api)
   - logback = 1.5.38 (logback-classic, Runtime, services only)
   - pluginSbtScalafmt = 2.6.2
   Pins that live elsewhere by design: sbt 1.13.1 in project/build.properties, scalafmt-core 3.11.5 in .scalafmt.conf (matches toolchain/versions.env).
   Plugin pins: sbt cannot import Versions.scala in plugins.sbt, because that file is compiled on the classpath plugins.sbt defines. project/plugins.sbt therefore reads the `pluginSbtScalafmt` val from Versions.scala as text (regex). It is still one ledger, and plugins.sbt contains no version literal. The usual meta-meta workaround would need project/project/, which .gitignore ignores.
   The version values were chosen from Maven Central metadata. Hadoop 3.4.1 and Spark 3.5.x are the EMR 7.x lines; I did not verify the exact EMR release patch versions.

2. Module dependency graph (sbt ids and folders):
   - core (modules/core): external libraries only (uPickle, slf4j-api)
   - hadoop (modules/hadoop) -> core
   - entityResolution (modules/entity-resolution) -> core
   - sparkAnalytics (modules/spark) -> core
   - storage (modules/storage) -> core
   - rag (modules/rag) -> core, storage
   - services (modules/services) -> core, rag, storage
   - contractTests (tests/contracts): a test-only project that depends on all seven modules. No module depends on it or on services. Acyclic by construction.
   - root aggregates all eight; it has no sources.

3. Environment input surface: ZERO environment variables are read. There are no secrets, endpoints, buckets or account IDs in the build. This is stated in the build.sbt header.

4. Plugins: sbt-scalafmt 2.6.2 only. It provides `fmt`, `scalafmtCheckAll` and `scalafmtSbtCheck` (the Scala 3 dialect comes from .scalafmt.conf). The justification comment is in plugins.sbt. No packaging plugin was added; that is T4.

5. Aliases: `fmt` = `scalafmtAll; scalafmtSbt`. `check` = `scalafmtCheckAll; scalafmtSbtCheck; compile; Test/compile; test; markTestRun`. The root `test` includes contractTests, so the contract tests are in `check`. packageJobs and dockerLocal are not defined yet (T4).

6. Source and test roots each owner must create in T5/T6. `.gitkeep` is enough, and sbt does not need the directories to exist.
   Test sources are taken ONLY from tests/, never from src/test. The folder itself is the test source root, and tests/module-unit/<f>/resources is the test resources root.
   - Domain-engineer: modules/core/src/main/scala (also src/main/java, src/main/resources) and tests/module-unit/core/
   - Hadoop-engineer: modules/hadoop/src/main/scala (also src/main/java, src/main/resources) and tests/module-unit/hadoop/
   - Entity-resolution-engineer: modules/entity-resolution/src/main/scala and src/main/resources (the adjudication prompt lives there) and tests/module-unit/entity-resolution/
   - Spark-engineer: modules/spark/src/main/scala and tests/module-unit/spark/
   - Storage-engineer: modules/storage/src/main/scala and tests/module-unit/storage/
   - Rag-engineer: modules/rag/src/main/scala and tests/module-unit/rag/
   - Service-engineer: modules/services/src/main/scala and tests/module-unit/services/
   - Test-engineer: tests/contracts/ (test sources directly in that folder, resources in tests/contracts/resources)
   tests/integration, tests/end-to-end and tests/adversarial are deliberately not sbt projects. They need live or emulated AWS or a running stack, so they run from scripts/ and stay out of `check`. test-engineer can request a project if one becomes AWS-free.
   tests/module-unit/datasets is not an sbt module (datasets is not a runtime module) and is not wired.

7. Compatibility risks:
   - Spark: EMR 7.x runs Spark 3.5 built for Scala 2.12, while Scala 3 can only consume the 2.13 artifacts (spark-sql_2.13). Scala-API calls compiled here are not binary compatible with the cluster's 2.12 classes. Mitigation: use the DataFrame/Column/SQL API with Java-style signatures, with no Scala collections or Scala function types crossing the Spark boundary, and prove each job on a real EMR step. The build.sbt comment says the same. Escape hatches: Spark 4.x (2.13 only, EMR 8) or shipping a 2.13 Spark bundle. This risk is unresolved and cannot be tested locally.
   - Spark brings its own hadoop-client 3.3.4 into the sparkAnalytics Test classpath. The EMR runtime supplies 3.4.x, so local and cluster Hadoop differ in that module.
   - Spark local tests on JDK 17 will need `--add-opens` flags and a forked test JVM. I did not add them because there are no Spark tests yet (the spark-engineer's request when needed). `Test/fork` is currently false.
   - Hadoop: hadoop-client-api is Java and shaded, so it has no Scala binary issue. It is Provided, so it is on the compile and test classpath but not packaged. T4 must keep Provided out of the job jars.
   - Provided dependencies are not transitive, so contractTests does not see Spark or Hadoop. If a contract test needs them, the test-engineer must request it.
   - Logging: logback is Runtime scope in services only, to avoid a second slf4j binding next to the Spark/Hadoop log4j on the cluster.
   - munit_3 and upickle_3 resolved cleanly on Scala 3.3.9. `-Werror` is on in scalacOptions, so module owners must keep warnings at zero.
   - sbt 1.13.1 with sbt-scalafmt 2.6.2: works (observed).

ASSUMPTIONS:
- Scala 3.3 LTS rather than 3.8 or newer: it is the long-support line and its 2.13 library ABI suits Spark's for3Use2_13.
- The folder tests/module-unit/<folder>/ is itself the test source root, per the work order wording.
- One aggregated `test` run satisfies "the contract tests", since contractTests is in the aggregate.

RISKS:
- Not done by design: packageJobs, dockerLocal, docker/, a compose file (not justified yet), and any test file. No module or tests directories exist yet; sbt works without them.
- scalafmtCheckAll only checked 2 sbt/meta sources as nothing else exists. The format check is untested on real module sources.
- plugins.sbt resolves the ledger via the relative path `project/Versions.scala`, so sbt must be started from the repository root (the normal case).
- Docs/agents.md still calls settings.local.json git-ignored; not mine to fix.
- State left: .claude/.last-test-run exists (git-ignored); nothing is staged or committed.

MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: none.
NEXT GATE: T4 (packaging and docker images, build-engineer), then T5/T6 directory owners.

---
Orchestrator replay (2026-11-20 04:47 CST), `source toolchain/env.sh && sbt -batch check`:
marker mtime before `2026-11-20 04:47:06`, output
`[info] markTestRun: 9 project test runs passed, touched .../.claude/.last-test-run`,
marker mtime after `2026-11-20 04:47:40`.
