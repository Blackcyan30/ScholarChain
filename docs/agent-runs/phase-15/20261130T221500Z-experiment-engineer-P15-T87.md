HARNESS: claude-code
MODEL: claude-haiku-5-5 (mechanical task, standard tier)

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T87 (ingest draft for the Z3 release)

FILES CREATED: none
FILES MODIFIED: experiments/phase15-course/approved-draft/p15-ingest-100k-1.json
(commit, deploymentReceiptSha256, priorVectors 0, priorDeadLetters 0)

COMMANDS RUN:
- shasum -a 256 target/deploy-engineer/p14/release-8aa7b9e.json; python3 -B read of the receipt
- aws sts get-caller-identity (profile scholarchain-project, us-east-2, read-only)
- aws s3vectors list-vectors x5 indexes (read-only)
- aws sqs get-queue-attributes on scholarchain-course-embedding-dlq (read-only)
- python3 -B -c "... course_window.validate ..." (file, and in memory with state APPROVED)
- date -u

TEST RESULTS: none (no sbt, no writes on main).

VALIDATION RESULTS:
- Receipt shasum - 9c3e86e3f013eac455b730543e27e9e2274675c749569e9575dfbe588d848a46,
  matches. Commit 8aa7b9e9..., operation release, status READY, runtimeStopAt
  2026-12-01T00:00:00Z, account and region match.
- Live reads (course, read-only): 5 indexes, 0 vectors each, no NextToken, so
  priorVectors 0. DLQ ApproximateNumberOfMessages 0, NotVisible 0, Delayed 0, so
  priorDeadLetters 0.
- course_window.validate, file as is - FAIL "expected an approved window manifest version
  1 for its experiment" (state DRAFT, by design).
- In memory with state APPROVED - PASS.
- Manifest SHA-256 - 0d3fedc4bc87d3013386ec750bcef6388cc4db13cfeae1349228681241b88495
- Window timing: now 20:11:16Z; the window check needs start plus 6600 s, 5 min and
  45 min before 00:00Z, so the latest start is 21:20:00Z.

ASSUMPTIONS:
- The live reads are valid after the release READY; the coordinator asked for them now.
- The schema has no plan SHA field, so planSha256 is not added. The plan is bound by the
  receipt, not by the ingest manifest.
- The budget figure below is not verified: 18.58 is the last signed value in the T57 report.

GATE LINES the human must add to docs/agent-runs/phase-15/human-gate.md on main:
- APPROVED-EXPERIMENT-COST-LIMIT-USD: 1.95
- BUDGET-REMAINING-USD: <human sets from the current ledger; T57 showed 18.58>
Source: course_window.py:240-258 (window_receipt) reads the receipt, not the gate, and
course_window.py:547-557 (prepare_ingestion) reads only the manifest. The only gate fields
are COST_FIELD (line 63) and BUDGET-REMAINING-USD, read by cost_approval. Each name must
appear exactly once.

RISKS:
- Launch by 21:20:00Z or the window check fails; a 6600 s run needs the 45 min recording
  window as well.
- The draft stays DRAFT until the approved copy lands on main with the state APPROVED
  and the gate lines above.

MANUAL ACTION REQUIRED: Human adds the two gate lines on main and sets the budget figure.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Human sign-off, then launch by 21:20:00Z.
