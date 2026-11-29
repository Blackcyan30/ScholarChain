HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: BLOCKED-ON
OWNER: infra-engineer
WORK ORDER: P12-RUNTIME-DASHBOARDS-R2
FILES CREATED: none
FILES MODIFIED: infra/terraform/environments/course/data_access.tf, workflow.tf,
workflow_access.tf; scripts/tests/test_bounded_workflow_render.py,
scripts/tests/test_runtime_dashboards.py
COMMANDS RUN: Provider-free Terraform renderer, temporary JSONata 2.0.6, scoped
Terraform formatting and Git whitespace checks.
TEST RESULTS: `python3 -B -m unittest scripts.tests.test_bounded_workflow_render
scripts.tests.test_runtime_dashboards` with pinned Terraform and JSONata: 23 passed,
one opt-in Spark replay skipped.
Latest runtime renderer: 11 passed, including explicit cross-run denial fixtures.
VALIDATION RESULTS: Scoped `terraform fmt -check` and `git diff --check` passed.
No provider plan or account calls ran.
Both Neptune principals list only approved CSV prefixes.
The RDS role reads the CSVs and the verifier also reads indexed proofs.
Policies and the standard SSM version pointer render unchanged at retirement.
Eight JSONata cases distinguish direct numeric launches, base, alias and old versions.
ASSUMPTIONS: Terraform retains the active window publication views and its admission
configuration through automatic retirement.
RISKS: The separate watcher verifies terminal admission failures before teardown.
Provider plan counts and AWS SDK behavior remain unverified on the account.
MANUAL ACTION REQUIRED: Include the nonsecret pointer in any later reviewed general
cleanup plan that removes the window configuration.
BLOCKED-ON OWNER: orchestrator
BLOCKED-ON EVIDENCE: Prior provider validation denial remains recorded verbatim in
`20261124T223116Z-infra-engineer-P12-RUNTIME-DASHBOARDS.md`.
NEXT GATE: Independent R2 review and the orchestrator's coordinated repository check.
