HARNESS: claude-code
MODEL: opus, effort high (high tier per .agents/models.json)

STATUS: COMPLETE
OWNER: spark-engineer
WORK ORDER: phase 02, task T5 (spark part). Create empty source and test roots for sbt project sparkAnalytics (folder modules/spark) as `.gitkeep` files, using the Write tool. No source, no logic, no MODULE.md. No sbt run.

FILES CREATED:
- /home/talha/dev/ScholarChain/modules/spark/src/main/scala/.gitkeep (0 bytes)
- /home/talha/dev/ScholarChain/tests/module-unit/spark/.gitkeep (0 bytes)

FILES MODIFIED: none

COMMANDS RUN:
- `git status --short --untracked-files=all modules/spark tests/module-unit/spark` gave exactly:
  `?? modules/spark/src/main/scala/.gitkeep`
  `?? tests/module-unit/spark/.gitkeep`
- `git status --short modules/spark tests/module-unit/spark` (the form in the work order) gave the collapsed view `?? modules/spark/` and `?? tests/module-unit/spark/`. The expanded form above shows these hold only the two files.
- `wc -c` on both files: 0 bytes each.
- `git check-ignore -v modules/spark/target`: ignored by `.gitignore:20:target/`. The existing `modules/spark/target/` comes from earlier sbt runs (T3/T4) and does not show in git status.
- Read-only: `cat STATUS.md`, section 6 and 7 of step-04-build-engineer-report.md, build.sbt (sparkAnalytics block), project/Versions.scala (spark pin), .agents/models.json.

TEST RESULTS: none run. sbt was deliberately not run, as the work order says. The orchestrator runs `sbt check` afterwards.

VALIDATION RESULTS: not applicable. No Spark code, graph or metric exists yet. The roots match T3 report section 6: `modules/spark/src/main/scala` and `tests/module-unit/spark/`.

ASSUMPTIONS:
- Per T3 section 6, `tests/module-unit/spark/` is itself the test source root, so the `.gitkeep` sits directly in it with no `scala/` subfolder.
- No `src/main/resources` root was created because the work order did not ask for one.

RISKS:
- Not done on purpose: no source, no tests, no MODULE.md (documentation-engineer owns MODULE.md). State left: two untracked empty files; nothing staged or committed.
- I disagree with part of the T3 Spark compatibility notes (section 7). The T3 mitigation is too optimistic:
  1. "Use the DataFrame/Column/SQL API with Java-style signatures" does not make Scala 3 code safe on a Scala 2.12 Spark runtime. Scala 3 code needs the Scala 2.13 standard library (scala3-library_3 depends on scala-library 2.13). On EMR, the driver and executor classpath already has Spark's scala-library 2.12, which uses the same package names but a different binary layout. Even with zero Scala collections crossing the Spark boundary, the job's own code (uPickle, core contracts, case classes, lambdas) runs against whichever scala-library loads first. Also, Spark's Scala varargs methods (`select(cols: Column*)`, `groupBy`, `agg`) erase to `scala.collection.immutable.Seq` in 2.13 but `scala.collection.Seq` in 2.12, so the calls fail at link time with NoSuchMethodError. My view is that this is a blocking architecture decision for phase 6, not a residual risk that can be mitigated. The real options are a Spark runtime built for Scala 2.13 (a Spark 4.x/Scala 2.13 EMR release, if one exists in us-east-2 within budget; I have not checked this), shipping a Scala 2.13 Spark distribution, or keeping the Spark module on Scala 2.13. Each needs a decision from the human, plus build-engineer and infra-engineer work, before phase 6. Please route this to the human through the orchestrator. Proof still needs one real bounded EMR step.
  2. Local Spark tests on JDK 17 need `Test / fork := true` and the `--add-opens` JVM options (java.base/sun.nio.ch, java.base/java.lang, java.base/java.util and others) on sparkAnalytics. When phase 6 adds the first Spark test I will ask build-engineer for this. It is already noted in T3.
  3. Graph algorithms (connected components, label propagation, iterative checkpointing) will probably want GraphFrames or a hand-written iterative DataFrame implementation. GraphFrames is a new dependency with its own Scala-version artifacts, so the same 2.12/2.13 question applies. Any new dependency goes to build-engineer.
  4. The local hadoop-client 3.3.4 brought in by Spark differs from the cluster's 3.4.x. I agree with T3 on this. It matters for the checkpoint directory and S3A behavior in local runs.
- Notes for modules/spark/MODULE.md (documentation-engineer): roots exist at `modules/spark/src/main/scala` and `tests/module-unit/spark/`. No public API yet. Known issue: the Scala 3 vs EMR Spark Scala 2.12 binary incompatibility above (open, blocking for phase 6 cloud runs).

MANUAL ACTION REQUIRED: none for T5. The Scala-version decision in RISKS item 1 is the human's, before phase 6.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: orchestrator runs `sbt check` after all T5 module roots exist (T7 clean build verification); then code-reviewer (T8).
