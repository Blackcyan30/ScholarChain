HARNESS: claude-code
MODEL: opus, effort high (high tier per .agents/models.json)

Verdict: REQUEST_CHANGES. Two build-engineer defects in `build.sbt` are MAJOR. I reproduced both in a copy of the repo in my scratchpad. Nothing in the repository was edited.

The spec gate otherwise holds:
- No application logic: `find` shows no `.scala` or `.java` outside `project/`.
- `sbt Test/compile` and `sbt check` are green.
- `check` is stable and runs format check, compile, tests and the AWS-free contract and adversarial tests. `markTestRun` touches the marker only after tests pass.
- The module graph matches the AGENTS.md table and has no cycles.
- All versions are exact pins, with nothing floating.
- The human's extra items are met: no-sudo toolchain, `/secrets/` anchored plus the three Spark and Hive ignores, `.claude/settings.local.json` untouched and not ignored, no AWS used.
- Every new file is in its owner's territory.
- No em dashes, and no markdown deliverable has a line over 90 characters.
- The Scala 3 vs EMR 7.x Spark (Scala 2.12) incompatibility is stated accurately and as open, in `build.sbt` 140-151, `STATUS.md` and the step-08 spark and step-12 reports.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: phase 02, task T8. Fresh review of the whole phase 2 working tree against HEAD 0008aeb.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN:
- `git status --short -uall`; `git diff HEAD --stat` and `git diff HEAD -- .gitignore`; `git log -1`; `git check-ignore -v` on `.claude/settings.local.json` (exit 1, not ignored) and on `spark-warehouse/`, `metastore_db/`, `derby.log` (all ignored, `.gitignore` 29-31).
- `.claude/hooks/validate-agent-files.sh`: "OK: 19 roles, 19 Claude agents, 19 Codex agents, 4 MCP servers, 188 files with one writer", exit 0. It includes untracked files.
- `.agents/render.sh --check`: "OK: 44 generated files match their sources", exit 0.
- In the repo, after `source toolchain/env.sh` (Corretto 17.0.21.1):
  - `sbt -batch Test/compile`: success, exit 0.
  - `sbt -batch check`: exit 0, "markTestRun: 10 project test runs passed". Marker mtime went from 04:59:23.832 to 05:02:20.083.
- `bash -n toolchain/install.sh`: ok.
- Sourced `env.sh` under bash and zsh from `/`: `JAVA_HOME` is the pinned JDK, sbt resolves to `~/.local/bin/sbt`, and sourcing twice leaves PATH unchanged.
- Line-length and em-dash scans of every new file.
- Probes in a scratchpad copy at `/tmp/claude-1000/-home-talha-dev-ScholarChain/21fb69bc-424d-4cfa-bddc-83fa4efc5c53/scratchpad/repo` (`fmt check`, `check`, `markTestRun`, `packageJobs services/assembly`, `compile` on the system JDK 25, sbt `show` commands; JDK 17 `javac` and `java` launchers under `.../scratchpad/launcher`). Results are in VALIDATION RESULTS.
TEST RESULTS:
- Repo: `check` green with 0 test cases (no test sources exist yet).
- Scratch copy, one MUnit suite in `tests/module-unit/core`:
  - Passing run: "Passed: Total 1" and the marker was touched.
  - Failing assertion: `check` exit 1 with `(core / Test / test) sbt.TestsFailedException`, and the marker stayed at 2020-01-01.
  - `sbt markTestRun` on its own with the failing suite also left the marker untouched.
  - A non-Scala `resources/Bad.scala` was not compiled. The resource exclude filter works.
VALIDATION RESULTS:
REQUEST_CHANGES

1. MAJOR, `build.sbt` 190-196 (`blackBoxTests`). Owner: build-engineer.
   - Defect: the base folder of the black-box test projects is also their test source root, and sbt's `sourcesInBase` defaults to true.
   - So any `.scala` file directly in `tests/contracts/` or `tests/adversarial/` is also compiled in `Compile`, which has no MUnit. `Compile / unmanagedSourceDirectories := Nil` does not stop this.
   - That is the layout the build tells test-engineer to use ("test sources directly in that folder", T3 report item 6 and `build.sbt` 26-29).
   - Failure input: `tests/contracts/ContractSuite.scala` holding `class ContractSuite extends munit.FunSuite`. `sbt check` fails with "[E006] Not Found Error ... Not found: munit", exit 1.
   - `show contractTests/Compile/unmanagedSources` lists the file. Moving it into `tests/contracts/sub/` makes `check` green.
   - Second part: the folder's `target/` is inside the test source root. `tests/contracts/target/zz/InTarget.scala` showed up in `contractTests/Test/unmanagedSources`.
   - Impact: the first contract or adversarial test breaks `sbt check`, the definition of done. Any source written later into that project's `target/` (for example by a source generator) would also be compiled as a test source.
   - Repair brief:
     - In `blackBoxTests`, set `sourcesInBase := false` (in `module` too, so a stray `modules/<x>/*.scala` stops compiling into main).
     - Move the project's output out of the source root, for example `target := (ThisBuild / baseDirectory).value / "target" / "tests" / folder`, or add `<root>/target` to the exclude filter.
     - Prove it in a scratch copy with a top-level MUnit suite in `tests/contracts/` and a `.scala` file under its `target/`.
     - Must stay green: `sbt check`, the `resources/` exclusion, `markTestRun` behaviour, `packageJobs`.

2. MAJOR, `build.sbt` 3 and 19 (no target JVM pin; the "Environment input surface: NONE" claim is wrong). Owner: build-engineer.
   - Defect: there is no `--release` for javac and no `-release` for scalac, so the JDK sbt starts on (JAVA_HOME or PATH) silently decides the bytecode level and the Java API it compiles against.
   - On this machine the default `java` is OpenJDK 25.0.5. It only works because `toolchain/env.sh` is sourced by hand.
   - Failure input: system JDK, no `env.sh`, `sbt compile` with:
     - `modules/hadoop/src/main/java/probe/JProbe.java`: compiled to class file version 69. Loading it on Corretto 17 gives "UnsupportedClassVersionError ... class file version 69.0 ... only recognizes class file versions up to 61.0".
     - A Scala object calling `java.util.List.of(1, 2).getFirst` (a Java 21 API): it compiles, and on Corretto 17 it throws "NoSuchMethodError: 'java.lang.Object java.util.List.getFirst()'".
   - Impact: job jars or the services image built on the wrong JDK compile and pack fine, then fail on EMR 7.x and the Corretto 17 image. It also breaks the spec principle that build behaviour may depend only on documented environment variables.
   - Repair brief:
     - Add the JVM release as a ledger value (for example `Versions.jvmRelease = "17"`).
     - Set `ThisBuild / scalacOptions ++= Seq("-release", V.jvmRelease)`, and javac `--release` scoped to compile (`Compile / compile / javacOptions`).
     - Optionally fail fast at load if `java.specification.version` is lower than the release.
     - Rewrite the header so it names JAVA_HOME and PATH (set by `toolchain/env.sh`), and the docker CLI's DOCKER_HOST and DOCKER_CONTEXT for `dockerLocal`.
     - Rerun both failure inputs. Expected: a compile error for `getFirst` and class file version 61.
     - Must stay green: `check` under `-Werror`, and `packageJobs`.

3. MINOR, `build.sbt` 230 and 241-242 (`check` runs every test twice). Owner: build-engineer.
   - Failure input: a suite that prints a line. In `check` the line printed twice, with "Passed: Total 1" twice: once from `test`, then again from `markTestRun`'s `(Test / test).all(...)`.
   - Impact: double wall time once local Spark suites land, and side-effecting tests run twice.
   - Repair: drop `test` from the alias (`markTestRun` already runs every project's `Test/test`), and keep the comment saying `check` runs the tests. Recheck the marker on a pass and a failure.

4. MINOR, `docker/services/Dockerfile` 11-12. Owner: build-engineer.
   - `COPY --chown=10001:10001` makes `app.jar` owned by, and so writable by, the runtime user. That contradicts the comment "nothing in the image is writable by it except /tmp".
   - Failure input: code running as UID 10001 (for example after an RCE in the service) can overwrite `/opt/scholarchain/app.jar`.
   - Repair: COPY without `--chown` (root-owned, world-readable is enough for `java -jar`), and make the comment true.

5. MINOR, `build.sbt` 72 (the `MergeStrategy.first` fallback). Owner: build-engineer.
   - The fallback hides real duplicate-class conflicts. It also keeps only the first `reference.conf` when two libraries ship one (for example Pekko modules in services), which fails at startup with a missing configuration key.
   - STATUS.md already carries this as an open item, and fixing it now costs nothing.
   - Repair: fall back to the plugin default (`val old = (assembly / assemblyMergeStrategy).value; ... case x => old(x)`). Then rebuild `packageJobs` and check that no Spark or Hadoop classes are in the jars.

6. MINOR, `toolchain/LEDGER.md` 64-74 and `STATUS.md` 56 (stale and contradictory text).
   - Owners: toolchain-engineer for LEDGER.md, documentation-engineer for STATUS.md.
   - "Mismatches with other files: None found ... do not exist yet" is out of date. Both files now exist and match: sbt 1.13.1 and scalafmt 3.11.5, which I checked.
   - "Pinned but deferred" with "pin and checksum are chosen when it is needed" says Terraform is pinned when it is not, and STATUS.md repeats "pinned".
   - Repair: update the mismatch section and rename the heading to something like "Deferred, not pinned".

7. MINOR, `STATUS.md` 201-206 (the packageJobs discrepancy). Owner: documentation-engineer, for T9.
   - I reproduced the jar claim. In the scratch copy, `packageJobs` built hadoop, entityResolution and sparkAnalytics jars of 8728134, 8728141 and 8728142 bytes, the same sizes as the T4 report. They hold 0 `org/apache/spark` and 0 `org/apache/hadoop` entries and no Main-Class. `services/assembly` built a 9668640-byte jar with logback.
   - That no jars are on disk fits a root `sbt clean`, which deletes `./target`.
   - Line 205 misreads T4: T4 listed four jars it observed, with `services` built separately by `services/assembly`.
   - Note for build-engineer, not blocking: the services jar is also written to `target/jobs/`, though it is not a job.

8. MINOR, `project/Versions.scala` 7-10. Owner: build-engineer.
   - The header's list of "Other pins, stated once elsewhere" leaves out the Docker base image tag and digest (`docker/services/Dockerfile` 7).
   - Repair: add that line.

9. MINOR, no automated test for the build's own behaviour. Owner: test-engineer under `tests/**`, or the human accepts the manual evidence.
   - Nothing in the repo proves that `markTestRun` skips the touch on a test failure, or that `resources/` sources are excluded.
   - AGENTS.md rule 2 and the spec's "sbt check once the marker test exists" point that way.
   - The evidence so far is manual: build-engineer tested a format failure, not a test failure; my scratch probe covers both behaviours. The orchestrator routes this or asks the human.

No test fairness dispute arose, so no FAIR, NOT FAIR or SPEC UNCLEAR verdict applies.

Checked and found correct:
- **Plugin pin regex** in `project/plugins.sbt`: works. No literal version in the file, a clear error if a pin is missing, and plugins resolve.
- **Test layout:** `markTestRun` logs once under aggregation. The resources exclude filter works. Provided Hadoop and Spark are absent from the fat jars. logback is Runtime scope in services only and MUnit is Test scope. uPickle is the only JSON library.
- **Spec items:** `.scalafmt.conf` uses the Scala 3 dialect, pinned at 3.11.5, matching `toolchain/versions.env`; sbt 1.13.1 matches the launcher pin; the fmt, check, packageJobs and dockerLocal aliases exist; the Dockerfile base is pinned by tag and digest, runs as non-root UID 10001 and uses RAM percentages.
- **Toolchain:** `install.sh` uses no sudo, checks SHA-256 before extracting, skips what is already installed, re-points its symlinks idempotently and only verifies the phase 1 tools.

ASSUMPTIONS:
- Phase-record files under `docs/agent-runs/phase-02/` are orchestrator evidence and not under review; their long lines are not flagged.
- Code files (build.sbt and Versions.scala comments, up to 100 columns per `.scalafmt.conf`) are not "documents" under the 90-character rule.
- The marker touches by my `sbt check` run in the repo, and the git-ignored `target/` output it refreshed, are expected per the work order.

RISKS (not reviewed or not verifiable):
- **Not verified:**
  - The `dockerLocal` success path and the image itself, because docker is not installed.
  - That the Dockerfile digest really is the index digest of that tag (no registry query).
  - The download checksums against vendor pages, because I did not re-run `install.sh` (it writes under `$HOME`).
  - The EMR 7.x Hadoop and Spark patch versions, and whether Spark 4.x on EMR exists in us-east-2.
  - The Versions.scala claim that Scala LTS is what keeps the 2.13 library ABI.
  - Codex-harness behaviour.
- **Accepted as noted by the owners:**
  - `plugins.sbt` reads `project/Versions.scala` relative to the working directory, so sbt must start at the repo root (already in the T3 RISKS).
  - Provided Spark and Hadoop are not on the classpath of `contractTests` or `adversarialTests`.
  - Spark brings hadoop-client 3.3.4 into the sparkAnalytics test classpath, and Hadoop local MapReduce tests will need more than `hadoop-client-api`.
- For factory-engineer later, outside this phase: `.agents/githooks/pre-commit` still blocks any staged path matching `(^|/)secrets/`. A source package named `secrets` therefore stays uncommittable even with the anchored `.gitignore`. The guard-dangerous hook also blocks read-only `git check-ignore` commands that mention that path, so I could not probe the anchored `/secrets/` rule with `git check-ignore`; it is confirmed from the diff only.
- State left: the scratchpad copy and launcher under `/tmp/claude-1000/-home-talha-dev-ScholarChain/21fb69bc-424d-4cfa-bddc-83fa4efc5c53/scratchpad/`. In the repo, the marker mtime is 2026-11-20 05:02:20 and git-ignored `target/` output was refreshed. The tracked and untracked file set is unchanged.
MANUAL ACTION REQUIRED: none from this review. The open Scala and Spark runtime decision stays the human's before phase 6.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: repair loop round 1.
- build-engineer fixes 1, 2, 3, 4, 5 and 8 and runs `sbt check`.
- toolchain-engineer fixes 6 (LEDGER.md).
- documentation-engineer folds 6 (STATUS.md) and 7 into T9.
- The orchestrator routes 9 or asks the human.
- Then a fresh code-reviewer re-reviews.
