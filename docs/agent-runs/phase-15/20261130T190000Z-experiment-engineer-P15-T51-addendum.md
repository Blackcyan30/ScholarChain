HARNESS: claude-code
MODEL: claude-haiku-5-5 (mechanical task, standard tier)

ADDENDUM TO: docs/agent-runs/inbox/20261130T185500Z-experiment-engineer-P15-T51.md

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T51 follow-up (ingest maxCostUsd to 1.95, 1/3 headroom rule)

FILES CREATED: none
FILES MODIFIED: experiments/phase15-course/approved-draft/p15-ingest-100k-1.json
(limits.maxCostUsd "1.50" to "1.95"; nothing else changed in this step)

COMMANDS RUN:
- python3 -B -c "... course_window.validate ..." (read-only, no file written)
- git diff -- experiments/phase15-course/approved-draft/p15-ingest-100k-1.json

TEST RESULTS: none (no sbt, no script edits).

VALIDATION RESULTS:
- course_window.validate, p15-ingest-100k-1.json - FAIL
  "OperationError expected an approved window manifest version 1 for its experiment".
  This is the state gate only (state DRAFT). The limits now read workflowSeconds 6600,
  pollSeconds 30, maxCostUsd "1.95".
- git diff against HEAD shows "1.85" to "1.95" only, so HEAD already holds the other edits.

ASSUMPTIONS:
- The 1/3 headroom rule is applied as the coordinator gave it (1.46 x 1.33 = 1.94, rounded to 1.95).
- No other limit was changed; the 6600 s cap has no headroom check here.

RISKS:
- The 6600 s cap is only about 1.4 times the 75 to 80 min estimate, so the new rule may
  also apply to it. The coordinator should decide before sign-off.
- The draft stays DRAFT with placeholders until the human signs it after commit X.

MANUAL ACTION REQUIRED: Human confirms 1.95 and whether the 6600 s cap also needs headroom.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Human sign-off after commit X.
