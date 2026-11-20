# ScholarChain status

## Current phase

Phase 02, build and repository skeleton.
The technical disposition is complete; Phase 02 awaits the human gate and commit.
Phase 1 is complete and committed.
The human gate approved starting phase 2 (`docs/agent-runs/phase-01/human-gate.md`).

## Harness and orchestrator

- Harness at resume is Codex.
- The Codex orchestrator ran `gpt-6.2-sol` with effort unavailable.
  Round 3 flagged this as below the required `gpt-6.2-astra` tier at high effort.
  [Round 3 report](docs/agent-runs/phase-02/review-03-report.md)
- The prior session ran in Claude Code with Opus at high effort.
  It paused before T8 round 3. [Phase 02 handoff](docs/agent-runs/phase-02/handoff.md)
- The round 3 reviewer ran in Codex with `gpt-6.2-astra` at high effort.

## Constraints for this phase

- No AWS and nothing that costs money.
- `.claude/settings.local.json` is committed on purpose and is left alone.
- Agents never commit; the human ratifies and commits.

## Task list

| Task | Owner | State |
|---|---|---|
| T1 | documentation-engineer | done |
| T2 | toolchain-engineer | done |
| T3 | build-engineer | done |
| T4 | build-engineer | done |
| T5 | module owners | done |
| T6 | top-level directory owners | done |
| T7 | build-engineer | done |
| T8 | code-reviewer (fresh agent) | technical disposition complete |
| T9 | documentation-engineer | done |

### T1 - STATUS.md task list

- Owner: documentation-engineer.
- Inputs: the phase 2 work order and `docs/agent-runs/phase-02/prompt.md`.
- Done means: this file exists.
- Check: file present.

### T2 - toolchain ledger and install script

- Owner: toolchain-engineer.
- Inputs: `docs/agents.md` section 5 (tool pins), `docs/agent-runs/phase-01/versions.md`.
- Done means: `toolchain/` holds a ledger and a user-space install script, no sudo.
  The JDK, sbt launcher and scalafmt CLI are installed and pinned.
  `uv`, `uvx`, `terraform-mcp-server` 1.4.1, the AWS CLI, Claude Code and Codex are
  already in `~/.local/bin` and are recorded without reinstalling.
  The ledger names every tool with its version and the reason.
- Check: `bash -n` on the script; each tool's version command matches the ledger.
- Result (report `docs/agent-runs/phase-02/step-02-toolchain-engineer-report.md`):
  - Amazon Corretto JDK 17.0.21.1.2, sbt launcher 1.13.1 and scalafmt CLI 3.11.5
    are installed under `~/.local/share/scholarchain-tools`, outside the repo.
  - Recorded verify-only: uv and uvx 0.13.5, terraform-mcp-server 1.4.1,
    AWS CLI 2.34.0, Claude Code 2.1.329 and Codex 0.171.0.
  - Terraform CLI is deferred to phase 12, not pinned; it is not installed.
    No version or checksum is chosen yet (`toolchain/LEDGER.md`, "Deferred, not pinned").
    The terraform-mcp-server 1.4.1 is pinned and recorded.
  - Every sbt command needs `source toolchain/env.sh` first, because the system
    `java` is OpenJDK 25.
  - Replay by documentation-engineer (2026-11-20, `bash` with `source toolchain/env.sh`):
    `openjdk version "17.0.21.1"`, `1.13.1`, `scalafmt 3.11.5`, exit 0.
- Must match (build-engineer, T3 and T4):
  - `project/build.properties` states `sbt.version=1.13.1`.
  - `.scalafmt.conf` states `version = "3.11.5"`.

### T3 - build definition

- Owner: build-engineer.
- Inputs: `AGENTS.md` module dependency table.
- Done means: `build.sbt`, `project/build.properties`, `project/plugins.sbt`,
  the `project/Versions.scala` ledger and `.scalafmt.conf` (Scala 3 dialect) exist.
  `.gitignore` is extended: anchor `/secrets/`, add `spark-warehouse/`,
  `metastore_db/` and `derby.log`.
  The `markTestRun` task and the `fmt` and `check` aliases exist.
  Seven projects (core, hadoop, entityResolution, sparkAnalytics, storage, rag,
  services) compile, with no application logic.
- Check: `sbt Test/compile` and `sbt check` pass and touch `.claude/.last-test-run`.
- Result (report `docs/agent-runs/phase-02/step-04-build-engineer-report.md`):
  - Scala 3.3.9 (LTS line), sbt 1.13.1 in `project/build.properties`, sbt-scalafmt 2.6.2.
  - Seven projects (core, hadoop, entityResolution, sparkAnalytics, storage, rag,
    services), plus `contractTests` (`tests/contracts`) and a root aggregate.
  - One version ledger, `project/Versions.scala`; `project/plugins.sbt` reads its
    `pluginSbtScalafmt` value from that file as text.
  - The build reads zero environment variables.
    Correction (review finding 1, repair round 2): the build definition itself reads no
    environment variable, but the tool layer around it does.
    The round 2 list is in the T8 section and in `build.sbt` lines 3-14.
  - Aliases `fmt` and `check` exist; `packageJobs` and `dockerLocal` were added in T4.
  - `sbt check` is green and touches `.claude/.last-test-run`.
    Orchestrator replay (2026-11-20 04:47:40 CST) is recorded at the end of the T3 report.
  - Unit test roots are `tests/module-unit/<module-folder>/`, never `src/test`.
  - Replay by documentation-engineer (2026-11-20): the T3 files exist, the marker mtime
    is 2026-11-20 04:47:40 -0600, and `.gitignore` holds the anchored `/secrets/`,
    `spark-warehouse/`, `metastore_db/` and `derby.log` lines.
    sbt was not re-run by documentation-engineer.
  - Open compatibility risk: Spark 3.5.9 comes through `CrossVersion.for3Use2_13`,
    so Scala 3 links the Scala 2.13 artifacts (`spark-sql_2.13`), while EMR 7.x runs
    Spark built for Scala 2.12.
    Scala-API calls are not binary compatible with the cluster classes.
    This is unresolved and cannot be tested locally; proof needs a real EMR step.
    See "Open decisions for the human" below.

### T4 - packaging and images

- Owner: build-engineer.
- Inputs: the T3 build.
- Done means: the `packageJobs` and `dockerLocal` aliases and the `docker/` images exist
  (pinned Java runtime, non-root user, percentage-based memory).
  `packageJobs` runs.
- Check: `sbt packageJobs` and `sbt check`.
- Note: docker is not installed, so `dockerLocal` cannot be run locally.
- Result (report `docs/agent-runs/phase-02/step-06-build-engineer-report.md`):
  - sbt-assembly 2.5.0 is added to the version ledger (`pluginSbtAssembly`).
  - `packageJobs` builds the hadoop, entityResolution and sparkAnalytics fat jars into
    `target/jobs/`, with no Hadoop or Spark classes inside.
  - `dockerLocal` builds `docker/services/Dockerfile` (Corretto 17.0.21 al2023-headless,
    pinned by digest, UID 10001, MaxRAMPercentage=75).
    Here it fails with a clear message because docker is not installed.
  - No compose file: it is not justified yet.
  - Orchestrator replay of `sbt check` is green at 04:51:19 CST
    (`.claude/.last-test-run` mtime `2026-11-20 04:51:19 -0600`).
  - Replay by documentation-engineer (2026-11-20): `docker/services/Dockerfile` exists,
    and the marker mtime matches.
    sbt was not re-run by documentation-engineer.
  - Correction (review finding 7, repair round 1): this replay first listed four jars
    in `target/jobs/`, which was wrong.
    `target/jobs/` holds the three job jars; `services` is built by `services/assembly`
    into `target/services/`.
- Open items carried forward:
  - The docker build success path is untested, because docker is not installed.
  - The services project needs a main class before the image can start, because the
    ENTRYPOINT uses `-jar`.
  - `MergeStrategy.first` was replaced by the plugin default in repair round 1
    (review finding 5).
  - Storage is not a job jar; it is bundled into the services jar.

### T5 - module roots

- Owner: module owners (domain, hadoop, entity-resolution, spark, storage, rag,
  service).
- Inputs: the T3 build and the territory block in `docs/agents.md`.
- Done means: empty module source roots and `tests/module-unit/<module>/` roots,
  `.gitkeep` only.
- Check: `git status` shows only `.gitkeep` files in each owner's territory.
- Result (seven owner reports, `docs/agent-runs/phase-02/step-08-<owner>-report.md`):
  - All seven owners created `.gitkeep` placeholders only, with no source, no tests
    and no `MODULE.md`.
  - 19 files: 12 under `modules/<module>/src/main/` and 7 under
    `tests/module-unit/<module>/`.
    Replay by documentation-engineer (2026-11-20): these 19 files are untracked and all
    are 0 bytes; `git status --short -uall modules tests` also lists one T6 file,
    `tests/module-unit/datasets/.gitkeep`.
  - Owner reports say sbt was not run for T5; the T7 clean build is the first full check.
  - The spark owner raised an open decision on the Scala version, recorded below.

### T6 - top-level directories

- Owner: top-level directory owners (dataset, test, rag, infra, experiment,
  documentation, incident-responder, deploy).
- Inputs: the territory block in `docs/agents.md`.
- Done means: the required empty top-level directories exist, `.gitkeep` only.
- Check: same as T5.
- Result (eight owner reports, `docs/agent-runs/phase-02/step-10-<owner>-report.md`):
  - 18 `.gitkeep` files, all 0 bytes and untracked; no other file was created.
  - Dataset: `datasets/scripts/`, `datasets/schemas/`, `datasets/samples/` and
    `tests/module-unit/datasets/`.
  - Test: `tests/contracts/`, `tests/integration/`, `tests/end-to-end/` and
    `tests/adversarial/`.
  - RAG: `prompts/runtime/` and `prompts/schemas/`.
  - Infra: `infra/terraform/environments/`, `infra/terraform/modules/` and `scripts/`.
  - Experiment: `experiments/` and `load-tests/`.
  - Documentation: `reports/`.
  - Incident responder: `docs/incidents/`.
  - Deploy: `releases/`.
  - Replay by documentation-engineer (2026-11-20, `git status --short -uall` over these
    paths, exit 0): the 18 files are untracked and no other T6 path appears.
  - The orchestrator's `sbt check` after T6 is green (run-log, 04:55 CST).
    The marker `.claude/.last-test-run` has mtime `2026-11-20 04:55:51 -0600`, which
    matches.
    sbt was not re-run by documentation-engineer.
  - The two build findings from test-engineer go to T7 (see T7).

### T7 - clean build verification

- Owner: build-engineer.
- Inputs: the full skeleton after T2 to T6.
- Done means: `sbt Test/compile` and `sbt check` are green on a clean build.
- Check: both green and the marker `.claude/.last-test-run` touched.
- Scope widened (orchestrator, 2026-11-20 04:56 CST), from test-engineer's findings in
  `docs/agent-runs/phase-02/step-10-test-engineer-report.md`:
  - wire the AWS-free `tests/adversarial` suite into `check`;
  - stop `.scala` files under test `resources/` folders from compiling.
- Result (report `docs/agent-runs/phase-02/step-12-build-engineer-report.md`):
  - A second black-box root, `adversarialTests` (`tests/adversarial`), sits next to
    `contractTests`; both come from one helper, `blackBoxTests`, and both are in the
    root aggregate and in `check`.
  - `tests/integration` and `tests/end-to-end` are not sbt projects and stay out of
    `check`; they need live AWS or a running stack and run from `scripts/`.
  - Test roots: the folder is the source root and `<folder>/resources` is the resource
    root, in every test project.
    `.scala` and `.java` files under `resources/` are excluded from compilation.
  - The Spark comment in `build.sbt` states the Scala 2.12 vs 2.13 problem as open and
    blocking for phase 6, and build-engineer agrees with spark-engineer.
  - Clean build: `sbt clean`, `Test/compile` and `check` were green in the T7 report.
  - Orchestrator replay (2026-11-20 04:59:23 CST): `sbt check` is green, with
    "10 project test runs passed"; the marker `.claude/.last-test-run` has mtime
    `2026-11-20 04:59:23 -0600`, which matches.
  - No test case exists yet in any test root, so the test count is 0.
  - Discrepancy, explained (review finding 7, repair round 1): at documentation-engineer's
    read-only check (after 04:59:23) `target/jobs/` did not exist.
    The review found that this fits a root `sbt clean`, which deletes `target/`.
    The reviewer reproduced the jars in a scratch copy, with no Spark or Hadoop classes.
    The T4 result listed three job jars; `services` is built separately by
    `services/assembly`.
    The jars on disk now are listed under T8 round 1.

### T8 - review

- Owner: code-reviewer (fresh agent).
- Inputs: the whole phase diff.
- Done means: verdict APPROVE.
  On REQUEST_CHANGES the repair loop runs, at most 3 rounds.
- Check: APPROVE.
- Round 1 (2026-11-20): REQUEST_CHANGES, 2 major and 7 minor
  (`docs/agent-runs/phase-02/review-report.md`).
- Repair round 1 (`docs/agent-runs/phase-02/repair-01.md`; run-log rows 15, resumed):
  - Done: findings 1 to 5 and 8 (build-engineer; the first agent was stopped by accident
    at 05:13 CST, and a fresh agent finished the work order).
  - Done: the services jar path (`target/services/`) and the LEDGER.md half of finding 6
    (toolchain-engineer).
  - Done: the STATUS.md half of findings 6 and 7 (documentation-engineer, this file).
  - Done: finding 9 (test-engineer, `docs/agent-runs/phase-02/test-report.md`):
    `tests/build/check-contract.sh` runs 4 scenarios (`pass`, `fail-contract`,
    `fail-unit`, `fail-format`), 4 passed, 0 failed, 36 assertions.
    Mutation check: 4 `build.sbt` mutants, all caught.
    It is standalone and is not part of `sbt check`, because it runs sbt recursively.
    The stale `tests/contracts/target` and `tests/adversarial/target` were removed.
    Not covered by it: `packageJobs`, `dockerLocal`, the JDK fail-fast at load and
    `--release 17` on a newer JDK.
    shellcheck is not installed, so only `bash -n` ran.
  - Replay by orchestrator: `sbt check` green at 05:16:35 CST, with "10 project test runs
    passed" and the marker mtime `2026-11-20 05:16:35 -0600`.
    sbt was not run by documentation-engineer.
- Round 2 (`docs/agent-runs/phase-02/review-02-report.md`): REQUEST_CHANGES, 3 MINOR.
  All nine round 1 findings were closed.
  The three minor findings and their repairs (`docs/agent-runs/phase-02/repair-02.md`):
  - Finding 1, build header: build-engineer rewrote the environment input surface in
    `build.sbt` (lines 3-14) and removed a duplicate `javacOptions` line.
  - Finding 2, `SCHOLARCHAIN_TOOLS` undocumented: toolchain-engineer added it to
    `toolchain/LEDGER.md` under "Use" (`step-20-toolchain-engineer-report.md`).
  - Finding 3, stale lines in this file: fixed by documentation-engineer (T9 notes).
    [Step 21 report](docs/agent-runs/phase-02/step-21-documentation-engineer-report.md)
  - Orchestrator `sbt check` green at 05:37:05 CST.
    Marker mtime: 2026-11-20 05:37:05 -0600.
- Round 3: REQUEST_CHANGES, 2 major and 3 minor findings.
  The fresh Codex reviewer covered the full working tree against `0008aeb`,
  including untracked phase files.
  Round 2 finding 1 is partially closed, and findings 2 and 3 are closed.
  [Round 3 report](docs/agent-runs/phase-02/review-03-report.md)
- Round 3 follow-up: the human accepted findings 1 and 3 as-is and approved the
  model amendment for finding 2 in chat, with commit and restart pending.
  Findings 4 and 5 were repaired and approved in scoped reviews.
  Normal sbt verification exited 0 at 11:41:23 CST with Java 17, sbt 1.13.1,
  Scala 3.3.9 and 10 project test runs.
  The standalone regression and all four build-contract scenarios passed earlier.
  The scoped review evidence is recorded in
  [repair 03](docs/agent-runs/phase-02/repair-03.md).
- Codex resume verification passed compilation, formatting and 10 project test runs.
  All four build-contract scenarios passed, and 44 generated files matched.
  The initial sandboxed sbt run failed on the cache lock and passed with cache access.
  The reviewer confirmed the test marker mtime of `2026-11-20 05:41:01.335 -0600`.
  [Codex verification log](docs/agent-runs/phase-02/output-resume-verification.txt)
- Build facts after round 1 (`build.sbt`, `project/Versions.scala`; not re-run here):
  - `check` = `scalafmtCheckAll; scalafmtSbtCheck; compile; Test/compile; markTestRun`.
    Tests run once, inside `markTestRun`, so each project's tests run once per `check`.
  - `Versions.jvmRelease = "17"`: scalac `-release 17`, javac `--release 17` (compile
    scope), and a fail-fast at load for a JDK below 17 or one without `lib/ct.sym`.
    The system OpenJDK 25 is refused, so run `source toolchain/env.sh` before sbt.
  - Test-project output is in `target/tests/<folder>`; the folder is the test source root
    and `<folder>/resources` is the resource root.
    `.scala` and `.java` files under `resources/` are not compiled.
  - Job jars are in `target/jobs/` (hadoop, entityResolution, sparkAnalytics).
    The services jar is in `target/services/`.
    On disk at 05:15: `hadoop-0.1.0-SNAPSHOT.jar` (8726382 bytes),
    `entityResolution-0.1.0-SNAPSHOT.jar` (8726389 bytes),
    `sparkAnalytics-0.1.0-SNAPSHOT.jar` (8726390 bytes) and
    `services-0.1.0-SNAPSHOT.jar` (9660557 bytes).
    The jar sizes come from the repair report; documentation-engineer checked the presence
    and sizes with `ls -la`.
  - The Dockerfile copies `app.jar` as `COPY --chown=0:0 --chmod=0644`, so the runtime
    user cannot write it.
    No docker build has run, because docker is not installed.
  - The `MergeStrategy` fallback is the plugin default (finding 5), so conflicts are no
    longer hidden by `MergeStrategy.first`.
- Current environment input surface, from the `build.sbt` header:
  - The build definition itself reads no environment variable.
  - The tool layer around it reads JAVA_HOME and PATH, which pick the JDK that sbt runs
    on.
    `toolchain/env.sh` sets both and honours SCHOLARCHAIN_TOOLS for the tool directory.
  - The sbt launcher reads SBT_OPTS, JAVA_OPTS, JAVA_TOOL_OPTIONS, JDK_JAVA_OPTIONS,
    _JAVA_OPTIONS and SBT_NATIVE_CLIENT.
    They can override the pinned sbt version, resolvers and JVM flags.
    A reproducible build needs them unset.
  - `dockerLocal` only: the docker CLI reads its DOCKER_* variables (DOCKER_HOST,
    DOCKER_CONTEXT, DOCKER_DEFAULT_PLATFORM and the rest).
  - The earlier claim "Environment input surface: NONE" was wrong (review finding 2).
  - Evidence: `review-02-report.md` finding 1 (the `SBT_OPTS` override was observed),
    `step-20-toolchain-engineer-report.md` and `repair-02.md`.
  - Round 3 found that `JDK_JAVA_OPTIONS` and `_JAVA_OPTIONS` also affect the launcher.
    [Round 3 report](docs/agent-runs/phase-02/review-03-report.md)
- Finding 9 replay by test-engineer: `sbt check` green, 10 project test runs, marker
  mtime 2026-11-20 05:25:03 (test-report).
  sbt was not run by documentation-engineer.
- Not proven after round 1:
  - `--release` enforcement on a JDK newer than 17 with `ct.sym`: no such JDK is on this
    machine (repair-01, finding 2, PARTLY PROVEN).
  - The docker build success path, because docker is not installed.
  - The Scala 2.12 vs 2.13 Spark runtime: still the human's open decision.

### T9 - final notes

- Owner: documentation-engineer.
- Inputs: all phase agent reports and repository state.
- Done means: final `STATUS.md`, `PROJECT_MEMORY.md` and `modules/*/MODULE.md` stubs.
- Check: every statement is evidence-backed, no invented results.
- State: done (run-log step 18), then corrected after review round 2 (findings 1 and 3).
  Written: `PROJECT_MEMORY.md` and the seven `MODULE.md` files, from the reports
  and repository state; documentation-engineer did not run sbt.

## Tasks done

- T7: clean build verified; `adversarialTests` wired into `check`; test `resources/`
  exclusion; Spark compatibility comment corrected; `sbt check` replayed green at
  04:59:23 CST.
  The `packageJobs` jar discrepancy is explained (see the T7 result above).
- T1: `STATUS.md` task list written.
- T2: toolchain ledger, install script and pins; replay evidence in the T2 result above.
- T3: build definition, version ledger, scalafmt, `.gitignore`, `markTestRun`, `fmt`
  and `check` aliases; `sbt check` green per the T3 result above.
- T4: `packageJobs` and `dockerLocal` aliases, sbt-assembly 2.5.0, `docker/services/`
  Dockerfile; `sbt check` green per the T4 result above.
- T5: module source and test roots, 19 `.gitkeep` placeholders from seven owners;
  replay evidence in the T5 result above.
- T6: 18 `.gitkeep` placeholders from eight top-level owners; replay evidence in the T6
  result above.
- T8 finding 9: `tests/build/check-contract.sh`, 4 of 4 scenarios, 4 `build.sbt` mutants
  caught (`test-report.md`); standalone, not in `sbt check`.
- T8 round 1 repair: findings 1 to 5 and 8, the services jar path, the LEDGER.md half of
  finding 6, and the STATUS.md half of findings 6 and 7; `sbt check` green at 05:16:35 CST
  (see the T8 section).
- T8 round 2 repair: review-02 findings 1 to 3 (build header, `SCHOLARCHAIN_TOOLS` in the
  ledger, and this file's corrections); `sbt check` green at 05:37:05 CST.
- T8 round 3 review returned REQUEST_CHANGES and exhausted the review loop.

## Task running

The technical disposition of the round 3 follow-up is complete.

## Next task

Obtain the Phase 02 human gate record and commit.
Then write the Phase 03 startup prompt.
[Round 3 follow-up](docs/agent-runs/phase-02/repair-03.md)

## Half done

Review finding 9 is done.
The stale `tests/contracts/target` and `tests/adversarial/target` folders are removed.
`git status` was unchanged before and after (test-report).
The round 2 repairs were reviewed in round 3.
The approved model amendment awaits commit and harness restart.

## Uncommitted file state

- Modified: `.gitignore` (T3).
- Untracked: `STATUS.md`, `docs/agent-runs/phase-02/`, `toolchain/`, `build.sbt`,
  `project/` (includes the T4 changes to `Versions.scala` and `plugins.sbt`),
  `.scalafmt.conf`, `docker/` (T4), `modules/` and `tests/` (T5 and partial T6), and
  `reports/` (T6).
- T5 placeholders: the 19 `.gitkeep` files listed in the T5 result.
- T6 placeholders: the 18 `.gitkeep` files listed in the T6 result, all reported by
  their owners.
- `build.sbt` was edited again by T7, repair round 1 and repair round 2; `build.sbt`,
  `project/Versions.scala`, `docker/services/Dockerfile` and `toolchain/LEDGER.md` are
  all still untracked.
  `toolchain/LEDGER.md` also gained the `SCHOLARCHAIN_TOOLS` text in repair round 2.
- Git-ignored build output: `target/jobs/*.jar` (three job jars at 05:15),
  `target/services/*.jar`, and `target/` trees.
  Black-box test output is in `target/tests/<folder>` (for example
  `target/tests/contracts`); no `tests/*/target/` folder exists (review finding 3).
- Also git-ignored, and touched by `sbt check`: `.claude/.last-test-run`.
- `.claude/.last-test-run` was stale after service-engineer's stop hook reported that
  source changed after the last test run (`step-08-service-engineer-report.md`).
  T7 refreshed it: `sbt check` green, marker mtime 2026-11-20 04:59:23 -0600.
  Repair round 1 refreshed it again: marker mtime 2026-11-20 05:16:35 -0600.
- New by finding 9: `tests/build/check-contract.sh` and `tests/build/README.md`
  (untracked, test-engineer).
- New by T9: `PROJECT_MEMORY.md` and `modules/*/MODULE.md` (seven files, untracked).
- Nothing committed in phase 2; the human ratifies and commits.

## Open decisions for the human

- Scala version for the Spark runtime (spark-engineer, RISKS item 1, in
  `docs/agent-runs/phase-02/step-08-spark-engineer-report.md`).
  - Status: open, decide before phase 6.
  - Problem: Scala 3 jobs need the Scala 2.13 library, while EMR 7.x Spark 3.5 runs on
    Scala 2.12, so the same class names have different binary layouts.
  - spark-engineer judges this blocking for phase 6 cloud runs, not for phase 2.
  - Options named: a Scala 2.13 Spark runtime such as Spark 4.x on EMR (not checked
    for availability in us-east-2 or for cost), shipping a Scala 2.13 Spark
    distribution, or a Scala 2.13 spark module.
  - Each option needs build-engineer and infra-engineer work before phase 6.
  - Proof needs one real bounded EMR step, which costs money and needs sign-off.
- Whether to wire `tests/build/check-contract.sh` into the build as an alias or a CI step
  (test-engineer, RISKS).
  It must stay out of `sbt check`, because it runs sbt recursively; it takes about one
  minute with a warm cache.
- Environment input surface, to accept (copied from the `build.sbt` header, lines 3-14):
  - The build definition itself reads no environment variable.
  - The tool layer: JAVA_HOME and PATH, set by `toolchain/env.sh`.
  - The sbt launcher: SBT_OPTS, JAVA_OPTS, JAVA_TOOL_OPTIONS, JDK_JAVA_OPTIONS,
    _JAVA_OPTIONS and SBT_NATIVE_CLIENT.
    A reproducible build needs them unset.
  - `dockerLocal` only: the docker CLI's DOCKER_* variables.
- Docker is not installed on this machine, so `dockerLocal` and the services image are
  unverified.
- Noted for phase 6, not decided: local Spark tests on JDK 17 need `Test / fork := true`
  and `--add-opens` JVM options (spark-engineer, RISKS item 2).

### Follow-ups routed to factory-engineer (not human decisions; later, not this phase)

- guard-dangerous blocks read-only shell commands whose text names the human gate file
  or secrets paths (false positives).
- The pre-commit gate still blocks any `(^|/)secrets/` path.
- `docs/agents.md` still calls `.claude/settings.local.json` git-ignored, but it is
  committed on purpose; it also records Codex 0.170.0 while 0.171.0 is installed.
- The high-tier floor forces Opus for `.gitkeep`-only tasks (visible in the run-log).

## BLOCKED-ON

Phase 02 awaits the human gate record and commit.
The open Scala decision above blocks phase 6 cloud runs.

## How to resume

Either harness reads `STATUS.md` and the Phase 02 report before continuing.
Before any sbt command, run `source toolchain/env.sh` in the same shell.

## Pending model policy amendment

The prepared amendment assigns GPT-6.2 Sol to the high tier and orchestrator,
GPT-6.1 Terra to standard, and GPT-6 Luna to low.
The corresponding Claude models remain Opus, Sonnet and Haiku.
The existing tier reasoning efforts remain unchanged.
The human declined a separate model prohibition.
Independent review approved the amendment with no findings.
The human approved the amendment in chat; commit and harness restarts remain pending.
[Independent review](docs/agent-runs/phase-02/sol-policy-review-report.md)
[Factory work order](docs/agent-runs/phase-02/sol-policy-work-order.md)
[Prepared tier ledger](.agents/models.json)

The Phase 02 round 3 finding still records the policy in force during that review.
[Round 3 report](docs/agent-runs/phase-02/review-03-report.md)

## Next-phase data acquisition

The human requested that the orchestrator draft the Phase 03 startup prompt only after
Phase 02 ratification and commit.

After the Phase 02 gate, the Phase 03 dataset-engineer will pin sources in
`datasets/dataset-manifest.yaml` and write bounded download and sample scripts.
The work order calls for representative legal samples for local use.
No datasets have been supplied by the human.
The repository's [`datasets/samples/`](datasets/samples/) holds only `.gitkeep`.
[Phase 02 dataset report](docs/agent-runs/phase-02/step-10-dataset-engineer-report.md)
[Phase 03 work order][data-phase-03]

DBLP XML and its DTD are required, and the workflow needs at least three enrichments.
The spec recommends OpenAlex, ORCID and either Crossref or Semantic Scholar.
Phase 03 will finalize the enrichment choices.
[Dataset portfolio](docs/spec/assignment.md#dataset-portfolio)

- [DBLP XML releases](https://dblp.org/xml/)
- [OpenAlex snapshot](https://help.openalex.org/tutorials/download-the-snapshot/)
- [ORCID public data file][orcid-data]
- [Crossref public data file][crossref-data]
- [Semantic Scholar datasets API](https://api.semanticscholar.org/api-docs/datasets)

Phase 04 Hadoop jobs will parse and normalize the selected inputs.
[Phase 04 work order][data-phase-04]

Phase 15 will run the bounded corpus on EMR after human approval and cost sign-off.
[Phase 15 work order][data-phase-15]

[orcid-data]:
  https://info.orcid.org/documentation/integration-guide/working-with-bulk-data/
[crossref-data]:
  https://www.crossref.org/services/metadata-retrieval/public-data-file/
[data-phase-03]:
  docs/spec/assignment.md#phase-3-define-contracts-configuration-and-dataset-manifests
[data-phase-04]:
  docs/spec/assignment.md#phase-4-implement-raw-ingestion-and-hadoop-mapreduce
[data-phase-15]:
  docs/spec/assignment.md#phase-15-run-the-data-pipeline-and-elasticity-experiments
