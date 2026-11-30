HARNESS: claude-code
MODEL: claude-haiku-5-5 (mechanical task, standard tier)

ADDENDUM TO: docs/agent-runs/inbox/20261130T162000Z-experiment-engineer-P15-T34-addendum.md

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T34 small follow-up (ingest workflowSeconds to 9000)

FILES CREATED: none
FILES MODIFIED: experiments/phase15-course/approved-draft/p15-ingest-100k-1.json
(limits.workflowSeconds 14400 to 9000; nothing else changed in this step)

COMMANDS RUN:
- python3 -B -c "... course_window.validate ..." (read-only, no file written)

TEST RESULTS: none (no sbt, no script edits).

VALIDATION RESULTS:
- course_window.validate, p15-ingest-100k-1.json - FAIL
  "OperationError expected an approved window manifest version 1 for its experiment".
  This is the state gate only (state DRAFT). The window limits now read
  workflowSeconds 9000, pollSeconds 30, maxCostUsd 1.85.

ASSUMPTIONS:
- workflowSeconds is limits.workflowSeconds (the draft has no ingestion-level copy).
- 9000 s is 150 min, about 2x the 75 to 80 min estimate.

RISKS:
- This replaces the 240 min (14400 s) cap that the earlier order required.
  Confirm the cap change with the human; the window bound is 14400, so 9000 fits.
- The draft stays DRAFT until the human signs it after commit X.

MANUAL ACTION REQUIRED: Human confirms the 9000 s cap and signs the draft.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Human sign-off after commit X.
