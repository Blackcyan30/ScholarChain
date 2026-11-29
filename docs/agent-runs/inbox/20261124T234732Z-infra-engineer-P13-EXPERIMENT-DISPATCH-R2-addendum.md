HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P13-EXPERIMENT-DISPATCH R2
FILES CREATED: This addendum and its companion.
FILES MODIFIED: `scripts/lib/course_experiment.py`,
`scripts/tests/test_course_experiment.py`, and only the existing `pipeline` helper
in `scripts/lib/phase12_ops.py` for this round.
COMMANDS RUN: Focused offline Python, provider-free renderer, Bash and Git.
TEST RESULTS: With the pinned `SC_TERRAFORM`,
`python3 -B -m unittest scripts.tests.test_course_experiment
scripts.tests.test_run_experiment scripts.tests.test_phase12_ops` passed 74 tests.
The old adapter failed the trace and wrong-cluster regression probes.
VALIDATION RESULTS: Bash syntax and scoped Git whitespace passed.
Actual Hadoop/Spark ordinary and window renders passed.
Mutations with a spoofed cluster ID, unconditional version guard, or wrong pointer
were rejected.
Isolated launchers receiving the same simulated idempotent response yielded only one
fresh success.
The lower-level call kept the canonical input and submitted tracing separately.
ASSUMPTIONS: Exact observed trace and fresh times support launch attribution.
RISKS: No AWS calls, spend, or live trace observations.
If the deployed workflow does not return a reliable trace match, evidence remains
unattributed.
No X-Ray configuration changed.
The shared file still holds separate parked window edits.
MANUAL ACTION REQUIRED: Separate signed approval before any live stage.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent R2 review and hunk-scoped staging by the orchestrator.
