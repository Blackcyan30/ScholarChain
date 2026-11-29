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
- C21 requires a complete, reviewer-checked chat brief and a new Obsidian copy.
  [Verbatim C21](docs/agent-runs/human-decisions-2026-11-23.md#c21-human-decision).
  The human ratified both constitutional files in `8b06f54`, now on `main`.
  The separate verbatim append `66d4c6d` remains on Track 1.
  [Permanent ratification](STATUS.md#permanent-c21-ratification).
  [Factory draft][track-1-c21-draft].
- The human authorized one extra P05-B7 repair and chose the original 200 gold labels.
  Disclose the absence of same-paper positives and undefined paper metrics.
  The evaluation covers 72 predicted pairs and 128 normalized-record audit pairs.
  [Archived gold evaluation][track-1-gold].
- C19 orders Phase 4 and 5 repairs and their joint gate, then Phase 6.
  Track 2 now owns offline Phase 12 Terraform authorship and validation.
- Track 1 owns the Spark and Scala decision and the Python normalizer carried items.
  It owns the real Phase 6 producer fixture for P08-B9 compatibility with Track 2.
  [Restart log](docs/agent-runs/phase-04/run-log-codex-restart.md).
- `cf74a6d` adds a shared Spark test and test-run JVM fork with a 768 MiB heap cap.
  The Group 6A producer and offline replay close local P08-B9 compatibility.
  [Producer compatibility][track-1-phase-6-replay].
- Other shared changes are the core contracts, fixtures and helper at `a2e7ec6`.
  The Phase 5 Bedrock Runtime dependency in `build.sbt` remains a shared draft.
- The Phase 6 local gate passed through `8161d04`.
  [Phase 6 gate](docs/agent-runs/phase-06/gate-packet.md).
- `b3c16fd` files the [Phase 6 submission evidence][track-1-p06-index] on Track 1.
  It reconciles the preserved prompt, early review and two replay records.
  The old [P06-B1 denial][track-1-p06-b1] lacks the command and stderr.
  `main` has yet to receive `b3c16fd`.
- For P06-B2, the human approved an offline proof against managed EMR Spark 8.2.
  It supplies Spark 4.1.3 for Scala 2.13.17.
  The human also approved fixing the cloud pipeline handoffs within the assignment.
  Any deviation from the assignment or its required versions needs professor approval.
  Any AWS spend still requires separate C13 approval.
  [Managed EMR release][track-1-emr].
- The exact offline jar ran with upstream Spark 4.1.3 and Scala 2.13.17.
  It consumed actual J09 `22b222d5` and 72 archived Phase 5 decisions from `ad8dbcdd`.
  The readback used a file-backed connector and verifies 677 artifacts and 42 manifests.
  The orchestrator independently verified all 3,431,614 indexed bytes in the final mirror.
  Its publication index SHA-256 is
  `8f09c630f53034d207c931144a62b6d71922984ed9ecd0fb0f794f43669c3189`.
  Track 2 received the exact [handoff and jar hashes][track-1-p06-handoff].
  The authored offline workflow passed Terraform validation and 38 Python tests.
  The guard denied its isolated patch check, which remains parked.
  Run the future wrapper from detached clean release R while the human gate is on `main`.
  The [launch correction][track-1-p06-launch] supersedes the first checkout instruction.
  Exact managed EMR 8.2 and real S3 remain unverified.
  One bounded run is proposed at $0.75 estimated with a $2 incremental cap.
  No AWS approval, call or spend occurred.
  [Build report][track-1-p06-package], [workflow report][track-1-p06-workflow] and
  [isolated workflow patch][track-1-p06-workflow-diff].
- The first clean P06 aggregate ran into Hadoop timeouts.
  Its solo retry passed 19 Spark and 14 adversarial tests.
  Hadoop passed 128 and failed four, including a bounded bridge J01 wrapper failure.
  Three Hadoop cases timed out after 30 seconds: XML splits, teams and graph export.
  Logs are `scholarchain-t1-p06-clean-gate.HqAv77/full-check.log` and
  `scholarchain-t1-p06-clean-gate.HqAv77/full-check-alone.log` under `/tmp`.
  The six [focused Hadoop checks][track-1-p06-hadoop] passed before this aggregate.
  The later [controlled P06 aggregate][track-1-p06-resume] passed 1,182 tests.
  It used a session-only serial Hadoop setting and excluded the Phase 5 drafts.
  The normal gate, fresh scope review and commits remain open.
- P05-B7 explicit-file regression repair passed 13 focused tests.
  The ownership guard denied the locked full check and archived gold replay command.
  Both remain open, and the denied command stays parked.
  P05-B3's duplicate-ORCID fix passed 43 focused tests and shares that verification hold.
  [P05-B7 evidence][track-1-p05-b7] and [P05-B3 evidence][track-1-p05-b3].
- P05-B4 Bedrock transport, CLI and pinned 2.59.7 dependency remain drafts.
  The CLI requires `--bedrock <model-id> <call-limit>` for live mode.
  It accepts a cap of 1 to 20 calls and disables SDK retries.
  It records request counts and provenance, uses a unique live execution ID,
  prepares output staging before opening the client and closes the client.
  Five transport tests and six latest CLI tests passed offline.
  The dependency tree and runtime classpath resolved.
  Independent rereview, assembly, full check, gold replay and live proof remain open.
  No AWS call ran.
  [Transport][track-1-p05-b4], [dependency][track-1-p05-build], and
  [CLI][track-1-p05-cli] with its [follow-up repair][track-1-p05-cli-repair].
- The earlier mixed worktree check passed 1,178 tests with three ignored.
  The clean archive at `2bdbd9ab3984fa8229d7f651fc4d980f6d08495d` first failed eight.
  Its isolated retry passed J01 and J04 and left two timeouts.
  The J01 and J04 wrapper errors preserved no underlying exception.
  Capture that exception on recurrence under P04-B11.
  The optional Hadoop API diagnostic was denied and stays parked.
  [Hadoop diagnosis][track-1-p04-diagnosis] and [denial][track-1-p04-denial].
- The Hadoop test reused an unchanged configuration and kept all 12,586 comparisons.
  All 15 focused cases passed, and the exhaustive case took 6.382 seconds.
  The Spark suite kept its coverage and passed all 11 cases with a 90-second cap.
  The locked clean archive check with only these two test diffs then exited zero.
  The result was 1,170 passed, four ignored and zero failures across 10 test runs.
  The amended log is `scholarchain-track1-check.QcMwp4/full-check-with-test-repairs.log`.
  [Hadoop repair][track-1-p04-repair] and [Spark repair][track-1-p06-repair].
- The reviewed repairs are `7a211b62b9f5b80bda66d58da4a8b42e129530a9` for Hadoop
  and `609d520bd4ab7704d8bb25b490152999a549dbcd` for Spark.
  Only their test diffs and reports follow `2bdbd9a`.
  The human ratified the latter commit as the bounded-local Phases 4 and 6 checkpoint.
  `main` at `ea70a7d3fe21ab28d2713245a8975efd059a69d6` includes both
  the bounded-local checkpoint and the C21 constitutional commit.
  Four Phase 4 and 6 human gate/hash records remain absent.

#### Track 1 resume handoff

- Track 1 remained at `66d4c6dc0c8969a8aa83270505510d0b10d925fd`.
  Continue in a fresh Codex session as directed by [Track 1 status](STATUS.md#track-1).
- Git status shows only local drafts in the following groups.
  `STATUS.md` and `PROJECT_MEMORY.md` hold this shared milestone update.
  `build.sbt`, entity-resolution sources and tests hold the parked Phase 5 candidate.
  The Hadoop exporter, receipt and driver test hold the bounded DBLP bridge draft.
  The Spark exporter, input staging, publication code and tests hold the cloud draft.
  `modules/spark/EXPORT.md` and `modules/spark/MODULE.md` are documentation drafts.
  The inbox holds original reports, handoff attachments and the isolated workflow diff.
  Keep all drafts pending review and preserve the create-only originals.
- The orchestrator saved the package and mirror under the ignored Track 1 path
  `target/p06-b2-handoff/` for a fresh session on this host.
  It includes the exact arguments, readback receipt, loader log and bounded fixture.
  The saved jar and publication index match the [handoff hashes][track-1-p06-handoff].
  A local checksum check also verified all 677 indexed files and 42 manifests.
- The J01 wrapper failure did not recur in focused or controlled runs.
  Keep its unknown underlying cause open under P04-B11.
  The four-stage Hadoop bridge has a local proof and still needs a live route.
  The proposed workflow's Hadoop mode runs J01 only.
- A source-controlled Spark 4.1.3 release build and signed setup precede staging.
  Signed staging and a separate run approval precede managed EMR 8.2 and S3 readback.
  The [resume gate][track-1-p06-resume] records the evidence and open decisions.

[track-1-phase-6-replay]:
 docs/agent-runs/inbox/20261123T172210Z-test-engineer-P06-T3-addendum.md
[track-1-c21-draft]: docs/agent-runs/inbox/20261123T234310Z-factory-engineer-C21.md
[track-1-gold]: modules/entity-resolution/evaluation/p05-b5-reviewed-evaluation.md
[track-1-p06-b1]: docs/agent-runs/inbox/20261123T174135Z-documentation-engineer-P06-B1.md
[track-1-p06-index]: docs/agent-runs/phase-06/submission-evidence-index.md
[track-1-emr]:
 https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark820-release.html
[track-1-p06-package]:
 docs/agent-runs/inbox/20261124T022538Z-build-engineer-P06-B2-inventory-bridge.md
[track-1-p06-handoff]:
 docs/agent-runs/inbox/20261124T022538Z-build-engineer-P06-B2-inventory-bridge-handoff.md
[track-1-p06-workflow]:
 docs/agent-runs/inbox/20261124T022706Z-infra-engineer-P06-B2.md
[track-1-p06-workflow-diff]:
 docs/agent-runs/inbox/20261124T022706Z-infra-engineer-P06-B2-workflow.diff
[track-1-p06-launch]:
 docs/agent-runs/inbox/20261124T023255Z-infra-engineer-P06-B2-launch-correction.md
[track-1-p06-resume]: docs/agent-runs/phase-06/gate-packet-p06-b2-resume.md
[track-1-p06-hadoop]:
 docs/agent-runs/inbox/20261124T023057Z-hadoop-engineer-P06-B2-dblp-output-path.md
[track-1-p05-b7]:
 docs/agent-runs/inbox/20261123T234350Z-entity-resolution-engineer-P05-B7.md
[track-1-p05-b3]:
 docs/agent-runs/inbox/20261123T235200Z-entity-resolution-engineer-P05-B3.md
[track-1-p05-b4]:
 docs/agent-runs/inbox/20261123T234715Z-entity-resolution-engineer-P05-B4.md
[track-1-p05-build]: docs/agent-runs/inbox/20261123T234514Z-build-engineer-P05-B4.md
[track-1-p05-cli]:
 docs/agent-runs/inbox/20261124T000107Z-entity-resolution-engineer-P05-B4-CLI.md
[track-1-p05-cli-repair]:
 docs/agent-runs/inbox/20261124T000429Z-entity-resolution-engineer-P05-B4-CLI-repair.md
[track-1-p04-diagnosis]:
 docs/agent-runs/inbox/20261123T234953Z-hadoop-engineer-P04-B11-clean-diagnosis.md
[track-1-p04-denial]:
 docs/agent-runs/inbox/20261123T235046Z-hadoop-engineer-P04-XML-TIMEOUT.md
[track-1-p04-repair]:
 docs/agent-runs/inbox/20261123T235300Z-hadoop-engineer-P04-XML-TIMEOUT-FIX.md
[track-1-p06-repair]:
 docs/agent-runs/inbox/20261123T235215Z-spark-engineer-P06-clean-check.md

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
