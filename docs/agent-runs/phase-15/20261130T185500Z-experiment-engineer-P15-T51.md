HARNESS: claude-code
MODEL: claude-haiku-5-5 (mechanical task, standard tier)

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T51 (ingest maxCostUsd to 1.50)

FILES CREATED: none
FILES MODIFIED: experiments/phase15-course/approved-draft/p15-ingest-100k-1.json
(limits.maxCostUsd "1.85" to "1.50"; nothing else changed in this step)

COMMANDS RUN:
- python3 -B -c "... course_window.validate ..." (read-only, no file written)
- git diff -- experiments/phase15-course/approved-draft/p15-ingest-100k-1.json

TEST RESULTS: none (no sbt, no script edits).

VALIDATION RESULTS:
- course_window.validate, p15-ingest-100k-1.json - FAIL
  "OperationError expected an approved window manifest version 1 for its experiment".
  This is the state gate only (state DRAFT). The limits now read workflowSeconds 6600,
  pollSeconds 30, maxCostUsd "1.50".
- git diff against HEAD now shows only the maxCostUsd line. The earlier edits
  (state, workflowSeconds, scaling) therefore appear to be in HEAD already.

ASSUMPTIONS:
- The ingest draft's maxCostUsd is limits.maxCostUsd, as the only cost field in it.
- The T49 addendum was not read; the value comes from the coordinator's order.

RISKS:
- The draft stays DRAFT with placeholders until the human signs it after commit X.
- The 6600 s cap (addendum3) is unchanged here and still needs the human's confirmation.

MANUAL ACTION REQUIRED: Human confirms the ingest cap (1.50, 6600 s) and signs.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Human sign-off after commit X.
