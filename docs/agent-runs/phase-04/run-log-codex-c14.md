# Track 1 run log continuation, C14

The final C14 decision in [Track 1 status](../../../STATUS.md#track-1) supersedes C2
and the combined C14 instructions archived below.
The ratified model-floor commit is `3888f54acf39fb90f8605eeb88ff304b6e306150`.

The orchestrator inspected `turn_context` for the `documentation_model_probe` agent
(thread `01a208a6-447b-71c0-87ad-7691a1b24fd4`) and verified `gpt-6.2-sol` at high effort.

The entity-resolution owner reported 1,126 passed, 6 ignored and no failures from
`sbt -Dsbt.task.cpus=1 check`.
See the [owner addendum][entity-check].

[entity-check]:
 ../inbox/20261123T135724Z-entity-resolution-engineer-P05-B3+B7+B5-addendum.md

## Superseded C14 wording

```text
Two human decisions of 2026-11-23 (C14, record both):

  A. C2 correction: every spawn_agent call sets agent_type to the owning role and also
  model and reasoning_effort per C2. The ownership hook knows an agent only by
  agent_type; an untyped spawn is "default", owns nothing and gets no role
  instructions. Typed spawns with a model override already work in this run. Never
  spawn untyped, including documentation-engineer and code-reviewer. P04-B14 is
  unparked: route J02 (P04-T7/P04-B2) to agent_type hadoop-engineer with gpt-6.2-sol
  high, then J01/J04 and the drafts as planned. If a report's MODEL line still shows
  gpt-6.1-terra, keep the work if it passed review, note it, and tell me at the group
  end; never park.

  B. Set the Codex model floor to Sol at the source, so no agent can ever spawn below
  gpt-6.2-sol. I ratify this change now. Route it to agent_type factory-engineer
  (gpt-6.2-sol, high) as one work order:
  1. .agents/models.json, codex mapping only: standard -> gpt-6.2-sol with
     model_reasoning_effort high; low -> gpt-6.2-sol with model_reasoning_effort low.
     Leave the high tier and the claude mapping unchanged; update the _comment if it
     describes the low tier.
  2. Re-render with .agents/render.sh so every .codex/agents/*.toml follows; never
     hand-edit generated files.
  3. AGENTS.md: change only the line that names `gpt-6-luna` as the Codex low model to
     gpt-6.2-sol at low effort. Fix any other mention of gpt-6.1-terra or gpt-6-luna in
     docs/agents.md or .agents/roles/*.md, and nothing else.
  4. Checks: .agents/render.sh --check and .claude/hooks/validate-agent-files.sh pass;
     grep shows no gpt-6.1-terra or gpt-6-luna outside docs/agent-runs. Do not run
     .agents/routing-suite.sh (it calls live models).
  Then a fresh agent_type code-reviewer review, and commit it alone as
  'chore(agents): set the Codex model floor to Sol' with body
  'human decision 2026-11-23, factory-engineer'. List it as a shared change and give me
  the commit SHA. Run J02 and B in parallel; do not stop other work for B.
```
