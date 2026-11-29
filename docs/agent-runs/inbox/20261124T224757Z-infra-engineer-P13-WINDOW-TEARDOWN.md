HARNESS: codex
MODEL: gpt-6.2-sol, reasoning effort high
STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P13-WINDOW-TEARDOWN
FILES CREATED: scripts/teardown-window.sh, scripts/lib/window_teardown.py,
scripts/tests/test_window_teardown.py and the accompanying `-api.md` receipt guide.
FILES MODIFIED: scripts/plan.sh, scripts/deploy.sh.
COMMANDS RUN: Focused Python fixture suites, Bash syntax and help, scoped diff check.
TEST RESULTS: `unittest discover -s scripts/tests -p test_window_teardown.py`,
31 passed including success, failure and fenced absence.
`unittest discover -s scripts/tests -p test_course_cleanup_cli.py`, 20 passed.
Pinned Terraform provider-free window ASL render test, 1 passed.
VALIDATION RESULTS: The fixtures retire Neptune writer and cluster and verify the
encrypted final snapshot contract, with no other stateful replacements allowed.
Both CLI help paths, all three shell syntax checks and scoped `git diff --check` passed.
ASSUMPTIONS: The approved worker stays running in the same checkout until retirement.
The camera uses the preapproved definition hashes and an included capture window.
RISKS: Live saved-plan counts, IAM permissions, cloud readbacks and spend are pending.
The automatic plan retains dashboards, the archive and state, plus any deployed ALB.
This runner requires a published bounded workflow, including the no-launch case.
MANUAL ACTION REQUIRED: Review and sign the real plan SHA-256, scope and upper cost
in the phase human gate before the deploy-engineer arms the watcher.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent review, then clean-checkout automation rehearsal.
