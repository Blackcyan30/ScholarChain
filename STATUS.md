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
- Groups 4A and 4B are done ([run log](docs/agent-runs/phase-04/run-log.md)).
  4A: plan 4670fae, T1 79ccb65, T3 1b9ba71, T2 a73f4a2.
  4B: T4 974d810, T5 ab8ccda, T5a 86d055a, T6 5343202, T6a-T6c be44900, T6d 507ef84.
  Last `sbt check` (T6d): hadoop 55 tests, core 103, contracts 708.
- Next group: 4C, with P04-T7 (hadoop-engineer) running.
- Phase 4:
  - 4B (done): T4 test-engineer, normalizer agreement; T5 J01; T5a dataset-engineer,
    Q-DBLP-4; T6 J07 and J08; T6a domain-engineer, v2 records; T6b hadoop-engineer,
    J07 and J08 to v2; T6c test-engineer, version-aware contracts; T6d hadoop-engineer,
    flaky test.
  - 4C: all hadoop-engineer: T7 J02 source normalize; T8 J03 and J04 exact IDs;
    T9 J05 and J06 blocking; T10 J09 export and local driver.
  - 4D: T11 test-engineer, adversarial tests; T12 code-reviewer, review.
- Phase 5:
  - 5A: P05-T1 spark-engineer, Spark and Scala analysis; P05-T2 and P05-T3
    entity-resolution-engineer, exact rules, features and scoring.
  - 5B: P05-T4 and P05-T5 entity-resolution-engineer, adjudication, batch outputs
    and evaluation harness.
  - 5C: P05-T6 test-engineer, black-box tests; P05-T7 code-reviewer, review, gate.
- Carried items it owns:
  - Nine dataset questions stay unresolved in the manifest.
  - Spark Scala 2.12 vs 2.13 for EMR 7.x: analysis in P05-T1, settled in phase 6,
    cheapest correct first, with cost sign-off.
- Open items:
  - Full DBLP input must be decompressed before J01, as `.gz` is refused
    (infra-engineer, phase 12 or 13).
  - J01 does not read `www` person records, so `dblp_person_key` needs a reader later
    (Q-DBLP-2).
  - The J01 job-level split test uses 1500 and 301 byte splits; split sizes 1-600 are
    covered by the record reader suite.
  - Phase 5: DBLP's disambiguated author names (homonym suffix such as " 0001") are a
    candidate exact identity rule for P05-T2.
    Today an author with no ORCID is its own provisional researcher on each paper.
  - Two hook denials in P04-T4 (an awk count; `rm` of /tmp/p04t4probe, still there)
    are known guard false positives (factory follow-up).
  - slf4j NOP warning on the hadoop test classpath (minor, build-engineer).

### Shared changes

- Earlier groups: see [status history](docs/agent-runs/phase-04/status-history.md).
- P04-T5a (86d055a): `datasets/` manifest, Q-DBLP-4 moved to resolved.
- P04-T6a (be44900): `modules/core` records `CoauthorPairCandidate` and
  `PublicationTeam` at schema v2, plus a version-aware fixture lookup in
  `tests/contracts`.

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
