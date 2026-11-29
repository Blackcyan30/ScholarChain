HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P13-EXPERIMENT-DISPATCH
FILES CREATED: `scripts/lib/course_experiment.py`,
`scripts/tests/test_course_experiment.py`, and this report's `-api.md` companion.
FILES MODIFIED: `scripts/run-experiment.sh`
COMMANDS RUN: Focused offline Python tests, Bash syntax and help, Git whitespace,
and a provider-free Terraform console rendering probe for the actual workflow.
TEST RESULTS: `python3 -B -m unittest scripts.tests.test_course_experiment
scripts.tests.test_run_experiment scripts.tests.test_phase12_ops` ran 66 tests, all passed.
`bash -n scripts/run-experiment.sh` and `bash scripts/run-experiment.sh --course --help`
passed.
VALIDATION RESULTS: No stateful changes, Terraform plans, or IAM changes.
`git diff --check` passed for the owned paths.
The existing provider-free workflow renderer passed the adapter's fixed-capacity test
for all four Hadoop/Spark and ordinary/window combinations.
ASSUMPTIONS: Approval authorizes one exact stage and its unique run ID.
Hadoop uses the tracked sample; Spark uses the deployed pinned J09 inventory.
RISKS: No AWS calls or spend.
The 100,000-work producer, burst scaling and measured results remain unproved.
The separate window selector currently expects a deployed smoke receipt.
MANUAL ACTION REQUIRED: Sign the exact Stage SHA-256 in the Phase 15 human gate
and independently sign the pipeline run, plan, deployment and spend before live use.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent review, shared repository check and clean release rehearsal.
