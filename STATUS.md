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

- Codex, `track-2`. [Phase 7/8 gate][p08-gate].
- [C1-C20](docs/agent-runs/human-decisions-2026-11-23.md). Shared `3888f54` via `4807b86`.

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

### Phase 9

P09-B1 closed on typed rerun. P09-B2 holds uncommitted drafts.

### Phase 10

Local REST scope reviewed. C20 1,240 passed, six ignored. [Report][p10].
Shared changes: `build.sbt`, `project/check-packaged-prompts.jsh`, new contract files
and the Track 2 `PROJECT_MEMORY.md` entry.

```text
under one gate at the end of phase 10,
   then straight on to phase 12 (C18, C19).
```

### Parked

- [P09-B2][p09-b2], rag-engineer: mixed ranking scope, await one more retry approval.
- P10-B1, human: decide line 1655 scope for native JDK framing errors.
- P10-B2: historical temporary cleanup denial. Assembly verified.
- [P10-B3][p10], service-engineer: production entry point and adapters await P09/config.
- [P08-B9][p08-gate] stays on Track 1. [P08-B10][gate] is human-owned evidence.

Next Phase 12, infra-engineer: offline Terraform authoring, fmt check, init with
backend disabled and validate. Live plan and apply stay parked.
Due Nov 25 at 23:00 CST. [Deadline plan][deadline].

[p08-gate]: docs/agent-runs/phase-08/gate-decision-2026-11-23.md
[p09-b2]: docs/agent-runs/phase-09/run-log.md#p09-b2
[p10]: docs/agent-runs/phase-10/phase-report.md
[deadline]: docs/agent-runs/phase-08/deadline-plan.md
[gate]: docs/agent-runs/phase-10/gate-packet-corrected.md

[Combined Phase 9/10 human gate][gate]
