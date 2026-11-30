HARNESS: claude-code
MODEL: claude-haiku-5-5 (mechanical task, standard tier)

ADDENDUM TO: docs/agent-runs/inbox/20261130T163500Z-experiment-engineer-P15-T34-addendum2.md

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T34 correction (ingest workflowSeconds to 6600)

FILES CREATED: none
FILES MODIFIED: experiments/phase15-course/approved-draft/p15-ingest-100k-1.json
(limits.workflowSeconds 9000 to 6600; nothing else changed in this step)

COMMANDS RUN:
- python3 -B -c "... course_window.validate ..." (read-only, no file written)

TEST RESULTS: none (no sbt, no script edits).

VALIDATION RESULTS:
- course_window.validate, p15-ingest-100k-1.json - FAIL
  "OperationError expected an approved window manifest version 1 for its experiment".
  This is the state gate only (state DRAFT). The window limits now read
  workflowSeconds 6600, pollSeconds 30, maxCostUsd 1.85.

ASSUMPTIONS:
- workflowSeconds is limits.workflowSeconds, as in addendum2.
- 6600 s is 110 min, about 1.4x the 75 to 80 min estimate.

RISKS:
- A run that takes more than 6600 s times out. The T32-R1 estimate is 72 to 80 min,
  so the margin is 30 to 38 min.
- The cap is well below the original 240 min (14400 s) and the 9000 s in addendum2.
  The human confirms the cap before sign-off.

MANUAL ACTION REQUIRED: Human confirms the 6600 s cap and signs the draft after commit X.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Human sign-off after commit X.
