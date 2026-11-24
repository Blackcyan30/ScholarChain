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

- Codex, Track 1. Phase 4 APPROVE through `ec75da8` for bounded local scope.
  Commits: J02 `d0478cf`, J01/J04 `0fd2128`, core `a2e7ec6`, driver `ec75da8`.
  The locked retry passed 1,167 with 3 ignored and zero failures.
- Phase 5 REQUEST_CHANGES. All six evidence checks passed for supported scope.
  This checkpoint stages the measured evaluation Markdown as auditable evidence.
  Entity candidate Scala and tests remain uncommitted and unaccepted.
- Shared change: ratified Codex model floor at `3888f54acf39fb90f8605eeb88ff304b6e306150`.
- Shared changes: additive core contracts, fixtures and helper at `a2e7ec6`, plus
  core module notes and the Track 1 C14 pointer in `PROJECT_MEMORY.md`.
- [Deadline plan](docs/agent-runs/phase-04/run-log-codex-restart.md#deadline-plan).

### Parked

- P04-B11, hadoop-engineer: diagnosis cap reached. Capture the cause on recurrence.
- P05-B7, entity-resolution-engineer: five repairs reached. Explicit-file case open.
  [Reproduction and gold evidence](docs/agent-runs/phase-05/run-log-codex-p05-b7.md).
- P04-B15, code-reviewer: historical command denial recorded in J02 closeout.
  The denied diagnostic stays set aside.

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

- Next under C18: Phase 6 starts now with a real Spark export fixture and a Track 2
  consumer compatibility proof for P08-B9.
- [Joint Phase 4 and 5 gate](docs/agent-runs/phase-05/gate-packet-codex-current.md).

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

### Latest group: P07-B5 production loader (offline)

> for P7-B5 i agress with that as well,

> Start my decisions above now.

Storage-engineer completed the offline submission ledger at `06e6ee4`.
Six focused tests passed.
The locked full check reported 1,246 passes and six ignored, with Phase 9 drafts.
The production verifier and live activation remain held.
[Ledger review, receipts, and remaining verification][ledger].

### Human decision boundaries

> ok for p09-b2 i authorize the focused attempt.

> Confirm this with me before moving forward, or tell me if you have or had something else in mind or if there is a better way to approach this?

P09-B2 has one additional retry only.
Routing waits for confirmation of the test-first repair and independent review approach.

> P07-B1 i approve what you say,

> for P08-B1 - B3 i approve like to do those things,

P07-B1 and P08-B1 through P08-B3 allow offline preparation now.
Live AWS checks remain parked pending a separate C13 scope and dollar limit for each.

### Phase 12

Reviewed offline foundation `9834ee1`, data `043e2a5`, operations `7ffcf02`,
and execution `9e144fb`. Offline Terraform checks and 22 operation mocks passed.
No AWS calls. Phase 12 Track 2 spend $0. Human ratification is next.
[Phase report][report].

### Parked

- P07-B5, storage-engineer: sealed CSV set and typed graph evidence still needed.
- C21-B1, human: scratch brief write denied and abandoned. [Exact denial][ledger].
- C14, human: external Obsidian copy awaits separate approval.
- P12-B1, human: optional assertion denied. [Details][p12].
- P12-B2, human: combined executable-mode/help check denied. [Details][p12].
- P12-B3, human: cleanup source review denied. [Details][p12].
- P12-B4, human: live plan and apply held under C19. [Details][p12].
- P12-B5, human: optional Git configuration query denied. [Evidence][review12].
- Earlier open items P09-B2, P10-B1/B3 and P08-B10 are in the [combined gate][gate].

Due Nov 25 at 23:00 CST. [Deadline plan][deadline].

[ledger]: docs/agent-runs/phase-07/follow-up-p07-b5-2026-11-23.md
[p12]: docs/agent-runs/phase-12/foundation-local.md
[report]: docs/agent-runs/phase-12/phase-report.md
[gate12]: docs/agent-runs/phase-12/gate-packet.md
[review12]: docs/agent-runs/phase-12/gate-review.md
[deadline]: docs/agent-runs/phase-08/deadline-plan.md
[gate]: docs/agent-runs/phase-10/gate-packet-corrected.md

[Corrected Phase 9/10 human gate][gate], checkpoint `6fe6a8a`.
[Phase 12 offline human gate][gate12].

GATE: WAITING FOR HUMAN
