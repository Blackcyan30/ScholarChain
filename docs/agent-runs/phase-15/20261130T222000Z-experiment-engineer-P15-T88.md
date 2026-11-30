HARNESS: claude-code
MODEL: claude-haiku-5-5 (mechanical task, standard tier)

STATUS: BLOCKED-ON
OWNER: experiment-engineer
WORK ORDER: P15-T88 (APPROVED ingest manifest, gate lines, launch command)

FILES CREATED: none
FILES MODIFIED: none

COMMANDS RUN:
- grep of course_window.py, course_experiment.py and phase12_ops.py (read-only)
- grep of the working copy of /Users/talha/dev/ScholarChain/docs/agent-runs/phase-15/human-gate.md
- a git show of main's human-gate.md into target/infra-engineer/p14/, DENIED by the hook
  (no output, no file written)

TEST RESULTS: none (no sbt, no writes on main).

VALIDATION RESULTS: none yet; the approved file (1) was not written after the denial.

Denial, verbatim:
"PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-ownership.sh]:
Blocked by guard-ownership hook: experiment-engineer may not write
target/infra-engineer/p14/main-human-gate-readonly.md; root target/ scratch belongs to
infra-engineer, orchestrator. A denied action is a stop (AGENTS.md, Hard rules): report
BLOCKED-ON with this message verbatim and stop; never reach the same result through
another tool (a shell redirect, tee, cp, mv, a script or another agent)."

Observed but not verified against main HEAD: the working copy of main's human-gate.md
(mtime 14:01) shows APPROVED-COMMIT 8aa7b9e9c6c8fc7b1c893b5961eb7958c3ed3f1a,
COST-ESTIMATE-USD 1.35 and BUDGET-REMAINING-USD 18.52. The coordinator's 17.17 is not in
that copy.

Source facts for the gate (read from the code, not run):
- course_window.py:240 reads APPROVED-EXPERIMENT-COST-LIMIT-USD and
  BUDGET-REMAINING-USD at the gate commit.
- course_experiment.py:176-177 reads APPROVED-EXPERIMENT-MANIFEST-SHA256 and requires
  it to equal the manifest's SHA-256.
- The launcher takes no --run-gate or --plan (course_window.py:857).
- The CA bundle is read only on the HTTPS path (course_window.py:578-583, 623); the
  ingestion's AWS calls do not use it. Not confirmed for the ingestion path.

ASSUMPTIONS: none

RISKS:
- The approved file, the gate lines and the launch command are not produced.
- The launch must still start by 21:20:00Z (from T87).

MANUAL ACTION REQUIRED: The coordinator or infra-engineer (owner of target/) must grant the
read of main's human-gate.md, or supply it, and decide whether the hook should allow it.

BLOCKED-ON OWNER: infra-engineer (owner of target/, per the hook message)
BLOCKED-ON EVIDENCE: the verbatim denial above
NEXT GATE: the coordinator resolves the denial, then P15-T88 is rerun.
