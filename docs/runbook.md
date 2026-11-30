# Runbook

Audience: the human operator.
Agents never apply Terraform or run cleanup.
Every cloud step needs the human gate and the cost sign-off of its phase.
Cloud commands are not copied here; each section points to the record that holds the
exact commands, so they exist once.
TODO(P15, P16 live replay): mark each pointer replayed when its run record is filed.

| Task | Where the exact steps are | Replayed offline |
| --- | --- | --- |
| Build and local checks | [README quickstart](../README.md#local-quickstart) | yes, below |
| Package and loopback smoke | [README rehearsal](../README.md#offline-release-rehearsal), [receipt][rehearsal] | recorded in the receipt |
| Plan and deploy | [handoff, smallest deployed sample proof][proof]; `scripts/plan.sh`, `scripts/deploy.sh` | no, needs the human gate |
| Bounded pipeline run | `scripts/run-bounded-pipeline.sh`, [Phase 15 manifests](agent-runs/phase-15) | no |
| Smoke test | `scripts/smoke-test.sh` (`--offline` for the loopback form) | loopback form in the receipt |
| Rollback | `scripts/rollback.sh`, `/rollback` | no |
| Incident escalation | [docs/agents.md section 6](agents.md), incident-responder, `/incident` | no |
| Teardown and cleanup | [handoff, teardown and cost stop][teardown]; `scripts/cleanup.sh` runs only by the human | no |

## Common failures

| Symptom | First check | Source |
| --- | --- | --- |
| `sbt` waits for a lock | Another worktree holds `/tmp/scholarchain-sbt.lock`; use `scripts/locked-check.sh` | [locked_check.py](../scripts/lib/locked_check.py) |
| Plan rejects `source_sha256` | The manifest value must be a 64 hex string | [Phase 14 and 15 records](agent-runs/phase-15) |
| Startup probe fails for a role | Compare the role environment with `ServiceConfig` | [services MODULE.md](../modules/services/MODULE.md) |
| Unexpected spend | Stop at the cost gate and follow teardown | [handoff][teardown] |
| TODO(live) other failures | add from the Phase 15 and 16 run records | none yet |

## Offline replay

```sh
source toolchain/env.sh
.claude/hooks/validate-agent-files.sh
python3 -B -m unittest scripts.tests.test_release_smoke
```

Observed on 2026-11-30: the first prints `validate-agent-files OK`; the second runs 10
tests, `OK`.

[rehearsal]: agent-runs/phase-13/offline-release-rehearsal.md
[proof]: agent-runs/phase-14/offline-handoff.md#smallest-deployed-sample-proof
[teardown]: agent-runs/phase-14/offline-handoff.md#teardown-and-cost-stop
