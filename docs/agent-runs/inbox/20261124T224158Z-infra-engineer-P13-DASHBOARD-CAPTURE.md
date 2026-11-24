HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P13-DASHBOARD-CAPTURE
FILES CREATED: scripts/capture-dashboards.sh, scripts/lib/dashboard_capture.py,
scripts/tests/test_dashboard_capture.py
FILES MODIFIED: none
COMMANDS RUN: Offline pinned uv unittest, archive unittest, shell syntax check.
TEST RESULTS: `python3 -B -m unittest scripts.tests.test_dashboard_capture` under
offline uv with Pillow 12.2.0 passed 13/13, including the shell entry point and
three JSON/PNG pairs with verified archive checksums.
`python3 -B -m unittest scripts.tests.test_release_tools -k archive` passed 6/6.
`python3 -B -m unittest discover -s scripts/tests -p test_dashboard_capture.py`
passed via the pinned uv test environment.
VALIDATION RESULTS: No stateful replacements or IAM changes from this script task.
`find scripts -name '*.sh' -print0 | xargs -0 -n 1 bash -n` passed 14 scripts.
Existing definitions use 71 metric rows across 14 widgets.
The capture enforces 3 dashboards, 50 rows each and one AWS attempt per checkout/run.
ASSUMPTIONS: The watcher supplies its terminal EMR proof when using that selector.
The screenshot composes CloudWatch widget images in JSON grid order.
RISKS: AWS rendering and metric availability remain unverified.
The broader check rehearsal also has two packaging fixture failures reported to the
orchestrator.
MANUAL ACTION REQUIRED: Sign the checkout-bound `APPROVED-DASHBOARD-CAPTURE-SHA256`
with a $0.003 widget-image ceiling before the live export.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent review, then clean checkout rehearsal and approval before use.
