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

- Claude Code, `~/dev/ScholarChain-t1`, branch `track-1`.
- Phases 4 and 5 run with one gate at the end of phase 5, then phases 6 and 12.
- Done means and checks of every task live in
  [phase 4](docs/agent-runs/phase-04/prompt.md) (section 3) and
  [phase 5](docs/agent-runs/phase-05/prompt.md) (section 2).
- Group 4A is done: plan 4670fae, P04-T1 79ccb65, P04-T3 1b9ba71, P04-T2 a73f4a2
  ([run log](docs/agent-runs/phase-04/run-log.md)).
  `sbt check` passed at P04-T1: core 99 tests, contracts 314.
- Next group: 4B, with P04-T4 (test-engineer) running.
- Phase 4:
  - 4B: P04-T4 test-engineer, normalizer agreement test; P04-T5 hadoop-engineer, J01
    DBLP extract; P04-T6 hadoop-engineer, J07 and J08 team and pairs.
  - 4C: all hadoop-engineer: P04-T7 J02 source normalize; P04-T8 J03 and J04 exact
    IDs; P04-T9 J05 and J06 blocking; P04-T10 J09 export and local driver.
  - 4D: P04-T11 test-engineer, adversarial tests; P04-T12 code-reviewer, review.
- Phase 5:
  - 5A: P05-T1 spark-engineer, Spark and Scala analysis; P05-T2 and P05-T3
    entity-resolution-engineer, exact rules, features and scoring.
  - 5B: P05-T4 and P05-T5 entity-resolution-engineer, adjudication, batch outputs
    and evaluation harness.
  - 5C: P05-T6 test-engineer, black-box tests; P05-T7 code-reviewer, review, gate.
- Carried items it owns:
  - Cross-language test that the core and Python normalizers agree: P04-T4.
  - Nine dataset questions stay unresolved in the manifest; Q-DBLP-4: P04-T5.
  - Spark Scala 2.12 vs 2.13 for EMR 7.x: analysis in P05-T1, settled in phase 6,
    cheapest correct first, with cost sign-off.
- Open items:
  - build-engineer wrote `tests/module-unit/hadoop/LocalMapReduceSmokeSuite.scala`
    outside its territory; it is left uncommitted for hadoop-engineer to adopt or
    replace in P04-T5.
  - slf4j NOP warning on the hadoop test classpath (minor, build-engineer).

### Shared changes

- The P04-F1 amendment line in the shared top was updated (committed at 3310852).
- The manifest carried item moved out of the shared top into this section.
- P04-T1 (79ccb65): `modules/core` records `MatchCandidate`, `ExactIdentifierKey` and
  `RejectRecord`; additive edits to Wire, Validation and StableIds plus two new files.
- P04-T2 (a73f4a2): `build.sbt` adds Test-scope `hadoop-client-runtime` to `hadoop`.
- P04-T3 (1b9ba71): `datasets/` manifest wording and `linkage_keys.py` ASCII-only fold.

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
