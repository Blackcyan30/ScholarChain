# ScholarChain Codex model amendment

The human directed two substitutions based on the original Codex assignments.
The Codex tiers pair with the corresponding Claude tiers for comparison.

| Tier | Previous Codex | New Codex | Claude |
|---|---|---|---|
| High and orchestrator | GPT-6.2 Astra | GPT-6.2 Sol | Opus |
| Standard | GPT-6.2 Sol | GPT-6.1 Terra | Sonnet |
| Low | GPT-6 Luna | GPT-6 Luna | Haiku |

This is the authorized model change for the factory engineer to transcribe.
Use the standalone owner session because the built-in role still has the old model.

## Factory engineer work order

1. Read AGENTS.md, docs/agents.md, the factory role, STATUS.md and PROJECT_MEMORY.md.
2. Set the Codex orchestrator default to `gpt-6.2-sol` in `.codex/config.toml`.
   Keep its current high reasoning effort.
3. In `.agents/models.json`, set the Codex high tier to `gpt-6.2-sol` and
   the standard tier to `gpt-6.1-terra`.
   Keep existing reasoning efforts, the low tier, and Claude settings.
4. Align the model assignments documented in AGENTS.md with the revised ledger.
   The human requested assignment substitutions and declined a separate model rule.
5. Run `.agents/render.sh` to regenerate the role adapters.
   Verify the rendered model for every role, all supported config formats,
   ownership, renderer consistency and models against the tier table above.
   Keep prior phase reports and run logs as historical evidence.
6. Return the complete constitutional diff, its validation and any remaining checks.
   The human ratifies the diff and restarts the harnesses.

No Phase 02 repair or Phase 03 dataset work is part of this amendment.

## Start the owner session

```sh
cd ~/dev/ScholarChain
SCHOLARCHAIN_ROLE=factory-engineer codex -m gpt-6.2-sol \
  -c 'model_reasoning_effort="high"' \
  'Read and execute docs/agent-runs/phase-02/sol-policy-work-order.md.'
```
