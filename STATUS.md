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

- Codex. Local Phases 4 and 6 approved at `609d520` with 1,170 passes.
  `main` at `ea70a7d` includes it and C21 `8b06f54`.
  Track 1 at `66d4c6d` diverges from `main`; a fast-forward is unavailable.
  Phases 4 and 6 still need `human-gate.md` and `commit.txt` each.
- P05 REQUEST_CHANGES. Candidate and Bedrock drafts need aggregate and gold replay.
- Track 2 received [Spark proof][p06-offline] and [launch correction][p06-launch].
- P06 serial Hadoop control passed 1,182 tests, with four ignored and zero failed.
  The scratch aggregate covered the Hadoop and Spark drafts on the standard pin.
  The Spark 4.1.3 jar and 677 indexed outputs passed offline hash readback.
  See the [resume gate][p06-resume] for scope, exact refs and review evidence.
- [C22 review discipline][c22].
- [C23 build queue first][c23].
- [C24 serial mode][c24].

### Parked

- P04-B11: capture cause on recurrence. P04-B15 and P04-XML-TIMEOUT denied.
- P05-B7, human: combined check and gold replay denied before execution.
  The mixed-worktree test marker remains stale.
- P06-B1: [filed evidence][p06-evidence] `b3c16fd` and C21 `66d4c6d` await merge.
- P06-B2, human: isolated workflow patch check denied.
  Optional `javap` and cleanup probes are parked with their owners and evidence.
  EMR needs a reproducible Spark 4.1.3 build, signed setup, staging and run approval.
  The proposed Spark-only run is $0.75 with a $2 incremental limit.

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

### Serial handoff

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
- P05-B3 and B7, entity-resolution owner. Duplicate ORCID and explicit-file fixes
  passed 43 and 13 focused tests, respectively.
  The candidate Scala and tests remain drafts. The combined aggregate and 200-label
  replay are guard-parked under B7. Obtain fresh review after authorized verification.
  The [joint Phase 4 and 5 gate][serial-phase45] and 200-label decision remain in force.
- P05-B4, entity-resolution and build owners. Bedrock port, CLI, unit tests and
  the `build.sbt` dependency are drafts. Focused offline tests passed.
  After clearance, review, build and verify the candidate before any live approval.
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
Keep source verification on hold where guard-parked. Use the approved shared lock for
the standard check when that work is cleared.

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

STOPPED FOR SERIAL SWITCH

## Track 2

- Codex, branch `track-2`; the combined Phase 7 and 8 gate is ready for human review.
- D5, 2026-11-22: future work uses one coherent work order per owner and group,
  with about four jobs or components at most; retain every merged task ID.
  Each merged task receives a sourced check, fresh review and commit.
  Repairs retain the same owner and ID, with no lettered repair tasks.
  Each report has at most one addendum; later evidence enters the next task report.
  Work orders cite prior report paths without restating them.
  Committed and already-running tasks are not split, redone or changed.
- L1: repair blocker and major gate, correctness, provenance, idempotency or security
  findings; record minor findings for Phase 11 and park a repeated finding.
- G1 service limits and G4 Neptune CSV passed review in commits `1e6bf7d` and
  `f1e2cfd`; [review](docs/agent-runs/phase-08/review-g1-g4-report.md).
- P07-B3 resolved: the orchestrator recovered the kickoff prompt in both phase copies.
  P07-B7 resolved by commit `9bbbb37`; the historical denials remain in the run log.
- Shared changes include core schema-v1 exports, fixtures, module notes and SDK wiring.
  Cross-track compatibility remains a human gate decision.
- Final local check: 544 passed, three ignored; dedicated suite: one passed, four ignored.
  [Check evidence](docs/agent-runs/phase-08/check-evidence.md#final-receipt-repair-check).
- Phase 11: cover non-ASCII CSV and the P07-T6 link absent at revision `9bbbb37`.
- G2 `2c0788a`, build `697ab3a` and G3 `581f389` passed local review and are committed.
- Human direction: use a tiny useful proof of concept and minimize spend.
  Later cloud work needs Terraform provisioning and one itemized cost approval;
  use the smallest suitable instances if approved.

- P08-B6 and P08-B7 local implementations are closed by those commits and reviews.
  See the [gate packet](docs/agent-runs/phase-08/gate-packet.md) for the review chain.

### Parked

- P07-B1: bounded live storage checks await Phase 15 authorization.
- P07-B2: factory-engineer optional hook inspection remains denied.
- P08-B1: measured vector ingestion awaits Phase 15 authorization.
- P08-B2: live Bedrock awaits reviewed runner, profile, time and cost approval.
- P08-B3: reconcile ambiguous vector writes with authorized destination readback.
- P08-B4 and P08-B5: denied append-only evidence edits await human resolution.
- P08-B8, human: restoration of the Phase 3 attachment was denied.
  The identical attachment remains in `docs/agent-runs/phase-03/`.
  [Denial](docs/agent-runs/inbox/20261122T113301Z-documentation-engineer-P08-T5-resume.md).

- P08-B9, Track 1 and human: the consumer compatibility check awaits an actual
  Phase 6 producer fixture and a human integration decision.
  Track 1 head `47be1b7` has Phase 5 work and Spark placeholders, not that fixture.

[Combined human gate packet](docs/agent-runs/phase-08/gate-packet.md).

GATE: WAITING FOR HUMAN
