# Track 2 routing history, 2026-11-23

Track 2 recorded these C14 overrides in `STATUS.md` before the final C2 decision.
The final decision supersedes the correction, and the merge request was completed.

```text
C2 correction from me (C14, record it): every spawn_agent call sets agent_type to the
  owning role and also model and reasoning_effort per C2. The ownership hook knows an
  agent only by agent_type; an untyped spawn is "default", owns nothing and gets no role
  instructions. Never spawn untyped, including documentation-engineer and code-reviewer.
  Any review done by an untyped agent this session is redone by agent_type
  code-reviewer before its work is committed. Do not edit .agents/**, .codex/** or
  AGENTS.md: Track 1 is changing the model floor, and you get it through main.
```

```text
Main now has Track 1's model-floor commit 3888f54. Merge main into track-2 now (C14
  override of the group-boundary rule), list it as a shared change, and confirm that
  .codex/agents/*.toml all say gpt-6.2-sol. From then on, standard-tier roles run on
  Sol and you may resume them, including documentation-engineer at milestones.

Merge now, record immediately afterward
```
