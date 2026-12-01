HARNESS: claude-code
MODEL: claude-opus-5-5 (Opus 5.5), per the work order

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: P17-T-DEMO
FILES CREATED: docs/demo-script.md, docs/agent-runs/phase-15/recording-window.md
FILES MODIFIED: docs/agent-runs/human-decisions-2026-11-23.md (new C14 section 10)
COMMANDS RUN: read-only git, ls, grep, sed; hook tests; `bash scripts/locked-check.sh check`
TEST RESULTS:
- `bash scripts/locked-check.sh check` - exit 0, `[success] Total time: 606 s`, 0 failed
- `python3 -B .claude/hooks/test_guard_dangerous.py -v` - Ran 10 tests, OK
- `python3 -B .claude/hooks/test_verify_tests_ran.py` - Ran 3 tests, OK
VALIDATION RESULTS:
- Part A commands for items 1, 4, 5, 7, 8, 17, 18, 21 replayed at 28c24aa; rest marked.
- `bash -n` on all 21 shell blocks - syntax ok; JSON helpers tested on a mock reply.
- Every link and anchor in the three files resolves; no em dash; long lines are
  verbatim text or one URL token only.
ASSUMPTIONS: teardown takes E: 45 min (no measured duration); scholarchain-project can
read DynamoDB, S3 Vectors and the token secret.
RISKS:
- Open gaps G1 to G6 in docs/demo-script.md: EMR and F evidence not committed (P17-T8);
  teardown receipt path unknown; no direct Neptune path for the human (item 11 uses
  /v1/graph); no query flags an unsupported claim live (fixture A16 instead);
  `runtime_stop_at` must cover the window (infra-engineer); graph count must be nonzero.
- All Part B commands are not yet observed.
- Links to the cut list point into inbox/ and break when it is filed.
- Hook denial, verbatim: "Blocked by guard-dangerous hook: running scripts/cleanup.sh
  (human only)." on an `ls` naming that script; not retried.
- STATUS.md not edited, per the order.
MANUAL ACTION REQUIRED: the human records Part A and Part B, then types "recording done".
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Phase 15 release plan with `runtime_stop_at` covering the window.
