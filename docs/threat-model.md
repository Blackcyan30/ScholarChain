# Threat model

Scope: the ScholarChain runtime, its pipeline and the agent factory that built them.
Each row names a control that exists in the repository and its evidence.
A control with no test or run record is marked TODO, not claimed.

| Threat | Asset at risk | Control in the repository | Evidence |
| --- | --- | --- | --- |
| Prompt injection through retrieved text | Answer integrity | Answers are claims checked against evidence IDs | [rag MODULE.md](../modules/rag/MODULE.md); TODO(adversarial run) live injection results |
| Data poisoning of source records | Graph and vectors | Source SHA-256 pins, reject counters, contradictory identifiers fail the Spark export | [JOBS.md](../modules/hadoop/JOBS.md), [EXPORT.md](../modules/spark/EXPORT.md), [adversarial suites](../tests/adversarial) |
| Credential exposure | Keys, tokens | Secrets only from Secrets Manager or `${VAR}`; `.env`, key and state files are denied to agent reads | [settings](../.claude/settings.json), [hard rule 4](../AGENTS.md#hard-rules) |
| Over-permission | Cloud account | Separate deploy and runtime roles; agents hold read-only `aws-api`; the only cloud write path is `scripts/deploy.sh` after the human gate | [Terraform README](../infra/terraform/README.md), [docs/agents.md](agents.md) |
| Denial of service | API, Bedrock cost | Authorization before body read, typed `TIMEOUT` errors, zero default ECS counts, $25 budget cap | [services MODULE.md](../modules/services/MODULE.md); TODO(experiment D) measured limits |
| Destructive commands | Data, infra | Hooks block forced pushes, Terraform apply and destroy, and bucket and table deletes; cleanup only by the human | [guard-dangerous.sh](../.claude/hooks/guard-dangerous.sh), probe below |
| Provenance tampering | Evidence | Length-prefixed SHA-256 over source references; run manifests; filed reports are never edited | [storage MODULE.md](../modules/storage/MODULE.md), [evidence format](agent-runs/README.md) |
| Agent writes outside its territory | Repository | `guard-ownership.sh` reads the territory block of `docs/agents.md` | [docs/agents.md section 2](agents.md) |

Replay the two hook probes:

```sh
source toolchain/env.sh
python3 -I -m unittest discover -s .claude/hooks -p 'test_guard_dangerous.py'
python3 -I -m unittest discover -s .claude/hooks -p 'test_guard_ownership.py'
```

Both print `OK`; observed on 2026-11-30 with exit 0 (10 tests for the first).

Known gaps at the Phase 14 handoff: manual cleanup re-review and the automatic
retirement repair were open ([final report limitations](../reports/final-report.md)).
TODO(Phase 17 gate): update this paragraph from the final review.
