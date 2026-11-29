HARNESS: codex
MODEL: gpt-6.2-sol, reasoning effort high
STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P13-WINDOW-TEARDOWN R2
FILES CREATED: none
FILES MODIFIED: scripts/lib/phase12_ops.py, scripts/lib/window_teardown.py,
scripts/lib/dashboard_capture.py, scripts/tests/test_window_teardown.py,
scripts/tests/test_dashboard_capture.py.
COMMANDS RUN: Scoped Python unittest discovery and `git diff --check`.
TEST RESULTS: `test_window_teardown.py` with pinned Terraform console, 48 passed.
`test_dashboard_capture.py` with offline Pillow 12.2.0, 30 passed.
`test_phase12_ops.py`, 45 passed.
VALIDATION RESULTS: No changes to the allowed stateful removals or IAM changes.
The plan diagnostic emits only sorted resource addresses and action names.
Matched-version admission failures require exact associated definition and history,
two empty EMR reads and a recovered signed pointer before retirement.
Evidence accepts semantic run JSON and refuses duplicate or extra fields.
Late read-only recovery detects live pointer drift while the apply cutoff holds.
Scoped `git diff --check` passed.
ASSUMPTIONS: The approved window uses the deployed pre-cluster guard and numeric
SSM pointer established by the Terraform release.
RISKS: Live AWS saved plan, action counts and retirement remain unverified.
MANUAL ACTION REQUIRED: Review and sign the actual AWS plan SHA-256 and upper cost
before any live run.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent R2 re-review and clean-checkout rehearsal.
