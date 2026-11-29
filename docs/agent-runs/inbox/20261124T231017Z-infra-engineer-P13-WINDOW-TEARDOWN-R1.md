HARNESS: codex
MODEL: gpt-6.2-sol, reasoning effort high
STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P13-WINDOW-TEARDOWN R1 and qualified-admission compatibility
FILES CREATED: scripts/lib/retirement_core.py, scripts/lib/retirement_io.py,
and the accompanying `-api.md` addendum.
FILES MODIFIED: scripts/lib/window_teardown.py, scripts/lib/phase12_ops.py,
scripts/lib/dashboard_capture.py, scripts/tests/test_window_teardown.py,
and scripts/tests/test_dashboard_capture.py.
COMMANDS RUN: Scoped unittest discovery, source-only dependency rehearsal, CLI help,
shell syntax and scoped `git diff --check`.
TEST RESULTS: `test_window_teardown.py` with pinned Terraform console, 42 passed.
`test_dashboard_capture.py` with offline Pillow 12.2.0, 27 passed.
`test_phase12_ops.py`, 45 passed.
Source-only window rehearsal, 41 passed and the optional Terraform test skipped.
VALIDATION RESULTS: Original stateful deletion scope retained.
Definitive rejection, signed camera provenance, late read-only recovery, quiet
Terraform output and actual READY deployment receipt verified in offline fixtures.
Both CLI paths, syntax and whitespace checks passed.
ASSUMPTIONS: The signed app release and watcher use the same published workflow,
unchanged numeric SSM pointer and reviewed dashboard definitions.
RISKS: Live AWS plan, deployment and readback remain unverified.
Signed experiment receipts await their live producer.
MANUAL ACTION REQUIRED: Sign the actual retirement saved-plan digest and cost before
arming the live watcher.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent review of the frozen files and rendered workflow compatibility.
