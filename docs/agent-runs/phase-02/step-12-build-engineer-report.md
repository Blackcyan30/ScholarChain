HARNESS: claude-code
MODEL: sonnet (standard tier, default effort per .agents/models.json)

STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: phase 02, task T7 (adversarial gating, test resources exclusion, honest Spark compatibility comment, clean verification)
FILES CREATED: none (scratch proof build only, under the session scratchpad)
FILES MODIFIED: /home/talha/dev/ScholarChain/build.sbt
COMMANDS RUN (all observed successful):
- sbt clean; sbt Test/compile; sbt check (twice, plus a final `sbt clean` then `sbt Test/compile check`); sbt packageJobs; sbt fmt
- sbt show of Test/unmanagedSources/excludeFilter, unmanagedSourceDirectories and unmanagedResourceDirectories for several projects
- a scratch sbt build (in the scratchpad) with the identical filter code
TEST RESULTS: `check` passes. markTestRun reports "10 project test runs passed" (root + 7 modules + contractTests + adversarialTests). All test roots are still empty, so there are 0 test cases. Marker mtime: before the final clean run 04:57:57.308, after 04:58:52.375 (touched only after the tests passed). packageJobs built target/jobs/hadoop-0.1.0-SNAPSHOT.jar, entityResolution-0.1.0-SNAPSHOT.jar and sparkAnalytics-0.1.0-SNAPSHOT.jar.

VALIDATION RESULTS:
1. Decision on item 1: a second root, `adversarialTests` (tests/adversarial), alongside `contractTests`.
   - Both are built by one helper, `blackBoxTests(id, folder)`.
   - I chose a separate project over a combined one so each suite keeps its own folder, failure scope and report.
   - Both depend on all 7 modules, are test-only, never depended on by anything, and sit in the root aggregate.
   - tests/integration and tests/end-to-end are NOT sbt projects. A build comment says they need live AWS or a running stack, run from scripts/, and never run in `check`.

2. Project graph:
   - core -> external libraries only
   - hadoop, entityResolution, sparkAnalytics, storage -> core
   - rag -> core, storage
   - services -> core, rag, storage
   - contractTests and adversarialTests -> all 7 modules (nothing depends on them)
   - root aggregates all 9 projects (the 7 modules plus the 2 test projects). There are no cycles.

3. `check` is exactly: `scalafmtCheckAll; scalafmtSbtCheck; compile; Test/compile; test; markTestRun`.
   Because `test` and `markTestRun` run over the aggregate, they now include adversarialTests.

4. Test source and resource roots:
   - Every project follows one rule (shared helper `testRootSettings`).
   - Source root: the folder itself.
   - Resource root: `<folder>/resources`.
   - Module projects use tests/module-unit/<folder>, with folder in core, hadoop, entity-resolution, spark, storage, rag, services (entityResolution maps to entity-resolution and sparkAnalytics to spark).
   - contractTests uses tests/contracts and adversarialTests uses tests/adversarial.
   - Observed via `sbt show`: adversarial, contracts, module-unit/core, module-unit/spark and services/resources all match.
   - Item 2 fix: `Test / unmanagedSources / excludeFilter` is now `HiddenFileFilter || (anything under <root>/resources)`. It applies to .scala and .java, for every test root including every module-unit folder.
   - The layout is unchanged, so owners put test sources anywhere in their folder EXCEPT resources/, where only non-source files belong. A .scala or .java file under resources/ is silently copied as a resource and never compiled. If an owner needs a Scala helper, it goes outside resources/.
   - Proof: sbt `show` confirms the filter is installed per project (`HiddenFileFilter || SimpleFilter(...)`). A behavioural proof used a scratch sbt build with the identical filter code. It had t/Ok.scala and t/resources/Bad.scala (not valid Scala) plus data.json. `show Test/unmanagedSources` listed only Ok.scala. `show Test/unmanagedResources` listed data.json and Bad.scala. Nothing was written into any other owner's territory.

5. Ledger (project/Versions.scala) is unchanged, as are plugins and the sbt version. No new dependency (munit is Test scope in the new project too).

6. Environment input surface: still NONE. The build reads no environment variable.

7. Corrected compatibility statement (item 3), now in the build.sbt comment above sparkAnalytics. It is stated as an OPEN BLOCKING PROBLEM, not a mitigated risk:
   - Scala 3 can consume only Scala 2.13 artifacts (for3Use2_13) and needs the 2.13 standard library at runtime.
   - EMR 7.x Spark 3.5 is built for Scala 2.12, so scala-library 2.12 loads on the cluster.
   - Compiling against spark-sql_2.13 proves only that the code compiles.
   - The "Java-style signatures" mitigation is removed from the comment, because it does not help.
   - A human decision is required before phase 6 cloud runs. The options are a Scala 2.13 Spark runtime (Spark 4.x), a self-shipped 2.13 Spark distribution, or the Spark module on Scala 2.13.
   - Spark line and Scala version are unchanged.
   - Nothing else I wrote overstated the mitigation; the only occurrence was that comment. My step-04 and step-06 reports contain the earlier optimistic wording and are not edited (docs/agent-runs is not my territory).

   My own assessment: I agree with spark-engineer.
   - The varargs methods (select, groupBy, agg) erase to scala.collection.immutable.Seq in 2.13 and scala.collection.Seq in 2.12, so those calls fail at link time with NoSuchMethodError.
   - Beyond the Spark calls, uPickle, the core contracts and every lambda in the job need the 2.13 library, which collides with the cluster's 2.12 on the same package names.
   - It is not fixable inside the build. Provided scope and the assembly merge strategy cannot reconcile two standard library versions.
   - Hadoop jobs and the services image are unaffected, since they do not run on Spark.
   - I have not verified whether a Spark 4.x EMR release exists in us-east-2.

ASSUMPTIONS: test-engineer will place AWS-free adversarial tests under tests/adversarial. A project with no sources passes trivially. I converted doc comments to // comments in build.sbt so that scalafmt does not reflow them past 90 columns. Some code lines in build.sbt (not comments) are up to 99 columns, because .scalafmt.conf allows 100 and that is not my change here.
RISKS:
- No test cases exist yet, so the exclusion and the aggregate wiring are proven structurally (settings plus the scratch build), not with a real file inside the repository.
- adversarialTests and contractTests depend on all 7 modules, so one broken module blocks both suites.
- sparkAnalytics tests will need Test / fork and --add-opens on JDK 17 when the first Spark test lands (spark-engineer will request it).
- The Spark/Scala 2.12 vs 2.13 problem is unresolved (see above).
- State left: build.sbt modified and uncommitted; target/ was cleaned and rebuilt; marker touched by `check`.
MANUAL ACTION REQUIRED: human decision on the Scala/Spark runtime (open item), before phase 6 cloud runs.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer (T8); the human decision on the Spark/Scala runtime before phase 6.

---
Orchestrator replay (2026-11-20 04:59 CST), `source toolchain/env.sh && sbt -batch check`:
`[info] markTestRun: 10 project test runs passed, touched .../.claude/.last-test-run`,
marker mtime `2026-11-20 04:59:23`.
