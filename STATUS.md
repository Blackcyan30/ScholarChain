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

- Codex, `~/dev/ScholarChain-t2`, branch `track-2`; combined phase 7 and 8 gate.
- The human reports P04-F1 ratified, and commit 3310852 contains the amendment.
- Plan and dependencies are in [phase 7 run log](docs/agent-runs/phase-07/run-log.md).
- Group 1: P07-T1, P07-T2 and P07-T3 are reviewed and complete.
- Group 2: P07-T9, P07-T10 and unparked P07-T4, P07-T5 and P07-T6 are reviewed.
- Group 3: P07-T7 local tests and P07-T8 phase report are complete.
  The final local Phase 7 review approved with parked work recorded in the report.
- Group 4: P08-T1, P08-T2 and P08-T3 local scopes are reviewed.
  The sourced check passed 518 tests with P07-B5 and P08-B3 ignored.
- Group 5: P08-T4 independent tests and the initial P08-T5 reports are complete.
  The 2026-11-22 human notes add P08-G1 through P08-G4 before the combined gate.
- P08-G1, documentation-engineer: captured cited AWS limits for S3 Vectors,
  Neptune bulk loading, DynamoDB and Bedrock embeddings.
  The Phase 7 report and limits record contain the comparison; review is pending.
- P08-G2, test-engineer: add a bounded Scala integration suite for the real S3,
  DynamoDB, S3 Vectors and Neptune loader adapters behind an explicit profile.
  Check skipped mode locally and defer live execution to Phase 15.
- P08-G3, storage-engineer: implement the configured Bedrock Runtime `Embedder`,
  defaulting to Titan Text Embeddings V2 unless another model is already named.
  Mock the client for tests and retain live execution under P08-B2.
- P08-G4, storage-engineer: verify Neptune bulk CSV headers, identifiers, labels and
  property types from current AWS documentation and test a hand-checked sample.
- P07-B7 decision: commit current vector files and P07-T7/T8 records together, with
  both phases named in the commit body, without reconstructing a Phase 7 snapshot.
- The current-files commit is `9bbbb37`.
  P08-T3, P08-T2 and P08-T4 followed in `19110e8`, `6e23edc` and `5bfb23f`.
- L1 review policy: repair only blocker or major findings affecting a spec gate,
  graded requirement, correctness, provenance, idempotency or security.
  Record minor findings and nits for Phase 11.
  Re-review open blocker and major findings plus regressions in the repair diff.
  Park a finding when it recurs for a second time, with evidence.
- Conditional P08-T6: route any necessary rag dependencies to the build and version
  owners, within the rag project block.
- Each source task uses its cited spec and prior contracts, includes feature tests,
  and completes with sourced `sbt check` and review before a track commit.
- Tonight uses local fakes or stubs, with no Docker or live AWS or API execution.
- Pending tests for parked implementation work carry the corresponding park ID.
- Shared changes: `modules/core/src/main/scala/scholarchain/core/model/Exports.scala`,
  `modules/core/src/main/scala/scholarchain/core/validation/ExportValidators.scala`,
  `modules/core/src/main/scala/scholarchain/core/ids/ExportHashFields.scala`,
  `modules/core/MODULE.md`, `tests/module-unit/core/resources/export-v1/`,
  `tests/module-unit/core/scholarchain/core/wire/ExportContractSuite.scala`, and
  `tests/contracts/scholarchain/contracts/ExportV1ContractSuite.scala`.
  Group 2 adds SDK dependency wiring in `build.sbt` and `project/Versions.scala`.
- The final sourced check passed 524 tests with three parked tests ignored.
- P07-B4 resolved after the human restored worktree metadata access.
  The orchestrator resumed ordinary task commits before P07-B7 was parked.
- P07-B6 resolved after the authorized exact Scala probe exited successfully.
### Parked

- P07-B1, test-engineer: bounded AWS storage suite deferred to phase 15.
- P08-B1, experiment-engineer: 10,000-vector ingestion deferred to phase 15.
- P08-B2, storage-engineer: live Bedrock embedding calls deferred to phase 15.
- P08-B3, storage-engineer: reconciliation of ambiguous or unrecorded vector writes
  awaits bounded, authorized Phase 15 readback against the correct destination and
  immutable identity; automatic resubmission is disabled.
- P08-B4, documentation-engineer: formatting an append-only inbox move list was denied.
  The original move list remains intact; evidence is in the Phase 8 run log.
  Unpark after a human decision on the evidence formatting.
- P08-B5, storage-engineer: editing the G3 API attachment was denied by the
  append-only ownership hook.
  The verbatim denial is in the Phase 8 run log; G3 code repairs continue separately.
- Phase 11 review: check the P07-B7 commit's missing linked P07-T6 report and
  add non-ASCII coverage to the G4 hand-checked CSV fixture.
- P07-B2, factory-engineer: optional hook inspection was denied.
  Evidence and unpark conditions are in the phase 7 run log.
- P07-B3, orchestrator: the prompt file write was denied.
  Filing the exact prompt under existing ownership is deferred to the human's decision.
  Evidence: `Command blocked by PreToolUse hook: Blocked by guard-ownership hook:
  documentation-engineer may not write docs/agent-runs/phase-07/prompt.md; it belongs
  to orchestrator. Decline, name the owner in your report, and let the orchestrator
  route it.`
- P07-B5 documentation lookup is complete under P08-G1.
  Account quotas, deployment settings and cloud verification remain open.
  The prior denial remains in the Phase 7 run log.
- P07-B7 current-files staging was committed as `9bbbb37`.
  The prior denial remains in the Phase 7 run log.

The earlier [gate packet](docs/agent-runs/phase-08/gate-packet.md) is superseded
pending P08-G1 through P08-G4 and their reviews and commits.
