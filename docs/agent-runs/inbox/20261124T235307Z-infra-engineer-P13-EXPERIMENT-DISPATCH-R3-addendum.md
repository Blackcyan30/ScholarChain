HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P13-EXPERIMENT-DISPATCH R3
FILES CREATED: This addendum.
FILES MODIFIED: `scripts/lib/course_experiment.py` and
`scripts/tests/test_course_experiment.py`.
COMMANDS RUN: Focused offline Python with the pinned Terraform fixture renderer,
Bash syntax and Git whitespace.
TEST RESULTS: With the pinned `SC_TERRAFORM`,
`python3 -B -m unittest scripts.tests.test_course_experiment
scripts.tests.test_run_experiment scripts.tests.test_phase12_ops` passed 74 tests.
The pre-fix validator accepted the WAITING choice mutation in all four variants.
The repaired validator rejects the choice and error-catcher mutations for both
Hadoop and Spark, with and without the version window.
All four unmodified workflow definitions pass.
VALIDATION RESULTS: Bash syntax and scoped Git whitespace passed.
Only the required CreateCluster state binding can assign the protected cluster ID.
The validator includes state, Choice, and Catch assignment sites.
[AWS workflow variables][assign].
ASSUMPTIONS: The rendered workflow is the scope of this offline proof.
RISKS: No AWS account calls, spend, provider initialization, or live trial.
The shared `phase12_ops.py` file was untouched in R3.
MANUAL ACTION REQUIRED: Separate signed approval before live execution.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Fresh narrow independent review.

[assign]:
https://docs.aws.amazon.com/step-functions/latest/dg/workflow-variables.html
