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
