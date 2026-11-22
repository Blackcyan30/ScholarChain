# ScholarChain status

## Current phase

Phase 03, contracts, configuration and dataset manifests: technically complete, awaiting
the human gate.
Phase 02 is accepted at commit e243a81.
Records: [phase 02](docs/agent-runs/phase-02/), [phase 03](docs/agent-runs/phase-03/),
[phase 03 report](docs/agent-runs/phase-03/phase-report.md).

## Harness

Claude Code, orchestrator Opus at high effort.

## Constraints

- No AWS and nothing that costs money; S3 prefixes are names only.
- sbt and every check run on the Mac (darwin arm64) after `source toolchain/env.sh`;
  the Mac is the build host.
- Agents never commit; the human ratifies and commits.
- uPickle is the only JSON library; core code imports it through `StrictJson`.
- Module owners never edit the build.
- No big data on the dev machine; every `--full` fetch is cloud-only.

## Done

- Groups A to C complete; detail in `docs/agent-runs/phase-03/status-history.md`.
- Code review: round 4 approved; all round 1 to 3 findings closed
  ([review-04-report.md](docs/agent-runs/phase-03/review-04-report.md)).
- Gate evidence: 314 wire contract tests, 90 core unit tests, `sbt validateDatasets`
  183 checks, validator self-test 15 cases.
- Contracts are described in [modules/core/MODULE.md](modules/core/MODULE.md): stable ID
  formulas, pair rule, config precedence, schema versions.

## Next task

The human gate for phase 03.
The next decision is one track or two for phases 4 to 10.
Early in phase 4, test-engineer adds a cross-language test that the core and Python
`linkage_keys.py` normalizers agree.

## BLOCKED-ON

none.

## Pending ratification

- The P03-F1 factory amendment, drafted by factory-engineer
  ([report](docs/agent-runs/phase-03/factory-amendment-followup-report.md)).
  Claude Code's own subagent instructions discourage writing report `.md` files, so test
  quickly that an agent writes its report under the new rule before ratifying.
- The deleted `.gitkeep` files.
- Uncommitted: all phase 03 work and the amendment diff; the human commits.

## Carried items

- Minor: `linkage_keys.py` prefix fold uses `str.lower()` and `upper()`.
- Minor: manifest lines 307-309 overstate the OpenAlex line-count check.
- No cross-language core versus Python normalizer agreement test.
- Nine dataset questions stay unresolved in the manifest; Q-DBLP-4 is for hadoop-engineer.
- Spark Scala 2.12 vs 2.13 for EMR 7.x: decide before phase 6, with cost sign-off.
- `tests/build/check-contract.sh` is not in `sbt check` (about one minute).
- Docker is not installed on the Mac, so `dockerLocal` is unverified.
- Factory follow-ups: guard-dangerous false positives, the `(^|/)secrets/` pre-commit
  block, stale lines in `docs/agents.md`, the Opus floor for `.gitkeep` tasks.

## Human decisions of 2026-11-21

- The Mac is the build host; the six dataset questions are resolved.
- The wire number rule is strict.
- Fix N1 to N3 after round 3; code-reviewer is read-only; least-cost iron rule; no big
  data locally.
