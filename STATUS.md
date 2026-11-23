# ScholarChain status

## Shared

- Phase 03 is ratified at 542da44; the gate is recorded in f5733a7
  ([gate](docs/agent-runs/phase-03/human-gate.md),
  [report](docs/agent-runs/phase-03/phase-report.md)).
- The P04-F1 two-track amendment (`AGENTS.md`, "Two-track mode") is uncommitted and
  pending the human's ratification on 2026-11-22.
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
  - Manifest lines 307-309 overstate the OpenAlex line-count check (dataset-engineer,
    first dataset task of either track).
- BLOCKED-ON: none.

## Track 1

- Claude Code, `~/dev/ScholarChain-t1`, branch `track-1`.
- Phases 4 and 5 tonight with one gate at the end of phase 5, then 6 and 12.
- Next task: its documentation-engineer writes the phase 4 and 5 task lists here.
- Phase 5 includes a spark-engineer analysis of the Spark and Scala combination (see
  PROJECT_MEMORY.md, Track 1).
- Carried items it owns:
  - `linkage_keys.py` prefix fold uses `str.lower()` and `upper()` (minor).
  - Early in phase 4, test-engineer adds a cross-language test that the core and
    Python `linkage_keys.py` normalizers agree (none exists).
  - Nine dataset questions stay unresolved in the manifest; Q-DBLP-4 is for
    hadoop-engineer.
  - Spark Scala 2.12 vs 2.13 for EMR 7.x: settle in phase 6, cheapest correct first,
    with cost sign-off.

### Parked

none.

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
