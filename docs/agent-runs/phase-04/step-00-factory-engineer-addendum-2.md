HARNESS: claude-code
MODEL: opus (claude-opus-5-5), high tier

Addendum to docs/agent-runs/inbox/20261122T073005Z-factory-engineer-P04-F1.md and
docs/agent-runs/inbox/20261122T074200Z-factory-engineer-P04-F1-addendum.md
(repair round P04-F1-R4, stopped by the human after this round).

STATUS: COMPLETE
OWNER: factory-engineer
WORK ORDER: P04-F1-R4, wrapped up at a consistent point; all R4 edits were finished.
FILES CREATED: this addendum.
FILES MODIFIED: .claude/hooks/guard-ownership.sh (git check rewritten by class),
.claude/hooks/test_guard_ownership.py, docs/agents.md (section 4 lists).
COMMANDS RUN: bash -n after the guard-ownership edit; both hook test suites; validator;
render.sh --check. Routing not rerun: no role or description changed.
TEST RESULTS:
- python3 -I .claude/hooks/test_guard_ownership.py - Ran 28 tests, OK (the overnight
  cases included: add, commit, merge main, status, log -n 5, diff, show, plain fetch,
  checkout -- file, checkout -b feature-x, source toolchain/env.sh && sbt check)
- python3 -I .claude/hooks/test_guard_dangerous.py - Ran 6 tests, OK
VALIDATION RESULTS:
- bash -n guard-ownership.sh and guard-dangerous.sh - OK; no single quote in the
  embedded Python (tested)
- validate-agent-files.sh - OK: 19 roles, 370 files with one writer
- render.sh --check - OK: 44 generated files match their sources
ASSUMPTIONS: agents never need config or remote writes, worktree changes or resets to
a commit other than HEAD.
RISKS:
Closed in R4:
- Every git subcommand is classed (read-only, config and remote reads, local writes
  in the own worktree, commit-making by the orchestrator); an unknown one is blocked.
- `git reset` only unstages (no commit, `--`, or `HEAD`), in the own worktree only;
  `reset --soft|--keep|--mixed|--merge track-1` via `-C` into main is blocked.
- Unique prefixes of long options are read in full for checkout, switch, branch,
  fetch, reset, symbolic-ref, update-ref, config and merge (`--force-create=main`,
  `--ignore-o`, `--forc`, `--refm`); `--create` and `--force-create` values count.
- `git stage` is treated as add.
Carried (not done, the loop was stopped):
- The guard-dangerous sentence in docs/agents.md section 4 does not mention that grep
  and rg patterns are read as data (understates; nothing overclaims).
- The class is closed only for commands typed into the shell tool; git run by a
  script or program, and environment or config set before the session, stay
  instruction-only.
- Proposed follow-up: a git reference-transaction hook in .agents/githooks that
  rejects any update to refs/heads/main (and to the other track branch) when an agent
  environment marker is set, whatever command or script makes it. It is mechanical
  at the ref layer, needs core.hooksPath and a probe under both harnesses, and should
  be its own factory task after the tracks launch.
MANUAL ACTION REQUIRED: as in the original report (ratify, commit on main,
fast-forward both tracks, restart every harness, set the launch flags).
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: human ratification and a restart of every harness.
