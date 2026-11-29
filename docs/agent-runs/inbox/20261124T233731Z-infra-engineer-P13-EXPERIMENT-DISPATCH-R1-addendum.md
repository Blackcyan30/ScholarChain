HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P13-EXPERIMENT-DISPATCH R1
FILES CREATED: This addendum and its companion.
FILES MODIFIED: `scripts/lib/course_experiment.py`,
`scripts/tests/test_course_experiment.py`, and only three experiment gate helpers in
`scripts/lib/phase12_ops.py`.
COMMANDS RUN: Focused offline Python and provider-free renderer, Bash and Git.
TEST RESULTS: With the pinned `SC_TERRAFORM`,
`python3 -B -m unittest scripts.tests.test_course_experiment
scripts.tests.test_run_experiment scripts.tests.test_phase12_ops` passed 71 tests.
R1 regression probes failed before repair in eight cases and passed afterward.
VALIDATION RESULTS: Bash syntax, course help and scoped Git whitespace passed.
Local main movement cannot raise the signed cost limit.
Pinned Git blob verification rejects a byte change even when its digest was signed.
Actual Hadoop/Spark Terraform renders passed in ordinary and window modes.
Mutations bypassing input verification or EMR cleanup were rejected.
Existing and ambiguous runs retained actual execution times and no fresh success.
ASSUMPTIONS: Approval is an immutable local main snapshot, after the release commit.
Fresh-run proof requires Cloud timestamps inside the recorded host observation.
RISKS: No AWS calls, spend or measured results.
`phase12_ops.py` also holds separate parked window edits outside this scope.
MANUAL ACTION REQUIRED: Commit the exact approved stage descriptor and both approvals
on main after the executable release, before separately authorized execution.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent R1 review and orchestrator's hunk-scoped staging.
