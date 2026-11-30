HARNESS: claude-code
MODEL: claude-haiku-5-5 (mechanical task, standard tier)

ADDENDUM TO: docs/agent-runs/inbox/20261130T161000Z-experiment-engineer-P15-T34.md

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T34 follow-up from the coordinator (drop the three unknown fields)

FILES CREATED: none
FILES MODIFIED: experiments/phase15-course/approved-draft/p15-ingest-100k-1.json
(removed expectedDurationMinutes, scaling.regions, scaling.requestsPerMinutePerRegion)

COMMANDS RUN:
- course_experiment.validate and course_window.validate (python3 -B -c, read-only)
- bash scripts/run-experiment.sh --manifest <file> --validate-only (x3)
- in-memory window check with state and commit substituted (no file written)

TEST RESULTS: none (no sbt, no script edits).

VALIDATION RESULTS (exact parse results):
- course_experiment.validate, p15-spark-100k-1.final.json - PASS.
- course_experiment.validate, p15-spark-100k-2.json - FAIL
  "OperationError expected an approved stage manifest version 1" (state DRAFT).
- course_experiment.validate, p15-ingest-100k-1.json - FAIL
  "OperationError expected an approved window manifest version 1 for its experiment".
- course_window.validate, p15-ingest-100k-1.json - FAIL, same message.
  The field-set rejection is gone; the state gate is the only remaining rejection.
- run-experiment.sh --validate-only, all three files - EXIT 1,
  "experiment manifest rejected: schema_version must be 1". This inline preflight
  expects the snake_case phase15-vector-ingestion schema. It also rejects the signed
  final file, so it does not apply to these drafts.
- In memory, ingest with state APPROVED and the 6cc9ff commit - FAIL
  "window time, sampling or cost limit is outside the supported bounds". The same
  require (course_window.py:135-138) checks the receipt digest, still a placeholder,
  so the cause is not isolated.

ASSUMPTIONS:
- The window schema has no rpm field, so requestsPerMinutePerRegion is dropped.
- minCapacity 0 and maxCapacity 4 are kept; both are known to the schema.
- The duration estimate (72 to 80 min) and the regions stay in the original report only.

RISKS:
- Drafts stay DRAFT until the human signs them. Both need placeholders replaced
  (commit, receipt, prefix, prior counts) and new planSha256 and receipt at the
  deploy of X. spark-2 still carries run 1's planSha256 and receipt.
- The 3 to 4 worker and 13 rpm rule lives only in the tfvars and the report.

MANUAL ACTION REQUIRED: Human signs both drafts after X and the deploy receipts.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Human sign-off after commit X, then validation with the real state and commit.
