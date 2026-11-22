---
description: Write a clean ScholarChain handoff note into STATUS.md through documentation-engineer (current task group, done, half done, file state, exact next step, verify commands) so any harness can continue without redoing work, then stop. Run it before a cut-off or a harness switch, never just because a task group ended.
allowed-tools: Read, Grep, Glob
---
<!-- GENERATED from .agents/skills/handoff/SKILL.md by .agents/render.sh - do not edit; edit the source and re-run. -->

<argument> = optional free text from the user about why the session is stopping.

Responsible agent: **documentation-engineer** (owns `STATUS.md` and the phase records).
The orchestrator gathers the facts and delegates; it never writes `STATUS.md` or a report
itself.
Run it when the human asks, before a harness switch, and as soon as the orchestrator
knows a cut-off is coming (usage limit, end of session).
A task group ending is not a reason: the orchestrator runs the whole phase in one session,
and the milestone update at each group end is already the checkpoint.

1. Gather from primary sources only: the phase task list in `STATUS.md`, the report
   files in `docs/agent-runs/inbox/` and the filed ones in `docs/agent-runs/phase-NN/`,
   `git status --short` and `git diff --stat`.
   A running subagent that is about to be cut off writes its report file at once,
   half-done state under RISKS, and returns its digest.
2. Use the **documentation-engineer** agent, citing the inbox report paths and at most
   five summary lines, never re-typed reports, to file the inbox reports into the phase
   folder and write the handoff section of `STATUS.md`, pruning what is finished:
   - phase, current task group with its owners, and the harness and model that ran it;
   - groups done, the next group, anything left half done;
   - the state of every changed file (finished, partial, or must be discarded);
   - the exact next step, written as the next work order line;
   - the commands that verify the state (`git status --short`,
     `.agents/render.sh --check`, `sbt check` when sources changed);
   - which harness to continue in and the exact command to start it there, for example
     `cd ~/dev/ScholarChain && codex "Read STATUS.md and continue with its next step."`;
   - <argument>, if given.
   An agent cut off by a usage limit wrote nothing after the limit, so the note relies
   only on `STATUS.md`, inbox reports and `git status`, never on a last-moment save.
   In two-track mode (AGENTS.md) the note goes in the track's own `STATUS.md` section,
   names the track branch and worktree, keeps the track's fixed harness, and the resume
   is the human's outside loop, not a harness switch.
3. Too close to the cut-off to delegate: write the same note to
   `docs/agent-runs/phase-NN/handoff.md` (orchestrator territory) instead; the next
   session's first task routes it to documentation-engineer for `STATUS.md`.
4. Stop. Never commit (in two-track mode the orchestrator's normal track commits still
   apply); end with the resume command so the human can continue in the
   harness named.

Report: the `STATUS.md` (or `handoff.md`) path, the next step it names, the harness to
continue in and the exact resume command.

Arguments given by the user: $ARGUMENTS
