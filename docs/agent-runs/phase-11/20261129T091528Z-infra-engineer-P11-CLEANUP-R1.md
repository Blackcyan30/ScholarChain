HARNESS: claude-code
MODEL: claude-sonnet-5-5 (standard tier, per the work order)

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P11-CLEANUP-R1, fixes F1-F8 of target/reviews/review-P11-CLEANUP-R0.md
FILES CREATED: docs/agent-runs/inbox/20261129T091528Z-infra-engineer-P11-CLEANUP-R1-runbook.md (F5 text for documentation-engineer)
FILES MODIFIED: scripts/cleanup.sh (comment), scripts/lib/course_cleanup.py, scripts/lib/course_cleanup_cli.py, scripts/tests/test_course_cleanup.py, scripts/tests/test_course_cleanup_cli.py
COMMANDS RUN: unittest discover (below), bash -n scripts/cleanup.sh. No AWS call, no cleanup run.
TEST RESULTS:
- SC_TERRAFORM=... SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests -p 'test_course_cleanup*.py' - Ran 49, OK
- same without -p (whole scripts suite) - Ran 314, OK (skipped=3), no window-teardown failures
- bash -n scripts/cleanup.sh - pass
VALIDATION RESULTS: no Terraform or stateful change. Fixes:
- F1: dispatch() refuses first on CLAUDECODE, SCHOLARCHAIN_ROLE, CODEX_SANDBOX, CODEX_SANDBOX_NETWORK_DISABLED, CODEX_THREAD_ID, CODEX_CI (repo had no Codex detection). Hook-side match for the dispatcher path is factory-engineer's.
- F2: `--inventory --out <dir>` writes before-inventory.json and a draft reviewed-deletions.json, prints the five gate SHA-256 values, and never applies. A test feeds the drafts into a full run. plan.sh has no cleanup operation and phase12_ops.py is off limits, so the human makes the delete-only plan with a raw `terraform plan -out` (companion file).
- F3: address pattern accepts quoted keys such as "203.0.113.4/32". The delete allowlist is unchanged.
- F4: apply uses Popen, default 3600 s (`--apply-deadline-seconds`, 600-14400), then SIGINT and a 900 s grace, never kill.
- F5: --help and the module docstring list --confirm and the 12 gate fields.
- F6: "inventory drift" refusal keeps the observed inventory in result.before.json and writes a REFUSED_INVENTORY_DRIFT receipt.
- F7: a receipt path or --out inside the repo is refused before observing.
- F8: the failure line starts with `==>`.
ASSUMPTIONS: A stubborn Terraform is left running with its pid named, not killed.
RISKS: not exercised against real Terraform or AWS. Tests that call dispatch clear the agent markers.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: re-review by code-reviewer
