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

- Codex, `track-2`. [C1-C20](docs/agent-runs/human-decisions-2026-11-23.md).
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

### Phase 12

Reviewed offline foundation `9834ee1`, data `043e2a5`, operations `7ffcf02`,
and execution `9e144fb`. Offline Terraform checks and 22 operation mocks passed.
No AWS calls. Phase 12 Track 2 spend $0. Human ratification is next.
[Phase report][report].

### Parked

- P12-B1, human: optional assertion denied. [Details][p12].
- P12-B2, human: combined executable-mode/help check denied. [Details][p12].
- P12-B3, human: cleanup source review denied. [Details][p12].
- P12-B4, human: live plan and apply held under C19. [Details][p12].
- P12-B5, human: optional Git configuration query denied. [Evidence][review12].
- Earlier open items P09-B2, P10-B1/B3 and P08-B10 are in the [combined gate][gate].

Due Nov 25 at 23:00 CST. [Deadline plan][deadline].

[p12]: docs/agent-runs/phase-12/foundation-local.md
[report]: docs/agent-runs/phase-12/phase-report.md
[gate12]: docs/agent-runs/phase-12/gate-packet.md
[review12]: docs/agent-runs/phase-12/gate-review.md
[deadline]: docs/agent-runs/phase-08/deadline-plan.md
[gate]: docs/agent-runs/phase-10/gate-packet-corrected.md

[Corrected Phase 9/10 human gate][gate], checkpoint `6fe6a8a`.
[Phase 12 offline human gate][gate12].

GATE: WAITING FOR HUMAN
