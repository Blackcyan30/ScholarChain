# ScholarChain project memory

The plan and the decisions so far, for both harnesses.
`STATUS.md` holds where work stopped; this file holds why things are the way they are.
Every statement links to the evidence that backs it.

## Plan

- ScholarChain is a Scala 3, Hadoop, Spark, AWS, Graph-RAG project (`AGENTS.md`).
- Hadoop MapReduce and Spark on EMR process DBLP plus open scholarly datasets.
- Neptune holds the coauthorship graph, DynamoDB holds state, S3 Vectors holds semantic
  context.
- Runtime agents answer collaboration questions with evidence-backed claims.
- The specification is `docs/spec/assignment.md` (human-owned).
- Budget: $25 for the whole course, a hard cap; region `us-east-2`.
- Work runs in phases, each split into small tasks with one owner (`AGENTS.md`).

## Phase record

| Phase | State | Evidence |
|---|---|---|
| 01 agent factory | done, ratified and committed | `docs/agent-runs/phase-01/` |
| 02 build | complete, accepted at e243a81 | `docs/agent-runs/phase-02/` |
| 03 contracts, config, manifests | done, ratified 542da44 | `docs/agent-runs/phase-03/` |

Phase 02 was accepted by the human gate in `docs/agent-runs/phase-02/`.
The Sol/Terra/Luna model amendment is approved and in force.
[Phase 02 report](docs/agent-runs/phase-02/phase-report.md).

## Decisions, phase 1 (factory)

- One role file per agent in `.agents/roles/`, rendered for Claude Code and Codex by
  `.agents/render.sh`.
- One writer per artifact class, machine-read from the territory block in
  `docs/agents.md`.
- The human ratifies and commits; no agent commits.
- Evidence: `docs/agent-runs/phase-01/`.

## Decisions, phase 2 (build)

Each decision names its evidence.

- Language and JVM:
  - Scala 3.3.9, the LTS line, because the LTS keeps the Scala 2.13 library ABI that
    Spark's `CrossVersion.for3Use2_13` artifacts need (`project/Versions.scala`).
  - Amazon Corretto 17 on the machine, and `Versions.jvmRelease = "17"`: scalac
    `-release 17` and javac `--release 17`.
  - The build fails at load on a JDK below 17 or one without `lib/ct.sym`, so run
    `source toolchain/env.sh` before sbt (review finding 2, `repair-01.md`).
- Build tool: sbt 1.13.1 (`project/build.properties`), the newest 1.x; sbt 2.x was not
  chosen because the plugin set is proven on 1.x (`toolchain/LEDGER.md`).
- Libraries, all in the one ledger `project/Versions.scala`:
  - uPickle 4.4.3 is the only JSON library.
  - MUnit 1.3.6 is the only test framework.
  - Hadoop 3.4.1 (`hadoop-client-api`) and Spark 3.5.9 are `Provided`, supplied by EMR.
  - slf4j-api 2.0.20 everywhere; logback 1.5.38 in `Runtime` scope in `services` only,
    because only the service image owns a long-lived JVM and its logging.
  - Plugins: sbt-scalafmt 2.6.2 and sbt-assembly 2.5.0; `project/plugins.sbt` reads
    them from the ledger as text.
- Compiler: `-deprecation -feature -unchecked -Werror` for every project.
- `check` alias (`build.sbt`):
  `scalafmtCheckAll; scalafmtSbtCheck; compile; Test/compile; markTestRun`.
  Tests run once, inside `markTestRun`, which touches `.claude/.last-test-run` only
  after every project's tests pass (review finding 3).
- Test layout:
  - Module unit tests live in `tests/module-unit/<module-folder>/`, never `src/test`.
  - `tests/contracts` and `tests/adversarial` are separate sbt projects
    (`contractTests`, `adversarialTests`) and both run in `check`.
  - In every test root the folder is the source root and `<folder>/resources` is the
    resource root; files under `resources/` and `target/` are never compiled
    (review finding 1).
  - `tests/integration` and `tests/end-to-end` are not sbt projects and stay out of
    `check`; they need live AWS or a running stack and run from `scripts/`.
  - `tests/build/check-contract.sh` tests the build's own contract; it is standalone
    because it runs sbt recursively (`test-report.md`).
- Packaging: `packageJobs` builds the hadoop, entityResolution and sparkAnalytics jars
  in `target/jobs/`; `services/assembly` writes `target/services/`.
  Provided Hadoop and Spark stay out of the jars; the merge fallback is the plugin
  default, not `MergeStrategy.first` (review finding 5).
- Image: `dockerLocal` builds `docker/services/Dockerfile` (Corretto 17 al2023-headless
  pinned by digest, non-root UID 10001, `MaxRAMPercentage=75`, read-only jar).
  No compose file yet.
- Environment input surface, copied from the `build.sbt` header (lines 3-14):
  - The build definition itself reads no environment variable.
  - The tool layer reads JAVA_HOME and PATH (via `toolchain/env.sh`, which honours
    SCHOLARCHAIN_TOOLS for the tool directory).
  - The sbt launcher reads SBT_OPTS, JAVA_OPTS, JAVA_TOOL_OPTIONS, JDK_JAVA_OPTIONS,
    _JAVA_OPTIONS and SBT_NATIVE_CLIENT; a reproducible build needs them unset.
  - `dockerLocal` only: the docker CLI reads its DOCKER_* variables (DOCKER_HOST,
    DOCKER_CONTEXT, DOCKER_DEFAULT_PLATFORM and the rest).
  - Evidence: `review-02-report.md` finding 1 and `repair-02.md`.
  - Round 3 found that `JDK_JAVA_OPTIONS` and `_JAVA_OPTIONS` also affect the launcher.
    [Round 3 report](docs/agent-runs/phase-02/review-03-report.md)
- Machine tools are pinned in `toolchain/` and nowhere else (`toolchain/LEDGER.md`).
  Terraform CLI is deferred to phase 12 and is not installed.
- Routing decision: the ratified ownership map beats the work order, so empty roots were
  created by each owner, not by build-engineer (`run-log.md`, notes).

## Decisions, phase 3 (contracts)

- Human decisions of 2026-11-21 (evidence: `docs/agent-runs/phase-03/`):
  - Six dataset questions resolved; the decisions are in `resolved_questions` of
    `datasets/dataset-manifest.yaml` (`step-05c-dataset-engineer-report.md`).
  - The wire number rule is strict: integral Int, Long of magnitude at most 2^53-1,
    finite Double, true or false, no string for a number.
    It is enforced by `scholarchain.core.wire.StrictJson`, which every core record
    uses (`modules/core/MODULE.md`, `review-fairness-01.md`).
  - The Mac is the build host.
- Typesafe Config 1.4.10 is the HOCON library, in `core` only
  (`step-07-dependency-updater-report.md`).
- Large dataset fetches run only in the cloud, to S3, under SCHOLARCHAIN_CLOUD_JOB=1;
  the local cap is 100 MiB (`step-05c-dataset-engineer-report.md`).
- The P03-F1 factory amendment was approved at the phase 03 gate (f5733a7).

## Decisions, two-track mode (human, 2026-11-22)

The P04-F1 amendment (`AGENTS.md`, "Two-track mode") is committed at 3310852.
- Two tracks run until phase 10, then one orchestrator again.
- Gates are batched for phases 4 and 5 and for phases 7 and 8 only; one gate a phase
  after that.
- Track orchestrators commit on their own branch after each complete task and at phase
  end; `main` stays with the human.
- Retry cap is 5.
- Blockers are parked behind local seams, not stopped on.
- Sessions run unattended with auto-resume.
- Spark and Scala rule: use whichever Spark and Scala combination is compatible with
  what we already have (Scala 3.3 LTS core, Hadoop 3.4, EMR 7.x), cheapest correct
  first.
  It is settled in phase 6, from a spark-engineer analysis written during phase 5.

### Track 1

- Codex, `~/dev/ScholarChain-t1`, branch `track-1`.
  Claude Code ran the early phases until its usage limit.
  Codex is primary under [C1-C20](docs/agent-runs/human-decisions-2026-11-23.md).
- Final C14 in [Track 1 status](STATUS.md#track-1) permanently supersedes C2.
  The ratified model-floor commit is `3888f54acf39fb90f8605eeb88ff304b6e306150`.
- C19 orders Phase 4 and 5 repairs and their joint gate, then Phase 6.
  Track 2 now owns offline Phase 12 Terraform authorship and validation.
- Track 1 owns the Spark and Scala decision and the Python normalizer carried items.
  It owns the real Phase 6 producer fixture for P08-B9 compatibility with Track 2.
  [Restart log](docs/agent-runs/phase-04/run-log-codex-restart.md).

### Track 2

- Codex in `~/dev/ScholarChain-t2`, branch `track-2`.
  The 2026-11-23 checkpoint approved the local Phase 7/8 scope and merged it to main.
  [Decision](docs/agent-runs/phase-08/gate-decision-2026-11-23.md).
- [C1-C20](docs/agent-runs/human-decisions-2026-11-23.md) supersede earlier guidance
  where they differ.
  Both tracks use Codex and fresh review contexts with C2 model settings.
  Use coarse tasks and spec tests first, distinguish fix-now from Phase 11 follow-up,
  and use one create-only report per work order.
- Continue through gates while assigned work remains.
  Track 2 owns Phases 9, 10 and 12 under C19.
  Phase 12 is offline Terraform authoring and validation.
  Resume a single orchestrator once both tracks finish their assigned phases.
- Track 1 Phase 6 owns P08-B9 end to end, including the actual Spark output fixture,
  consumer compatibility and any Phase 7/8 contract or loader fixes needed.
  Track 2 can make a small additive shared change only if Phase 9 requires it.
- Live storage and embedding items P07-B1 and P08-B1/B2/B3 wait for Phases 14 and 15.
  Each cost-bearing step needs explicit approval under the $25 course cap.
  Serialize full sbt checks across tracks under C20.
- Submission evidence records the Claude Code and Codex periods with replay
  instructions for both.
- Phase 10 verifies REST locally with injected bounded fixtures.
  Preserve the independent route groups and durable-success evidence visibility.
  P09-B2 and deployment configuration hold the live runtime binding.
  Continue offline Phase 12 without awaiting the combined gate.
  [Corrected Phase 9/10 gate](docs/agent-runs/phase-10/gate-packet-corrected.md).
- Phase 12 foundation `9834ee1` uses a repo-local pinned Terraform and signed provider.
  The course root defines locked S3 state and private two-AZ networking.
  The foundation checks ran offline with $0 spend.
  Review the assembled root offline before any later credentialed work.
  [Foundation evidence](docs/agent-runs/phase-12/foundation-local.md).
- Phase 12 storage `043e2a5` preserves persistent vector indexes and current evidence.
  EMR can retry within the curated run path, where noncurrent versions expire in a day.
  Exact raw staging rules preserve immutable snapshots.
  [Storage evidence](docs/agent-runs/phase-12/data-local.md).
- Phase 12 execution `9e144fb` separates blocking new starts from EMR role removal.
  A later approved change must block starts, verify propagation and archive the drain
  before another approved plan may remove pipeline inputs or relax S3 protections.
  The five Bash wrappers at `7ffcf02` use approval-bound runs and read-only standalone
  smoke. Human cleanup review stays parked. The assembled Phase 12 scope spent $0
  offline. Keep live planning and any spend for a separately authorized later step.
  [Phase report](docs/agent-runs/phase-12/phase-report.md).
- Phase 9 closed locally after the human-authorized P09-B2 repair and fresh review.
  The plan has one shared scope and rejects competing scopes without narrowing either.
  Local fixture results and the live prerequisites are in the [Phase 9 closeout][p09].
  That closeout supersedes the earlier P09-B2 hold on Phase 10 runtime binding.
- P10-B1 is accepted for application-generated HTTP errors.
  JDK-native framing errors precede request exchange and application tracing.
  [Trace ID boundary][p10-traces].
- Phase 7/8 local human gate records are on `main` at `ea70a7d`.
  The offline P08-B9 producer replay is verified and the S3 handoff is still open.
  [Track 2 closeout][p09].

[p09]: docs/agent-runs/phase-09/closeout-addendum.md
[p10-traces]: docs/agent-runs/phase-09/closeout-addendum.md#phase-10-handoff

## Open decisions

- Scala 2.12 vs 2.13 Spark runtime, before phase 6 cloud runs: EMR 7.x Spark 3.5 runs on
  Scala 2.12, Scala 3 needs the 2.13 library.
  Governed by the Spark and Scala rule above; cannot be proven locally
  (`step-08-spark-engineer-report.md`).
- Whether `tests/build/check-contract.sh` becomes an alias or CI step.
- Acceptance of the environment input surface above.
- Docker is not installed, so `dockerLocal` and the image are unverified.

## Human direction for future model use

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
[Constitutional change procedure](docs/agents.md#6-escalation-policy-stated-once-here)

## Known limits of the evidence

- No test case exists yet in any test root, so `sbt check` reports 0 test cases.
- `--release 17` enforcement on a newer JDK was only partly proven (`repair-01.md`).
- The docker build success path has never run.

## Where evidence lives

- Phase records: `docs/agent-runs/phase-NN/` (human-owned): run log, one report per
  step, `review-report.md`, `repair-01.md`, `test-report.md`, `review-02-report.md`
  and `repair-02.md`.
- Tool pins: `toolchain/LEDGER.md`; library pins: `project/Versions.scala`.
- Resume point: `STATUS.md`.
- Module notes: `modules/<module>/MODULE.md`.
