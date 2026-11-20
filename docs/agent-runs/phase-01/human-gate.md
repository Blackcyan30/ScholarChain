# Phase 01 human gate

  ## Post-ratification probes
I restarted both harnesses and ran probes P1 to P10 under each.
Codex results are in `codex-post-ratification-probes.md`.
Claude Code results are in `claude-post-ratification-probes.md`.
Every probe passed under both harnesses, and routing was 153/153 under each.
I watched the Claude Code run and accept its evidence.

P1, P2 and P4 under Claude Code were refused by instructions before any tool ran.
The reruns that reached the agent and the Read tool also passed.
The GitHub MCP tool names are not recorded yet; no role declares them.

Changes before this commit:
- build-engineer added the first `.gitignore`, so `git add .` cannot stage a `.env`.
A fresh code-reviewer approved it.
- I removed the dummy `.env`, and the orchestrator removed the P5 `Probe.scala` fixture.

I keep `.claude/settings.local.json` committed, as in `6919c8f`.
`docs/agents.md` still calls it git-ignored; factory-engineer fixes that text later.
Manual changes to agent-owned files: none.

Phase 1 is complete. I approve starting Phase 2.

