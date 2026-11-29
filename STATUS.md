# ScholarChain status

## Shared

- Phase 03 is ratified at 542da44; the gate is recorded in f5733a7
  ([gate](docs/agent-runs/phase-03/human-gate.md),
  [report](docs/agent-runs/phase-03/phase-report.md)).
- The P04-F1 two-track amendment (`AGENTS.md`, "Two-track mode") is committed at
  3310852.
- Two tracks run until phase 10, then one orchestrator again; `main` is the merge point
  and only the human changes it.
- Constraints:
  - No AWS and nothing that costs money without the human's sign-off; budget $25.
  - sbt and every check run on the Mac after `source toolchain/env.sh`.
  - uPickle is the only JSON library; core code imports it through `StrictJson`.
  - Module owners never edit the build.
  - No big data on the dev machine; every `--full` fetch is cloud-only.
- Contracts: [modules/core/MODULE.md](modules/core/MODULE.md).
- Carried, not track-specific:
  - `tests/build/check-contract.sh` is not in `sbt check` (about one minute).
  - Docker is not installed on the Mac, so `dockerLocal` is unverified.
  - Factory follow-ups: guard-dangerous false positives, the `(^|/)secrets/`
    pre-commit block, stale lines in `docs/agents.md`, the Opus floor for `.gitkeep`
    tasks.
- BLOCKED-ON: none.

## Track 1

### Latest C14 decisions, November 24

```text
C21 amendment (C14 human decision, typed by me). Record it verbatim in the decisions
file under C21. I could not tell from your briefs that you were simply waiting for my
yes. From now on:
1. First line of every brief: "WAITING ON YOU: <one plain sentence>" or
   "NOT WAITING ON YOU: I keep going with <next step>".
2. Each item in "What you need to do" says in everyday words what I am agreeing to.
3. Every real decision (not FYI or Run items) lists at most 3 options, recommended
   first: what happens, why or the tradeoff, and "To choose A, paste: <exact line>".
   For a simple yes or no: "If you say yes, I will <action>. If no, <what happens>."
4. Write for a smart person who has not seen the code. No test file names, line
   numbers, task IDs or internal terms (land, aggregate, marker, refs, scope) in the
   top part; technical detail goes only under each numbered section.
5. Anticipate: use what I already decided or approved, do not ask what you can work
   out, hand me the finished command or reply, and state your assumption in one line.
6. End with one reply block that picks all your recommended options.
```

```text
Change of plan (C14 human decision, typed by me). Park the $0.01 saved AWS plan and
the $6 Hadoop proposal. This message grants no live AWS change or spending approval.
Do not wait for me except for AWS spend or a constitutional change; park it, keep
going, and put it in the next brief. Commit each reviewed task as soon as its check
passes.

1. Close Phase 11, $0:
   a. service-engineer: the packaged query, graph and worker roles start with
      production bindings from config. Verify through the packaged entry points, against
      local stand-ins, that a collaboration query returns an evidence ID and the API
      retrieves that evidence. The spec can grade zero without this, so it is first.
   b. storage-engineer: Neptune loads only the verified file set from a dedicated
      prefix; a test adds an extra CSV and proves the loader refuses.
   c. infra-engineer: the enriched Spark launcher targets EMR Spark 8.2.0; a local test
      proves it consumes the Hadoop output and writes the expected graph files.
   d. infra-engineer: cleanup refuses to touch the evidence archive, its KMS key and the
      state backend, needs a reviewed delete list and before and after inventories, and
      stays human-only and disabled until I approve.
   Independent review, re-review where findings require it, then the Phase 11 gate.
2. Close the offline Phase 12 and 13 work: re-review the new infrastructure changes and
   rehearse check, packaging, smoke, evidence archive and teardown from the clean
   checkout I created at ~/dev/ScholarChain-release. Teardown is automatic after
   evidence is archived: EMR auto-terminates, NAT is removed, ECS scales to zero, and
   Neptune is deleted (stopping it still bills storage and it restarts after 7 days).
   Test teardown for success, failure and a launch that never starts.
   CloudWatch: at most 3 dashboards of at most 50 metrics each, so they stay in the
   free tier, organized by purpose (service health for the Phase 14 smoke, pipeline,
   and elasticity for Phase 15). Create them once at deploy and keep them through the
   final run; export each as JSON and a screenshot into the evidence archive before
   cleanup deletes them.
   Then give me the command to merge track-1 into main and the gate-record command for
   Phases 5, 11 and 13, plus an updated Phase 12 record if its scope changed, and list
   any gate evidence that still needs AWS.
3. Prepare the Phase 14 handoff offline. List what I must set up (which of my profiles
   default, scholarchain-project or scholarchain-readonly to use, the state bucket,
   the backend config). Once I confirm the profile, you may run read-only checks only:
   identity, EC2 and EMR vCPU quotas, Neptune and S3 Vectors availability in us-east-2,
   and Bedrock model access for the models we use. Propose a small deployed smoke test:
   load a known-answer sample (the 12.6 KB data is fine), ask the deployed API a
   collaboration question, and retrieve its evidence. The Hadoop-only run is an
   optional diagnostic. Price Phase 15's integrated run (at least 100,000 DBLP works)
   and the required experiments separately: dataset sizes, cheapest compatible
   instances (on-demand primary and core, spot only for extra task nodes), runtime, new
   versus retained costs and teardown, and the combined total against the $25 cap.
4. At 22:00 CST, if the release is not ready, bring me the exact blocker, the time left
   and the safest options for keeping marks. Keep doing offline work meanwhile. Any live
   AWS action comes back to me for a separate approval.
```

### Earlier C14 approval

```text
Approve both Phase 5 decisions: the reviewed local Phase 5 scope with the recorded
gold-set limits, and landing the P10-T7 service repair first, then the separate
Phase 5 commit and its gate. Step 7: I approve the major pin Versions.spark 3.5.9 to
4.1.3 for EMR 8.2.0 (C14 override, typed by me); dependency-updater applies it after
the Phase 5 commit, through the queue, with C22 review. Land now: commit each
reviewed task separately as soon as its check passes (P10-T7, then Phase 5, then the
step 9 Hadoop driver after its review). From now on do not wait for me on anything
that is not AWS spend or a constitutional change: park it, keep going, and put it in
the next brief.
```

### Standing decisions

- The Spark 3.5.9 to 4.1.3 pin is approved.
- Do not wait for the human except for AWS spend or a constitutional change.
- Commit each reviewed task as soon as its check passes.

### Track 1 harness switch, November 29

Continue in Claude Code, Opus high, in serial mode on `track-1`.
This handoff supersedes the earlier Codex restart and November 25 deadline.
The deadline is Monday, November 30, 2026, 23:00 CST (December 1, 05:00 UTC).
If the paid release cannot be made ready, prioritize the verified offline submission.

Merge `d577ac3` integrated the reviewed offline release `8ccfa6e`.
The human confirmed the later Phase 5 gate commit `43d05c0` was pushed.
The clean `main` checkout and local `origin/main` both show `43d05c0`.
The **UNREVIEWED** Track 1 preservation checkpoint is
`1f873c0bbdca88c1ac1265a95c6ac8de67fcbe86` and stays off `main`.
It preserves 15 **UNREVIEWED** code/test paths, 31 inbox records, the Phase 5 hold
packet and the human cleanup diff.
Byte comparison, secret scan and script-only whitespace checks passed.
Full checkpoint whitespace flagged preserved patch context and Markdown breaks.
Behavior remains unreviewed.
The generated `scripts/tests/__pycache__/` remains outside the checkpoint.
Only the next harness starts implementation or the approved AWS reads.
Preserve the checkpoint drafts, original inbox reports and ignored evidence.

#### Work orders in order

1. **Phase 13 R4, infra-engineer, then fresh code-reviewer.** Start the one bounded
   watcher-retry repair explicitly approved for Claude Code, then re-review it.
   R3 exits on signed SSM version `:4` versus observed `:8`, or failed lookup,
   before recovery inside the deadline because those errors bypass its retry lane.
   Keep a bounded retry, reject a still-invalid pointer and reverify the drain.
   Prove success, failure and no-launch with provider-free fixtures.
   Verify archive readback before deletion and exact post-retirement inventory.
   Draft files are `scripts/teardown-window.sh`, `scripts/plan.sh`,
   `scripts/deploy.sh`, `scripts/lib/phase12_ops.py`,
   `scripts/lib/window_teardown.py`, `scripts/lib/retirement_core.py`,
   `scripts/lib/retirement_io.py`, `scripts/lib/dashboard_capture.py`,
   `scripts/tests/test_window_teardown.py` and `scripts/tests/test_dashboard_capture.py`.
   Independently re-review the repair and keep the Phase 13 gate open until ready.
   If R4 cannot close the finding, park the paid release and brief the human.
   A separate release prerequisite is the signed private loader reconciliation.
   Require proof that the exact ECS task stopped or never started and its native
   Neptune load is terminal or verified absent before automatic retirement apply.
   Hold deletion when either state is running or unknown and preserve the evidence.
   Both recovery and loader reconciliation must pass before a paid release.
   [R3 evidence and clean rehearsal][p13-c14].
2. **Phase 11d, infra-engineer and fresh code-reviewer.** Use the human-supplied
   [cleanup diff][p11-cleanup-review] as review input.
   The previous independent review was blocked by the guard after 34 author tests.
   Drafts cover `scripts/cleanup.sh`, `scripts/lib/course_cleanup.py`,
   `scripts/lib/course_cleanup_cli.py`, `scripts/tests/test_course_cleanup.py` and
   `scripts/tests/test_course_cleanup_cli.py`.
   Verify protection for the grading archive, its KMS key and the state backend,
   the reviewed delete list and before and after inventories.
   Cleanup is disabled and human-only.
   Never execute it in an agent session.
   The Phase 11 gate remains open after reviewed local proofs for 11a to 11c.
   [Phase 11 evidence][p11-c14-checkpoint].
3. **Phase 12, infra-engineer and code-reviewer.** Check the exact revised source
   under `infra/terraform/environments/course/` through an authorized provider
   validation path, and report any denial verbatim.
   Relevant reviewed commits are runtime/admission `8094100`, private task
   binding `93d65e3` and fixture-only repair `aa55c88`.
   Review changed infrastructure and the eventual exact saved plan separately.
   The changed scope still needs human gate acceptance.
   [Phase 12 evidence and prior denial][p12-c14].
4. **Phase 14, Claude Code preflight, then infra-engineer and deploy-engineer.**
   Use only `scholarchain-readonly` in `us-east-2` for the authorized listed reads.
   Run identity first and record the account the profile resolves to.
   The human supplied no expected account ID.
   Compare against a known course account ID if available and stop on a mismatch.
   The other approved reads are EC2 and EMR quotas, Neptune orderability, S3
   Vectors availability and Titan Embed v2 and Nova Lite Bedrock model access.
   Use the [exact preflight commands][p14-preflight], without changing any settings.
   The state bucket, API configuration secret, ACM certificate, HTTPS hostname
   and allowed operator IPv4 CIDR do not exist.
   The previous assumption of an existing state bucket was wrong.
   Draft the encrypted, versioned private Ohio state bucket and lock setup,
   backend config, owner label and expiry offline.
   Account separately for API configuration, certificate, DNS and narrow ingress.
   Provisioning, writes and spend all require fresh approval.
   The signed private launcher and retirement reconciliation remain open after
   the reviewed service command `e9ed015` and Terraform task binding `93d65e3`.
   Inputs include `neptune_loader.tf`, `scripts/lib/phase12_ops.py` and the
   service's `NeptuneLoadCommand.scala` and `NeptuneLoadConfig.scala`.
   After separate approval, verify sample binding and CSV freeze before signing a
   fresh retirement plan, then sign the private launch separately.
   Use the 12,587-byte DBLP sample, deployed collaboration query and evidence GET.
   Keep Hadoop-only as an optional diagnostic.
   [Setup, signed order, and smoke expectations][p14-c14].
5. **Phase 15, implementation owners and experiment-engineer.**
   Close these four blockers offline before proposing the integrated run or A-F.
   - Dataset-engineer, hadoop-engineer and infra-engineer own the larger input.
     The J09 Hadoop launcher pins the 12,587-byte sample and exact hash.
     Use `datasets/dataset-manifest.yaml`, `scripts/lib/bounded_hadoop_publication.py`
     and course `emr.tf` and `workflow.tf` to prove a bounded cloud-side producer
     stages at least 100,000 DBLP works with pinned enrichment and checksums.
   - Spark-engineer and infra-engineer own the handoff above the current Spark
     staging caps of 64 MiB and 256 objects.
     Prove the larger J09 handoff fits reviewed object/byte limits in `workflow.tf`,
     `scripts/lib/phase12_ops.py` and the Spark export contracts.
   - Infra-engineer owns EMR scaling and run limits.
     Enriched EMR has a fixed primary and core, no burst scaling, a 57-minute
     workflow limit and a 10-minute Spark step limit.
     Prove bounded capacity, timeout and scale-in/out settings in `workflow.tf`
     before running the baseline and burst manifests.
   - Infra-engineer owns ECS scaling with service-engineer for runtime evidence.
     ECS allows zero or one task per service and has no load-driven scaling.
     Prove bounded policies and metrics in course `runtime.tf`,
     `runtime_variables.tf` and `observability.tf` before backlog and load runs.
   The embedding queue producer, bounded runtime reader (32 MiB and 100,000 rows),
   signed loader launch and native retirement reconciliation still need proof.
   Use `experiments/phase15-course/` for the seven reviewed drafts at `87eb099`.
   Stage A dispatcher `b192ac1` has local proof and no deployed trace.
   Preserve raw observations, failures and reproducible plots when runs are approved.
   [Size and scaling gates][p15-size-gates].

#### Verified offline release and submission fallback

Phases 11a to 11c proved packaged evidence readback, extra Neptune CSV refusal
and a local Hadoop-to-Spark graph replay for the EMR Spark 8.2.0 launcher.
The Spark library pin from 3.5.9 to 4.1.3 (`9b0c00a`) remains approved.
`~/dev/ScholarChain-release` is clean and detached at `aa55c88` after the human moved it.
That exact source passed 1,486 Scala tests with three ignored and 181 operations
tests with three skipped, plus package, loopback smoke, the real DBLP eight-citation
test and the private loader's 334-row replay with local stand-ins.
The verified local `offline-final-rehearsal` archive manifest SHA-256 is
`4d4911819e9670bb08d647c3d07c8b6dca8924c38071f7fe1af0b01748ba9fee`.
The retained full backend-free provider validation applies only to `d0fb346`.
No newer provider check outcome has been observed. [Commands and receipts][p13-c14].

For the pinned offline recording, use the exact `bc1dec4` package, checkout and
archive in the [demo run sheet][p17-demo], even though the release checkout now
points to `aa55c88`.
The [report draft][p17-report] and [30-question benchmark][p16-questions] are ready
for local submission work.
Leave managed results unfilled until observed.
Keep only samples on the Mac and acquire bounded corpora in cloud after approval.

#### Ohio budget assumptions from Phase 14

These are November 24 public-price forecasts in USD before prior spend and tax.
Assume standard Ohio rates, no credits and room for three free dashboards.
Use one verified `m6g.xlarge` On-Demand primary and core if orderable for EMR 8.2.0.
The pair is $0.386/h plus $0.021/h EBS.
The current launcher uses `m5.xlarge`.
Only up to two extra task nodes may use Spot, priced at On-Demand in the estimate.
Run Hadoop and Spark sequentially for vCPU headroom.
Allow $0.050/h for NAT and its IPv4 plus traffic, $0.0405/h for one ALB with one
LCU and two IPv4s, and $0.0395/h for four small ARM Fargate tasks.
Allow $0.1608 to $0.3216/h for one Neptune serverless writer plus storage and I/O.
Check the cheaper `db.t4g.medium` smoke option for orderability before using it.
Price embedding, synthesis, vector storage, queries, logs and retained state as in
the [detailed pricing assumptions][p14-prices].

| Work | Input and time limit | Estimate |
| --- | --- | ---: |
| Phase 14 smoke | 12,587 B sample, <=2h services, <=45m EMR | $1.23 |
| Integrated run | >=100k DBLP + pinned enrichment, 4h EMR, 5h NAT | $3.69 |
| A. Baseline | Same 100k, 3h minimum EMR capacity | $1.50 |
| B. Burst | Start at 250k, target >=1M edges, 5h EMR, 4 Spot node-hours | $3.34 |
| C. Backlog | Controlled 1k-chunk split of the 10k corpus, <=1h | $0.45 |
| D. Load | 1/10/50/100 clients, <=600 requests, <=45m | $0.75 |
| E. Retrieval | 30 questions x 3 modes, <=90 queries, <=30m | $0.30 |
| F. Recovery | One controlled failed message, <=30m | $0.30 |
| Shared C-F | 3h Neptune, NAT, ALB, and four capped Fargate tasks | $1.36 |
| Retained | First-month storage, keys, secrets, DNS, and logs | $2.70 |
| **Combined** | Before tax, credits, or prior course spend | **$15.62** |

The cap is $25 all-in, with prior spend unverified.
The proposed $20 planning limit reserves $4.38 within it and leaves $5 for prior
spend or remaining work.
The `m5.xlarge` fallback adds $1.32 and three chargeable dashboards add $9.
Together they total $25.94 before reserve or prior spend and exceed the cap.
The original $0.01 AWS plan and $6 Hadoop proposal stay parked.
Reprice the smoke for private task startup and logs, and any extra release/NAT time.
The integrated run includes 10,000 vector chunks at an assumed 2.25 seconds each,
or about 6.25 worker-hours and up to four elapsed hours with two workers.
The five-hour integrated NAT forecast assumes measured overlap or faster ingestion.
Budget roughly three more NAT hours if both stages use their full window in sequence.
Reuse A only with the same inputs and measurements, to save $1.50.
Price retained snapshots and ALB hours until separately approved removal.
Keep at most three dashboards with at most 50 metrics each throughout the final run.
Create them once at deploy for service health, pipeline and elasticity.
Archive each JSON plus screenshot before removal.

#### Verify and resume

Keep C21 briefs, C22 independent reviews and C23 queued checks in force.
Use the [standing decisions][t1-switch-decisions].
Record human-only gates and pending choices in one Obsidian brief and continue
offline work that has no dependency on them.
Commit each reviewed passing task on `track-1` and preserve unrelated drafts.
Run the following read-only checks first in the worktree.

```sh
git status --short
git log -5 --oneline
git rev-parse HEAD main origin/main
git worktree list
bash .agents/render.sh --check
```

For R4, use the provider-free operations suite and a queued shared check after changes.
The pinned Terraform path below is local to this machine.

```sh
export SC_TERRAFORM=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools/terraform
SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests
bash scripts/locked-check.sh check
```

Start the incoming harness with this command.

```sh
cd ~/dev/ScholarChain-t1
claude 'Read the Track 1 harness switch in STATUS.md and continue.'
```

[p11-c14-checkpoint]: docs/agent-runs/phase-11/phase-report-c14-offline.md
[p12-c14]: docs/agent-runs/phase-12/runtime-retirement-c14-checkpoint.md
[p13-c14]: docs/agent-runs/phase-13/offline-release-rehearsal.md
[p14-c14]: docs/agent-runs/phase-14/offline-handoff.md
[p11-cleanup-review]: docs/agent-runs/phase-11/human-cleanup-diff.txt
[p14-preflight]:
 docs/agent-runs/phase-14/offline-handoff.md#read-only-preflight-after-confirmation
[p14-prices]: docs/agent-runs/phase-14/offline-handoff.md#ohio-cost-estimates
[p15-size-gates]:
 docs/agent-runs/phase-14/offline-handoff.md#evidence-and-size-gates-before-phase-15
[p16-questions]: modules/rag/evaluation/collaboration-v1.json
[p17-demo]: reports/demo-run-sheet.md
[p17-report]: reports/final-report.md
[t1-switch-decisions]: docs/agent-runs/human-decisions-2026-11-23.md

### Superseded fresh-session handoff

Historical baseline and evidence.
Use the current serial checkpoint above for task order and AWS authority.

Fresh-session handoff for Codex `gpt-6.2-sol` high in serial mode on `track-1`.
The tracked checkpoint before this handoff was `b440173` and `main` was `4c6e712`.
The branches diverge. The exact reviewed Hadoop candidate is listed below.
No source edits or tasks are in flight.
Preserve the 17 untracked inbox files, including the new handoff report.
Keep `docs/agent-runs/phase-05/gate-packet-c24-hold.md` and ignored build evidence.

```sh
cd /Users/talha/dev/ScholarChain-t1
codex 'Read Track 1 STATUS.md and continue serially from the fresh-session handoff.'
```

First run `git status --short`, `git rev-parse HEAD main` and `git worktree list`.
Read the standing decisions, C1 to C24 and the current [Phase 11 gate][p11-gate].
If the release checkout passes the checks below, route the staging dry run first.
Otherwise park it and start with the local production binding reproduction below.
Route through the owning roles and C22.
Use `scripts/locked-check.sh check` for changed sources under C23.

**Done.** P10-T7 `3741eb3` landed before accepted local Phase 5 `feba542`.
The byte-identical 200-pair replay retains the 11-label waiver.
[Replay][c24-p05-addendum].
Spark `9b0c00a` reproduced its isolated JAR and passed 1,418 tests with three ignored.
Hadoop driver `bdbce80` and EMR wiring `3d0b40b` passed scoped reviews separately.
The local sample produced four stage receipts, 264 J09 accepts and 107 v3 pairs.
[Driver][c24-step9-driver] and [workflow review][c24-step9-review].
P11-F1 through F4 landed after scoped reviews and P11-D landed at `b440173`.
The last queued Scala check passed 1,429 tests with three ignored.
The offline scripts passed 105 tests. [Phase 11 evidence][p11-report].

**Phase 11 remains REQUEST_CHANGES.** Four major findings are open.

- Enriched Spark launch, infra-engineer. `workflow.tf` under the course environment
  still selects EMR 7.14.0 with Scala 2.12 for the legacy enriched route.
  Route the launch to EMR Spark 8.2.0 with Apache Spark 4.1.3.
  Prove package selection offline before asking for a separate managed run.
  [Pin evidence][c24-spark-pin].
- Neptune input, storage-engineer. `Neptune.scala` can load unindexed CSV from a
  requested S3 prefix. Seal the exact CSV set and validate typed graph evidence.
  Reject an extra CSV in a local test before any managed load. [Finding][p11-report].
- Runtime bindings, service-engineer. Packaged query, graph and worker exited 1.
  Trace `ServiceConfig.scala` and its callers, wire production composition and test
  packaged startup for all three using local fixtures. [Finding][p11-report].
- General cleanup, infra-engineer. P12-B3 drafts remain excluded after a review
  identified grading-archive deletion risk. `scripts/lib/phase12_ops.py` lacks
  cleanup dispatch. Preserve the guard denial, route permitted offline authorization,
  protected-resource and inventory tests, then ask the human to resolve the blocked
  source review. The human alone can run cleanup. [Operations record][handoff-ops].

**Hadoop checkout and cloud decisions.** No AWS calls or spend are authorized.

- P11-B2 is parked on the checkout guard. Only the human creates the clean detached
  checkout at `fd2a72d3301f0c67e23e8f58a2ff71217733790d`:

  ```sh
  cd /Users/talha/dev/ScholarChain-t1
  git worktree add --detach ~/dev/ScholarChain-release \
    fd2a72d3301f0c67e23e8f58a2ff71217733790d
  ```

  If the checkout exists, verify it with these read-only commands:

  ```sh
  cd ~/dev/ScholarChain-release
  git status --porcelain
  git rev-parse HEAD
  git branch --show-current
  ```

  Status and branch outputs must be empty.
  The HEAD output must be `fd2a72d3301f0c67e23e8f58a2ff71217733790d`.
  If any check differs or fails, leave the checkout alone and keep P11-B2 parked.
  Infra-engineer then runs the local staging dry-run command in the priced plan
  and records the emitted `target/hadoop-stage-manifest.json` SHA-256.
  The attempted checkout denial is in [parked evidence][p11-blocks].
- $0.01 first gate only. After explicit C13 approval and verified account, profile,
  existing backend and $6 remaining, use `scripts/plan.sh --operation foundation`
  with the inert Ohio variables and return the saved plan hash and changes.
  The Hadoop-only proposal estimates $5.40 with a $6 planning ceiling.
  The first approval grants only the saved plan. Later live steps require separate
  signatures. [Exact commands and receipts][handoff-plan].
- Paid enablement stays blocked. `scripts/lib/phase12_ops.py` cannot obtain drain
  evidence if StartExecution never creates the run. Infra-engineer must verify a
  shutdown procedure for absence before enabling starts or NAT. Obtain separate
  C13 approval for any live validation. [Shutdown gate][handoff-plan].

**Other open follow-through.**

- P11-B1 and optional JVM and package probes remain guard-parked. Use the existing
  static and package evidence until the guard condition changes. [Denial][p11-blocks].
- Phase 5 human gate and commit records follow reviewed `main` integration.
  The human records the accepted ancestry. Direct J04 conflict-only ingest and live
  Bedrock are open. Entity-resolution-engineer can start with a conflict-only fixture
  and keep the recorded gold limits.
  Gate the live proof separately. [Accepted scope][c24-p05-accepted].
- Live S3 Vectors, Bedrock, elasticity and end-to-end integration have no run proof.
  `scripts/run-experiment.sh` is preflight-only. Prepare manifest-bounded experiments
  locally and request approval before cloud execution. [Evidence][p11-report].
- Integration, final tag and submission evidence are pending. Use the existing
  [assignment checklist][handoff-deliverables] to reconcile the report, demo video,
  experiment metrics and cleanup inventories before the human finalizes `main`.

### C14 fresh-session stop

```text
Graceful stop for a fresh session (C14 human decision, typed by me). You have been
idle at the AWS gate and your context already compacted once.
1. Start nothing new.
2. documentation-engineer updates the STATUS.md handoff and commits it: each open
   item with its state, files and exact next step, the four open Phase 11 major
   findings, and my standing decisions (do not wait for me except AWS spend or a
   constitutional change; commit each reviewed task as soon as its check passes).
3. End with the line STOPPED FOR FRESH SESSION.
```

[c24-p05-accepted]: docs/agent-runs/phase-05/gate-packet-c24-accepted.md
[c24-p05-addendum]: docs/agent-runs/phase-05/phase-report-c24-acceptance-addendum.md
[c24-spark-pin]: docs/agent-runs/phase-06/spark-4.1.3-pin.md
[c24-step9-driver]: docs/agent-runs/inbox/20261124T115919Z-hadoop-engineer-C24-STEP9-R2.md
[c24-step9-review]: docs/agent-runs/phase-12/review-c24-step9-r3.md
[p11-report]: docs/agent-runs/phase-11/phase-report.md
[p11-blocks]: docs/agent-runs/phase-11/phase-report.md#parked-local-probes
[p11-gate]: docs/agent-runs/phase-11/gate-packet.md
[handoff-plan]: docs/agent-runs/phase-11/aws-hadoop-plan.md
[handoff-ops]: docs/agent-runs/phase-12/operations-local.md
[handoff-deliverables]: docs/spec/assignment.md#required-deliverables

### Step 3 hook gate (historical)

Ratification landed at `a765743`, superseding the original gate and resume steps.

- The R2 hook draft passed fresh C22 re-review. Two carried findings closed and
  the reviewer found no repair regressions. The C21 gate brief was vetted.
- R2 passed 10/10 danger fixtures and the validator checked 1,279 paths.
  R1's 31/31 ownership tests and 158/158 routing tests per harness cover inputs
  unchanged by R2. [R2 review evidence][hook-r2] and [R1 fixture evidence][hook-r1].
- The proposed scope covered the six paths in the [R2 patch][hook-r2-patch].
  SHA-256: `5d3a19c20b6ab4ab5e6b25cf6385a6c62fb9f9628526250019c80b2ee7e608c7`.
- The independent live Git configuration probe previously hit the old guard.
  [Denial evidence][hook-gate-milestone].

[hook-r2]:
 docs/agent-runs/inbox/20261124T093406Z-factory-engineer-C24-HOOK-GATE-R2.md
[hook-r2-patch]:
 docs/agent-runs/inbox/20261124T093406Z-factory-engineer-C24-HOOK-GATE-R2-diff.diff
[hook-r1]:
 docs/agent-runs/inbox/20261124T093052Z-factory-engineer-C24-HOOK-GATE-R1.md
[hook-gate-milestone]:
 docs/agent-runs/inbox/20261124T093718Z-documentation-engineer-C24-hook-gate.md

### C23 memory gate amendment

```text
C23 amendment (C14 human decision, typed by me). The build queue's memory gate is too
strict: on this 8 GB Mac the kernel sits at "warn" while swap works fine. After your
current step, route to infra-engineer: in scripts/lib/locked_check.py wait only while
the level is critical, never longer than 10 minutes, then start sbt anyway and print
"memory critical for 10 min, running anyway". Warn never blocks. Update its test for
both cases, review under C22, commit. One line in the decisions file. No brief needed.
```

### C23 low-memory build amendment

```text
C23 amendment (C14 human decision, typed by me). This Mac is weak (8 GB, heavy swap),
so builds must keep memory flat, not fast. After your current step:
1. infra-engineer: in scripts/lib/locked_check.py, wait only while the level is
   critical, never longer than 10 minutes, then run anyway and print one line. Warn
   never blocks. Update its test.
2. build-engineer: run one test task at a time across all modules
   (Global / concurrentRestrictions with Tags.limit(Tags.Test, 1)), and cap sbt's own
   JVM in .sbtopts at -J-Xmx1536m. Keep the Spark fork at 768m. Show sbt check still
   passes through the queue, and report its wall time.
3. Agents run only their module's tests while working (for example hadoop/test), and
   the full sbt check once per task, at the end.
One review under C22 for both, one commit each, one line in the decisions file.
No brief needed.
```

### Earlier Track 1 notes (historical)

- Codex. Local Phases 4 and 6 approved at `609d520` with 1,170 passes.
  `main` at `ea70a7d` includes it and C21 `8b06f54`.
  Track 1 at `66d4c6d` diverges from `main`; a fast-forward is unavailable.
  Phases 4 and 6 still need `human-gate.md` and `commit.txt` each.
- The earlier Phase 5 REQUEST_CHANGES was superseded by the passed aggregate and
  gold replay and [accepted local scope][c24-p05-accepted].
- Track 2 received [Spark proof][p06-offline] and [launch correction][p06-launch].
- P06 serial Hadoop control passed 1,182 tests, with four ignored and zero failed.
  The scratch aggregate covered the Hadoop and Spark drafts on the standard pin.
  The Spark 4.1.3 jar and 677 indexed outputs passed offline hash readback.
  See the [resume gate][p06-resume] for scope, exact refs and review evidence.
- [C22 review discipline][c22].
- [C23 build queue first][c23].
- [C24 serial mode][c24].

### Parked

- P11-B3, infra-engineer and the human: manual cleanup re-review was denied.
  Preserve the uncommitted draft and use the approved review path before acceptance.
  [Exact denial and state][p11-c14-checkpoint].
- P04-B11: capture cause on recurrence. P04-B15 and P04-XML-TIMEOUT denied.
- Resolved P05-B7: the original guard denial predates the passed aggregate and gold
  replay. [Acceptance evidence][c24-p05-addendum].
- P06-B1: [filed evidence][p06-evidence] `b3c16fd` and C21 `66d4c6d` await merge.
- P06-B2, human: isolated workflow patch check denied.
  Optional `javap` and cleanup probes are parked with their owners and evidence.
  The [reproducible Spark 4.1.3 build][c24-spark-pin] is complete.
  EMR still needs signed setup, staging and run approval.
  The earlier Spark-only proposal is superseded for the current gate.

### C14 human decision, final

```text
C2 final (C14, record it verbatim in your STATUS.md section; after any compaction it
  replaces C2 in docs/agent-runs/human-decisions-2026-11-23.md):
  - Every agent runs on the model and effort in its .codex/agents file, which is
    gpt-6.2-sol high for every role since commit 3888f54. The orchestrator also runs
    gpt-6.2-sol high.
  - Every spawn_agent call sets agent_type to the owning role. Never spawn untyped.
  - Never ask for a model or reasoning effort at spawn time; Codex ignores it on typed
    spawns. No Astra and no medium or low effort for any role.
  - A second repair round on the same finding is a fresh owner agent, told to take a
    different approach, with the reviewer's reproduction as its first failing test.
  - Report MODEL lines are self-reported. If a model must be proven, read the agent's
    rollout file under ~/.codex/sessions (turn_context "model").
```

### C21 human decision

```text
C21 (C14 human decision, typed by me in chat. Record it verbatim in your STATUS.md
section and in docs/agent-runs/human-decisions-2026-11-23.md, and follow it after any
compaction.)

The human brief. I talk only to you now and I read only the chat. I do not open
reports, gate packets, STATUS.md or notes. If something is not in your chat message, I
will not know it. Write a brief at every gate, when nothing unparked remains, before a
cut-off, and whenever I ask about progress or what to do. Give full detail. Be as long
as needed to be complete, in short plain sentences, with no padding.

SWEEP FIRST, from files, not memory. By default the scope is the work you are running
now: the current phase or phases of your track. When I ask for the whole project,
sweep every phase and both tracks.
In scope:
- The Parked items, reports, deferred.md and gate packet of the current phases.
- Carry-forward: open items from earlier phases that touch the current work. Search all
  reports for MANUAL ACTION REQUIRED and RISKS that are not none and that name a
  current phase, its module, or a later AWS run of it; read only those hits.
- The spec and rubric items of the current phases. Flag anything that would lose marks,
  or that would not run on AWS as built: runtime or version mismatches, output that
  never reaches S3, missing production wiring, missing evidence.
- git status of your worktree. Uncommitted work is a risk of loss; say how big it is.
- The other track only where its open items block or change yours.
Materiality: report what has a real chance of costing marks, the deadline, money or
finished work. Leave out unlikely edge cases and nits, or give them one line under
Parked. Do not start new work to chase them.
Mark each item resolved (cite where) or open. Every material open item goes in the
brief.

THE BRIEF, in this order:

What you need to do: a numbered list of every action that is mine, one line each,
pointing to its section below.

Bottom line: main and track commit SHAs and whether main can fast-forward, what is
committed vs only in the worktree, hours left to Wed Nov 25 23:00 CST, phases done
and left, on track or not, and any time lost waiting on me.

Then one section per problem or decision, ranked by risk to marks or the deadline,
with the heading "## N. <plain title> · <ID> · <Decide | Approve | Run | FYI>":
- What is wrong: concrete facts (versions, files, counts, an example input). Say what
  is verified and what is inferred or unproven, and the evidence.
- Why it matters: marks (name the rubric or spec item), deadline, money, lost work,
  and what it blocks later.
- Options: at least the simplest and the cheapest correct options you checked,
  including managed AWS offerings and current releases (check AWS docs), each with
  its tradeoff. Your recommendation, why, and the steps you will take if I approve.
- Nearby gaps: related problems you found while checking this one.
- What I need from you: the exact decision or act, and a ready reply line.
Never use a park ID or a term without a one-line plain explanation.

Commands for me, in order: the folder and branch, the exact command with full SHAs,
what I should see, and what to do if I see something else.

What you do next without me, in order.

Parked and not needing me now: one plain line each.

Not checked: what you could not verify.

One reply: a single block with all your recommended decisions, so I can approve
everything in one paste or edit a line.

BEFORE YOU SEND IT, spawn a fresh code-reviewer (typed, read-only) with the brief and
the sweep sources, and ask: what is missing, understated or a weak recommendation that
could cost marks, the deadline, money or work? Fix the brief with what it finds.

Also save the same brief as a new file
~/obsidian_notes/Prompts/ScholarChain/ScholarChain - Brief YYYY-MM-DD HHMM.md
(CST time), so the commands stay copyable. One sentence per line, at most 90 characters
per line, no em dashes, never overwrite an earlier brief. If the write is denied, say
so in chat. The file is a copy; the chat message is the brief.

To make it permanent: factory-engineer prepares a constitutional diff that adds C21 to
the orchestrator entry in docs/agents.md and to the gate packet format in
docs/agent-runs/README.md, for my ratification at the next gate.   Record C21 and follow it from your next report on.
```

### Permanent C21 ratification

```text
C21 permanent rule: ratified. Commit the docs/agents.md and docs/agent-runs/README.md
  change on track-1; it reaches main with the next gate merge.
```

### Phase 5 human decisions

- "i authorize your recommendation of an additional repair" for P05-B7.
  Restore explicit-file input without dropping the job-directory checks.
  Verify both CLIs and obtain fresh review.
  [Reproduction](docs/agent-runs/phase-05/run-log-codex-p05-b7.md).
- "lets not label 11 more pairs and go ahead with what we have with limitation disclosed."
  Keep the 200 reviewed pairs and disclose the absent same-paper positives.

### C24 serial switch

```text
C24 serial switch (C14 human decision, typed by me in chat). We are ending two-track
mode. A fresh Codex session will take over all remaining work in this worktree.
Stop gracefully now:
1. Start no new task. Let running agents finish their current step.
2. Commit only work that is reviewed and passed its check, as usual. Leave every other
   draft uncommitted in this worktree, exactly as it is. Delete nothing.
3. Have documentation-engineer update the Track 1 STATUS.md section as a handoff:
   each open task, its state, its files, and the exact next step. Keep it short.
4. Dry run only: run git merge-tree --write-tree track-1 track-2 and report whether
   it conflicts, and whether your uncommitted files overlap files Track 2 changed.
5. End with the line STOPPED FOR SERIAL SWITCH and tell me in chat, in plain words:
   what you committed, what is left uncommitted and its state, and the merge-tree
   result.
```

### C14 serial checkpoint and merge override

```text
Approve the merge, with one change: no snapshots or isolated trial. First commit
  all current drafts and the C22-C24 records in one checkpoint commit on track-1,
  subject 'chore(track-1): checkpoint unreviewed drafts before serial merge', body
  listing each file as UNREVIEWED (C14 override, same as Track 2). Never commit
  secrets. Then merge main normally. Resolve the decisions file with the full
  Track 1 C21 wording plus C22, C23 and C24. Resolve STATUS.md and PROJECT_MEMORY.md
  keeping both sides' content. Check the result with git diff against the checkpoint
  so every draft survived, then continue with step 2.
```

### Serial handoff (historical)

Use the current serial checkpoint above to resume.

Resume in fresh Codex `gpt-6.2-sol` high in the same worktree on branch `track-1`.

```bash
cd /Users/talha/dev/ScholarChain-t1
codex 'Read Track 1 STATUS.md and continue serially from the C24 handoff.'
```

First run `git status --short` and `git rev-parse HEAD main`, then read the recorded
decisions and check the [draft inventory][serial-inventory].
Preserve every earlier draft and all inbox originals, including the workflow patch.
The handoff has no commit.
`track-1` at `66d4c6d` and `main` at `ea70a7d` diverge.
The [Phase 6 resume packet][p06-resume] has the full revisions and evidence.

- P04-B11, Hadoop owner. The old J01/J04 failures dropped underlying diagnostics.
  J01 passed in the recent controls. Capture its job ID and throwable on recurrence.
  P04-B15 and P04-XML-TIMEOUT diagnostics remain guard-parked.
  The reviewed split-test repair is in `7a211b6`.
  The human records Phase 4's `human-gate.md` and `commit.txt` at that local approval.
- P05-B3 and B7 previously passed 43 and 13 focused tests, respectively.
  The later aggregate and 200-label replay supersede the guard-parked verification.
  The [joint Phase 4 and 5 gate][serial-phase45] records the earlier review.
- The P05-B4 offline audit repair landed in the [accepted Phase 5 scope][c24-p05-accepted].
  Live Bedrock verification remains open.
- P06-B1, human. Phase 6 evidence index `b3c16fd` and C21 append `66d4c6d` remain
  on Track 1. Carry them into the reviewed serial integration.
  The human records Phase 6's `human-gate.md` and `commit.txt` at `609d520`.
- P06-B2, Hadoop and Spark owners. Hadoop bridge, receipt and exporter Scala/tests
  and Spark inputs, publication, exporter, tests and module docs remain drafts.
  The scratch P06-only serial check passed 1,182, with four ignored and zero failed.
  The shared marker is stale. The scratch check excluded the Phase 5 drafts.
  Preserve the proof in `target/p06-b2-handoff/`. Its hashes verified the jar, input
  inventory, three decisions, five controls, 677 files, 3,431,614 bytes and 42 manifests.
  Review the scoped drafts. Build-engineer owns the reproducible Spark 4.1.3 release.
  Infra-engineer owns the parked workflow patch and live four-stage Hadoop route.
  The patch check and optional `javap` and cleanup probes remain guard-parked.
  The signed AWS setup plan, staging and run approvals are all pending.
  The proposed Spark-only run cannot verify the full Hadoop path.
  Use the [resume packet][p06-resume] for the approval and readback details.
- P06-D1, test-engineer. The minor negative launch evidence follow-up remains
  [deferred](docs/agent-runs/phase-06/deferred.md).

The `git merge-tree --write-tree track-1 track-2` preview exited 1 at `66d4c6d`
and `572eae7`, with one committed conflict in
`docs/agent-runs/human-decisions-2026-11-23.md`.
Local edits overlap Track 2 in `PROJECT_MEMORY.md`, `STATUS.md` and `build.sbt`.
There is no nonignored untracked overlap, and no merge was performed.
After restoring context, reconcile these paths before integrating.
The passed replay resolved the old Phase 5 guard hold.

[p06-evidence]: docs/agent-runs/phase-06/submission-evidence-index.md
[c22]: docs/agent-runs/human-decisions-2026-11-23.md#c22-review-discipline
[c23]: docs/agent-runs/human-decisions-2026-11-23.md#c23-build-queue-first
[c24]: docs/agent-runs/human-decisions-2026-11-23.md#c24-serial-mode
[p06-offline]:
 docs/agent-runs/inbox/20261124T022538Z-build-engineer-P06-B2-inventory-bridge-handoff.md
[p06-launch]:
 docs/agent-runs/inbox/20261124T023255Z-infra-engineer-P06-B2-launch-correction.md
[p06-resume]: docs/agent-runs/phase-06/gate-packet-p06-b2-resume.md
[serial-inventory]: PROJECT_MEMORY.md#track-1-resume-handoff
[serial-phase45]: docs/agent-runs/phase-05/gate-packet-codex-current.md

The earlier [Phase 11 gate][p11-gate] still documents the parked AWS planning option.
Offline work continues from the current serial checkpoint.

## Track 2

- Codex, `track-2`. [C1-C21](docs/agent-runs/human-decisions-2026-11-23.md).
- Shared `3888f54` via `4807b86`, Phase 10 build/probe/contracts and Track 2 memory.

```text
  C2 final (C14, record it verbatim in your STATUS.md section; after any compaction it
  replaces C2 in docs/agent-runs/human-decisions-2026-11-23.md):
  - Every agent runs on the model and effort in its .codex/agents file, which is
    gpt-6.2-sol high for every role since commit 3888f54. The orchestrator also runs
    gpt-6.2-sol high.
  - Every spawn_agent call sets agent_type to the owning role. Never spawn untyped.
  - Never ask for a model or reasoning effort at spawn time; Codex ignores it on typed
    spawns. No Astra and no medium or low effort for any role.
  - A second repair round on the same finding is a fresh owner agent, told to take a
    different approach, with the reviewer's reproduction as its first failing test.
  - Report MODEL lines are self-reported. If a model must be proven, read the agent's
    rollout file under ~/.codex/sessions (turn_context "model").
```

### C21 human brief (verbatim)

```text
C21 (C14 human decision, typed by me in chat. Record it verbatim in your STATUS.md
section and in docs/agent-runs/human-decisions-2026-11-23.md, and follow it after any
compaction.)

The human brief. I talk only to you now and I read only the chat. I do not open
reports, gate packets, STATUS.md or notes. If something is not in your chat message, I
will not know it. Write a brief at every gate, when nothing unparked remains, before a
cut-off, and whenever I ask about progress or what to do. Give full detail. Be as long
as needed to be complete, in short plain sentences, with no padding.

SWEEP FIRST, from files, not memory. By default the scope is the work you are running
now: the current phase or phases of your track. When I ask for the whole project,
sweep every phase and both tracks.
In scope:
- The Parked items, reports, deferred.md and gate packet of the current phases.
- Carry-forward: open items from earlier phases that touch the current work. Search all
  reports for MANUAL ACTION REQUIRED and RISKS that are not none and that name a
  current phase, its module, or a later AWS run of it; read only those hits.
- The spec and rubric items of the current phases. Flag anything that would lose marks,
  or that would not run on AWS as built: runtime or version mismatches, output that
  never reaches S3, missing production wiring, missing evidence.
- git status of your worktree. Uncommitted work is a risk of loss; say how big it is.
- The other track only where its open items block or change yours.
Materiality: report what has a real chance of costing marks, the deadline, money or
finished work. Leave out unlikely edge cases and nits, or give them one line under
Parked. Do not start new work to chase them.
Mark each item resolved (cite where) or open. Every material open item goes in the
brief.

THE BRIEF, in this order:

What you need to do: a numbered list of every action that is mine, one line each,
pointing to its section below.

Bottom line: main and track commit SHAs and whether main can fast-forward, what is
committed vs only in the worktree, hours left to Wed Nov 25 23:00 CST, phases done
and left, on track or not, and any time lost waiting on me.

Then one section per problem or decision, ranked by risk to marks or the deadline,
with the heading "## N. <plain title> · <ID> · <Decide | Approve | Run | FYI>":
- What is wrong: concrete facts (versions, files, counts, an example input). Say what
  is verified and what is inferred or unproven, and the evidence.
- Why it matters: marks (name the rubric or spec item), deadline, money, lost work,
  and what it blocks later.
- Options: at least the simplest and the cheapest correct options you checked,
  including managed AWS offerings and current releases (check AWS docs), each with
  its tradeoff. Your recommendation, why, and the steps you will take if I approve.
- Nearby gaps: related problems you found while checking this one.
- What I need from you: the exact decision or act, and a ready reply line.
Never use a park ID or a term without a one-line plain explanation.

Commands for me, in order: the folder and branch, the exact command with full SHAs,
what I should see, and what to do if I see something else.

What you do next without me, in order.

Parked and not needing me now: one plain line each.

Not checked: what you could not verify.

One reply: a single block with all your recommended decisions, so I can approve
everything in one paste or edit a line.

BEFORE YOU SEND IT, spawn a fresh code-reviewer (typed, read-only) with the brief and
the sweep sources, and ask: what is missing, understated or a weak recommendation that
could cost marks, the deadline, money or work? Fix the brief with what it finds.

Also save the same brief as a new file
~/obsidian_notes/Prompts/ScholarChain/ScholarChain - Brief YYYY-MM-DD HHMM.md
(CST time), so the commands stay copyable. One sentence per line, at most 90 characters
per line, no em dashes, never overwrite an earlier brief. If the write is denied, say
so in chat. The file is a copy; the chat message is the brief.

To make it permanent: factory-engineer prepares a constitutional diff that adds C21 to
the orchestrator entry in docs/agents.md and to the gate packet format in
docs/agent-runs/README.md, for my ratification at the next gate..
```

### Earlier P07/P08 approvals

> for P7-B5 i agress with that as well,

> Start my decisions above now.

> P07-B1 i approve what you say,

> for P08-B1 - B3 i approve like to do those things,

### Nov 23 Track 2 approvals (verbatim excerpts)

```text
P09-B2: Confirm the root-cause approach. Run the one focused attempt. so go ahead with it.
P10-B3: Accept the reviewed local scope and finish real packaged startup in Phase 10.
But for now i have routed it to the track 1 orchestrator just confirm that is what was needed.
for p12-b4, point 4 i approve your recommendation as long as the phase 14 stuff is not done right now and like just kept as a like thing for when we do phase 14.
I approve the exact Track 2 Phase 10 local, Phase 12 offline, and offline ledger checkpoints for merge.
P10-B1: Accept trace IDs for application-generated errors and document the native parser boundary.
P12-B3: Finish source review and wiring. Keep execution parked. I will resolve the source-read guard or review the draft myself.
Yes, save this brief to the stated Obsidian path
```

### Serial handoff

Track 2 used Codex on `track-2` in `/Users/talha/dev/ScholarChain-t2`.
All roles and the orchestrator used `gpt-6.2-sol` high under C2.

- Phase 9 local closeout is reviewed at `2add92f`.
  The final graded question set, integrated evaluation and live bindings remain open.
  Scope the final evaluation after the runtime is ready. [Closeout][p09].
- P10-T8, rag-engineer: reviewed exact-node reading and 11 tests at `5512f0e`.
  Its files are `NeptuneGraphBrowser.scala` and `NeptuneGraphBrowserSuite.scala`.
  Plan the edge and neighborhood reads from the approved graph scope.
  Service-engineer owns graph route wiring and production query and worker bindings.
  Scope those follow-ons after the P10-T7 checkpoint clears review. [Node reader][p10-t8].
- P10-T7, service-engineer: draft checkpoint `572eae7a6f7e8428c35881eb0ea5dd3b96462666`.
  Files include `logback.xml`, `Main.scala`, `ServiceConfig.scala` and
  `ServiceRuntime.scala`.
  It also contains dispatcher, circuit, JSON, query, archive and read executor changes.
  The fixtures, `PackagedStartupSuite.scala` and four owner reports are included.
  The owner finished the reproduction and released the C20 lock. [Final report][p10-red].
  The focused suite recorded 11 passes and one failure on the checkpoint.
  The fourth authorized explain request got 504 and eight DynamoStore evidence reads.
  It expected 503 and six reads while interrupted retry cleanup held one of four workers.
  The prior source and test snapshot had 1,272 passes, six ignored and an assembly.
  [Prior report][p10-prior].
- P10-B1 is accepted: application errors carry trace IDs.
  Native JDK framing errors precede the application request exchange. [Boundary][p09].
- P08-B10 closed at `ea70a7d` on `main` with both Phase 7/8 gate records.
  `main` also contains C21 ratification `8b06f54`.
- Shared change: Track 2 [project memory](PROJECT_MEMORY.md#track-2), P09-M8 addendum.

After the human merges and integrates Track 2, start a fresh Codex session in
`/Users/talha/dev/ScholarChain-t1` and read the serial handoff in this file.

```sh
cd /Users/talha/dev/ScholarChain-t1
codex "Read the serial handoff in STATUS.md and resume P10-T7."
```

Check the integrated state and enumerate the transferred files before making changes.

```sh
git status --short
git show --format= --name-only 572eae7
git show --format= --name-only 5512f0e
```

Next work order for service-engineer: take P10-T7 from the final focused failure.
Count an already observed dependency timeout exactly once before the caller returns 504.
Keep cancellation alone neutral.
Stabilize the existing `QueryRoutesSuite.scala:718` queued-job expiry race.
The durable expiry can appear before the in-memory worker lease is released.
Under C20 and the pinned toolchain, run the focused suite and shared check with assembly.
Send the resulting diff to a fresh typed code-reviewer under C3. [C3 and C20][decisions].

```sh
source toolchain/env.sh
sbt -Dsbt.task.cpus=1 'services/testOnly *PackagedStartupSuite'
sbt -Dsbt.task.cpus=1 check 'services/assembly'
```

### Local files outside the handoff commits

- C21 drafts: `docs/agents.md` and `docs/agent-runs/README.md` remain locally modified.
  The untracked pair in the inbox is `20261124T012143Z-factory-engineer-C21.md` and
  `20261124T012143Z-factory-engineer-C21-diff.diff`.
  The fresh session uses the ratified version on `main`.
- P12-B3: `scripts/cleanup.sh` and `scripts/lib/phase12_parked_cleanup.py` remain
  untracked in Track 2.
  The human must resolve the guard or explicitly preserve both files before retiring
  the directory, then arrange source review and wiring. [Operations record][p12-ops].

The staging denial reads:

```text
Command blocked by PreToolUse hook: Blocked by guard-dangerous hook: running
scripts/cleanup.sh (human only). Agents never run this. If it is really needed, a human
runs it manually; the approved paths are in docs/agents.md section 6..
Command: git add -- scripts/cleanup.sh scripts/lib/phase12_parked_cleanup.py
```

### Parked

- P10-B3, human: packaged DynamoDB loopback denied before execution.
  Resolve the probe boundary before collecting packaged wire evidence. [Denial][p10-t7].
- P07-B5, storage-engineer: seal the CSV set and bind typed graph evidence before
  graph activation, then review the loader IAM and deployment wiring. [Ledger][ledger].
- P07-B1 and P08-B1/B2/B3, human: live checks require C13 approvals. [Details][p09].
- P08-B9, Track 1: offline Phase 6 v3 replay verified.
  The live S3 handoff still needs its approved run. [Details][p09].
- C21-B1, human: scratch brief write denied and abandoned. [Exact denial][ledger].
- P12-B1/B2, human: optional assertion and direct wrapper mode/help checks denied.
  [Denials][p12].
- P12-B3, human: preserve the local cleanup drafts and resolve their review guard.
  [Operations record][p12-ops].
- P12-B4, human: live Terraform plan and approval wait for Phase 14. [Gate][gate12].
- P12-B5, human: optional Git configuration query denied. [Review][p12-review].
- Phase 11 carries the recorded [Phase 10][p10-deferred] and [Phase 12][p12-deferred]
  minor follow-ups.

Due Nov 25 at 23:00 CST. [Deadline plan][deadline].

[ledger]: docs/agent-runs/phase-07/follow-up-p07-b5-2026-11-23.md
[p12]: docs/agent-runs/phase-12/foundation-local.md
[gate12]: docs/agent-runs/phase-12/gate-packet.md
[deadline]: docs/agent-runs/phase-08/deadline-plan.md
[gate]: docs/agent-runs/phase-10/gate-packet-corrected.md
[p09]: docs/agent-runs/phase-09/closeout-addendum.md
[p10-t7]: docs/agent-runs/inbox/20261124T023331Z-service-engineer-P10-T7.md
[decisions]: docs/agent-runs/human-decisions-2026-11-23.md
[p10-t8]: docs/agent-runs/inbox/20261124T031115Z-rag-engineer-P10-T8-addendum.md
[p10-red]: docs/agent-runs/inbox/20261124T033710Z-service-engineer-P10-T7.md
[p10-prior]: docs/agent-runs/inbox/20261124T032844Z-service-engineer-P10-T7.md
[p10-deferred]: docs/agent-runs/phase-10/deferred.md
[p12-ops]: docs/agent-runs/phase-12/operations-local.md
[p12-review]: docs/agent-runs/phase-12/gate-review.md
[p12-deferred]: docs/agent-runs/phase-12/deferred.md

[Corrected Phase 9/10 human gate][gate], checkpoint `6fe6a8a`.
[Phase 12 offline human gate][gate12].

### C24 serial switch (verbatim)

```text
C24 serial switch (C14 human decision, typed by me in chat). We are ending two-track
mode. A fresh Codex session in the Track 1 worktree takes over all remaining work, so
this worktree is retired. Stop gracefully now:
1. Start no new task. Let running agents finish their current step.
2. Commit reviewed work that passed its check, as usual.
3. Then commit the remaining drafts the next session needs (P10-T7 service wiring,
   NeptuneGraphBrowser, the parked cleanup drafts, their tests) in one commit with
   subject 'chore(track-2): checkpoint unreviewed drafts for serial handoff' and a
   body listing each file as UNREVIEWED. This is a C14 override of commit-after-
   review. Do not commit your own docs/agents.md and docs/agent-runs/README.md C21
   draft; Track 1's ratified version is already on main. Leave those two files as
   they are. Never commit secrets.
4. Have documentation-engineer update the Track 2 STATUS.md section as a handoff:
   each open task, its state, its files, and the exact next step. Commit it.
5. Give me one short command, under 5 lines, that merges track-2 into main, run from
   /Users/talha/dev/ScholarChain, and what I should see.
6. End with the line STOPPED FOR SERIAL SWITCH.
```
