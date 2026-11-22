HARNESS: claude-code
MODEL: opus (claude-opus-5-5), high tier

Addendum to docs/agent-runs/inbox/20261122T073005Z-factory-engineer-P04-F1.md
(repair round P04-F1-R3).

STATUS: BLOCKED-ON
OWNER: factory-engineer
WORK ORDER: P04-F1-R3.
FILES CREATED: this addendum.
FILES MODIFIED: .claude/hooks/guard-ownership.sh, guard-dangerous.sh,
test_guard_ownership.py, test_guard_dangerous.py, docs/agents.md.
COMMANDS RUN: bash -n after every guard-ownership edit; both hook test suites;
validator; render.sh --check. Routing not rerun: no role or description changed.
TEST RESULTS:
- python3 -I .claude/hooks/test_guard_ownership.py - Ran 24 tests, OK
- python3 -I .claude/hooks/test_guard_dangerous.py - Ran 6 tests, OK
VALIDATION RESULTS:
- validate-agent-files.sh - OK: 19 roles, 369 files with one writer
- render.sh --check - OK: 44 generated files match their sources
- bash -n guard-ownership.sh and guard-dangerous.sh - OK; no single quote in the
  embedded Python (tested)
ASSUMPTIONS: agents never need git worktree beyond list; the human manages worktrees.
RISKS:
- Item 1: checkout or switch is blocked when any target (positional, or the value of
  -b, -B, -c, -C, --orphan) is main, master or another track, or with
  --ignore-other-worktrees, creating or not.
- Item 2: fetch with --update-head-ok, -u, -c remote.* or a refspec into those
  branches is blocked; every git worktree subcommand but list is blocked.
- Item 3: the commit -n shape is matched per command segment (; & | newline);
  quoted grep, egrep, fgrep and rg patterns are data. Masking now applies only to a
  git or grep word in command position, and never when the text could run as code (a
  pipe into a shell, eval, source, $( or backtick, xargs into a shell, a shell -c);
  this also closes an R2 gap where `echo git commit -m ... | sh` was masked.
- docs/agents.md section 4 lists items 1 and 2 as mechanical. Two lines I meant to
  touch stay as they were (the instruction-only list still names fetch refspecs, and
  the guard-dangerous sentence does not mention grep patterns); both understate, none
  overclaims.
MANUAL ACTION REQUIRED: none beyond the original report.
BLOCKED-ON OWNER: orchestrator (decide whether the doc touch-up above is wanted)
BLOCKED-ON EVIDENCE: my read-only grep to locate those lines was denied, and I did
not redo it another way: "PreToolUse:Bash hook error:
[\"$CLAUDE_PROJECT_DIR\"/.claude/hooks/guard-dangerous.sh]: Blocked by
guard-dangerous hook: the command matches forbidden pattern '--no-verify'."
Cause: the search pattern held backticks, so the mask kept it (by design).
NEXT GATE: fresh code-reviewer re-review, then ratification and a restart.
