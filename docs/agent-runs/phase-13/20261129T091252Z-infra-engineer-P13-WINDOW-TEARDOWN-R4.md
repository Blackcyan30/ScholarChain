HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), per the work order
STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P13-WINDOW-TEARDOWN-R4
FILES CREATED: this report and `...-R4-tests.md` (31 new test names and proofs).
FILES MODIFIED: scripts/lib/window_teardown.py, scripts/tests/test_window_teardown.py.
Other listed files needed no change.
COMMANDS RUN: unittest discover (window file, then full), `bash -n`, `git diff --check`.
No AWS, Terraform or git write.
TEST RESULTS:
- `SC_TERRAFORM=<t2 terraform> SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests` - pass, 299 run, 3 skipped.
- Window file alone, 50 to 81 tests, pass.
- Old pointer check restored in a scratch run: 11 new tests failed, so they are real regression tests.
VALIDATION RESULTS:
- Stateful replacements: none. Plan counts, SHA-256, IAM and cost: not applicable, no plan run.
- `bash -n` teardown-window.sh, plan.sh, deploy.sh - pass. `git diff --check` on both files - clean.
- Fix 1: `_verify_live_pointer` now raises DRAIN_RETRY for any mismatch (valid, unqualified) or lookup failure.
  The watcher re-runs the whole drain (EMR read twice).
  At the deadline it raises `WindowHeld`.
  `retire` writes a HELD receipt (reason, plan SHA-256, receipt digest) plus the current inventory, then exits 1.
- Fix 2: loader reconciliation did not exist, so I added it.
  `verify_loader` runs in the same retry lane, before archive, attempt claim and apply, and in `--reconcile`.
  It needs the stopped or never-launched task and a terminal or absent load.
  A terminal load failure is recorded and does not block deletion.
ASSUMPTIONS:
- The gate is signed before the loader runs, so only the pins are signed: sample, task definition, ECS cluster ARN and Neptune resource ID.
- The launcher's receipt is passed with the new required `--loader-evidence` and polled.
  Its digest goes in the attempt record.
- Live ECS reads corroborate the receipt. Neptune's load state is private, so it comes from the receipt.
- ECS keeps stopped tasks about 1 hour. A missing task is accepted only when nothing runs.
RISKS:
- The receipt schema is mine, so the launcher (not yet built) must emit it.
- The gate now needs 4 new `APPROVED-WINDOW-LOADER-*` fields and the doc needs updating (documentation-engineer).
- Live plan, archive readback and deletion stay unverified. Not reviewed. Not committed.
MANUAL ACTION REQUIRED: none yet. A live plan SHA-256 and cost come from a later gated run.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: fresh code-reviewer on the R4 diff, then the group-end `sbt check`.
