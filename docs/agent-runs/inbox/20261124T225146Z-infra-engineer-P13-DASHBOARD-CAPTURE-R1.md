HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P13-DASHBOARD-CAPTURE-R1
FILES CREATED: none
FILES MODIFIED: scripts/lib/dashboard_capture.py, scripts/tests/test_dashboard_capture.py
COMMANDS RUN: Pinned uv unittest, archive unittest, Bash syntax and CLI help.
TEST RESULTS: `python3 -B -m unittest scripts.tests.test_dashboard_capture` under
offline uv with Pillow 12.2.0 passed 23/23.
`python3 -B -m unittest scripts.tests.test_release_tools -k archive` passed 6/6.
`python3 -B -m unittest discover -s scripts/tests -p test_dashboard_capture.py`
passed via the pinned uv fallback.
VALIDATION RESULTS: `bash -n scripts/capture-dashboards.sh` passed.
The signed request binds all three canonical definition hashes and the numeric
workflow version, window and launch cutoff.
Provider fixtures reject foreign dashboards, foreign or missing run proof, execution
and cluster timestamps outside the window, and serialized widgets over 100 KB.
No Terraform or IAM changes in this repair.
ASSUMPTIONS: The watcher passes the three reviewed body hashes, workflow version,
and launch cutoff when computing and using the approval digest.
RISKS: Live API behavior and clean checkout rehearsal remain to be verified.
MANUAL ACTION REQUIRED: Sign the updated capture digest with a $0.003 image ceiling
before any live export.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent re-review and watcher integration.
