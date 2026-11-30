HARNESS: claude-code
MODEL: claude-haiku-5-5 (mechanical task, standard tier)

ADDENDUM TO: docs/agent-runs/inbox/20261130T222000Z-experiment-engineer-P15-T88.md (BLOCKED-ON, superseded)

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T88 re-issue (approved file, gate lines, launch command)

FILES CREATED: experiments/phase15-course/approved-draft/p15-ingest-100k-1.approved.json
FILES MODIFIED: none

COMMANDS RUN:
- python3 -B write of the approved file from the draft (state APPROVED, nothing else)
- python3 -B -c "... course_window.validate ..." on the approved file, as is
- shasum -a 256 on the approved file
- git merge-base --is-ancestor 8aa7b9e9... main (read-only)
- python3 -B scripts/lib/course_experiment.py --help (read-only)

TEST RESULTS: none (no sbt, nothing written on main).

VALIDATION RESULTS:
- course_window.validate, p15-ingest-100k-1.approved.json, as is - PASS.
- Manifest SHA-256 - 540a5a8e48be0972094ad67383f060ff137d7088a9056db0ce5232859fb999a1
- git merge-base --is-ancestor 8aa7b9e9c6c8fc7b1c893b5961eb7958c3ed3f1a main - ANCESTOR_OK.
- No placeholder left (grep "<" count 0).

(2) GATE LINES (course_window.py:240-258 and 547-557, plus the manifest check in
course_experiment.py:176-177):
- 547-557 (prepare_ingestion) reads the manifest only and adds no gate line.
- 240-258 (cost_approval and window_receipt) reads two gate fields, not one:
  - APPROVED-EXPERIMENT-COST-LIMIT-USD: 1.95 (must equal maxCostUsd)
  - BUDGET-REMAINING-USD: must exist once and be at least 1.95; 15.22 after the loader sign.
- The third line is the one the coordinator's list leaves out, and it is required:
  - APPROVED-EXPERIMENT-MANIFEST-SHA256: 540a5a8e48be0972094ad67383f060ff137d7088a9056db0ce5232859fb999a1
  (course_experiment.py:176-177)
- Each name must appear exactly once. The gate is read at main HEAD, so the lines must be
  committed on main before launch. No --run-gate and no --plan (course_window.py:857).
- Main must also hold the approved file byte-identical at
  docs/agent-runs/phase-15/approved/p15-ingest-100k-1.json (course_experiment.py:163-172).

(3) LAUNCH COMMAND (checked against the argparse above):
scripts/run-experiment.sh --course --manifest /Users/talha/dev/ScholarChain-release/docs/agent-runs/phase-15/approved/p15-ingest-100k-1.json --execute --deployment-receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/release-8aa7b9e.json

- Run from the clean checkout at 8aa7b9e (the code's root; release.clean_commit must match).
  The T57 report names /Users/talha/dev/ScholarChain-release as that checkout; not verified here.
- Evidence cannot go under target/deploy-engineer/p14/. The code writes it to
  <checkout>/scripts/target/experiments/<commit>/<runId> (course_window.py execute). The
  launch writes no new receipt; the release receipt is an input only.
- CA bundle: not needed. ca_bundle_path() is called only in prepare_generator (course_window.py:623),
  so the ingestion path never reads CURL_CA_BUNDLE.

ASSUMPTIONS:
- The approved file on main is byte-identical to the file written here (the sha above).
- The clean checkout is the release one at 8aa7b9e.

RISKS:
- The evidence path cannot be set from the command line. Changing it needs a code change
  in scripts/lib/course_window.py (owner: infra-engineer, per the hook's scratch rule).
- Launch by 21:20:00Z (from T87).
- BUDGET-REMAINING-USD is read from main's gate, not from this report.

MANUAL ACTION REQUIRED: Human commits the approved file to the approved path, adds the
manifest SHA and cost lines to main's human-gate.md, and confirms the budget line.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Human sign-off on main, then the launch command above.
