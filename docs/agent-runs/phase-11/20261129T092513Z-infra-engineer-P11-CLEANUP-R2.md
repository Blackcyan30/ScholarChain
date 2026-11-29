HARNESS: claude-code
MODEL: claude-sonnet-5-5 (standard tier, per the work order)

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P11-CLEANUP-R2, F2 plan half (target/reviews/review-P11-CLEANUP-R1.md) plus the `--inventory` suffix minor
FILES CREATED: scripts/lib/course_cleanup_plan.py, scripts/tests/test_course_cleanup_plan.py, docs/agent-runs/inbox/20261129T092513Z-infra-engineer-P11-CLEANUP-R2-runbook.md
FILES MODIFIED: scripts/plan.sh (`--cleanup` routes to the new module, like `--window-retirement`), scripts/lib/course_cleanup_cli.py (`.tfplan` suffix check in `--inventory`, help and docstring), scripts/cleanup.sh (comment), scripts/tests/test_course_cleanup_cli.py (2 tests)
COMMANDS RUN: unittest (below), `bash -n scripts/plan.sh`, one scratch `terraform plan`/`show -json` on a provider-free config (no AWS). No cleanup run.
TEST RESULTS:
- SC_TERRAFORM=... SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests - Ran 348, OK (skipped=3)
- test_course_cleanup_plan (10 tests, fake terraform, provider-free) and 2 new CLI tests were written first and failed before the code - now pass
- bash -n scripts/plan.sh - pass
- bash -n scripts/cleanup.sh - NOT RUN: guard-dangerous denied it verbatim "running scripts/cleanup.sh (human only)". The edit is a comment line only.
VALIDATION RESULTS: no Terraform or stateful change. `plan.sh --cleanup` saves the plan outside the repo, prints the plan, add/change/destroy and each deletion, and prints the plan, backend, archive SHA-256 and cost for the gate. It refuses and removes the plan on a non-delete change, an allowlist miss, or a touch of the archive bucket, its KMS key or the state backend. Every refusal is tested.
ASSUMPTIONS: Real finding: terraform records `-var=x=true` as the string "true" in the saved plan, which the dispatcher would read as cleanup disabled (checked with terraform 1.17.2). So booleans go in a generated `<plan>.overrides.tfvars` that comes after the reviewed tfvars and wins. The runtime image variables are left out, which plans the ECS and ALB deletions.
RISKS: Not run against real AWS or the real course config, so whether the live plan is delete-only depends on the tfvars matching state. It then fails closed. No offline `terraform test` was run for the new variable combination. Terraform changes none, and the runbook text still needs to move into docs/runbook.md.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer re-review of F2 and the new plan module
