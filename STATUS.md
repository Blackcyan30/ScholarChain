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

- Codex, `~/dev/ScholarChain-t2`, branch `track-2`.
- Phases 7 and 8 tonight with one gate at the end of phase 8, then 9 and 10.
- Next task: its documentation-engineer writes the phase 7 and 8 task lists here,
  then domain-engineer adds the phase 6 to 7/8 export contracts.
- Carried items it owns: none yet.

### Parked

none.
