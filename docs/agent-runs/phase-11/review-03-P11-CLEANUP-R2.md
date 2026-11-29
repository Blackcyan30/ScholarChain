HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier)

**F2 (plan half): CLOSED.** No regressions found.
- **Same inputs:** `plan.sh --cleanup` passes the reviewed `--var-file` and `aws_account_id`/`environment`, and runs `init` with the same `--backend-config`. The check that tfvars sets `owner` and `expiration_date` runs before any Terraform call.
- **Output:** the full plan is printed (`live_output`), then `add/change/destroy` and one line per deletion.
- **Refusals:** any non-delete action, `aws_s3_bucket`/`aws_kms_`/`aws_dynamodb_`/`aws_ecr_`/`aws_s3vectors_` types, or a deletion whose `before` names the archive, key or backend is refused. A refused plan is removed, and the plan also passes `core.planned_deletions` (allowlist, Neptune snapshot).
- **Gate hash:** `APPROVED-PLAN-SHA256` is taken from the final file.
- **The `-var=x=true` note:** correct. Terraform stores a `-var` value for a plain-typed variable as the raw string, while tfvars parses as HCL. The overrides file is not a gate field, and does not need to be. A saved plan carries its variable values and apply takes no var files, so `APPROVED-PLAN-SHA256` covers it, and the dispatcher re-reads `course_cleanup_enabled is True` from the plan. Its hash is also in the sidecar receipt.
- **`cleanup.sh`:** the change is comments only (three lines, not one) and harmless.

**Probes, all held:**
- a symlinked or in-repo `--plan`;
- tfvars that override account or environment (`-var` wins);
- a commented-out `owner`;
- replace in both orders;
- a moved no-op, and the Neptune lock;
- tfvars that preset retirements;
- `plan.sh` argument order.

**Deferred, NEW:**
1. MINOR: if `terraform plan` or `show` fails, or an action is unknown (`["forget"]` raises KeyError in `_counts`), the plan and overrides stay on disk. A rerun on the same path then says "expected a new .tfplan". It fails closed.
2. MINOR: there is no script for the Neptune preparation plan the runbook needs. Neptune is opt-in (`enable_neptune` defaults to false).
3. MINOR: receipt `retirements` leaves out retirements set in the tfvars itself.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P11-CLEANUP-R2 re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git diff/status, unittest, bash -n plan.sh
TEST RESULTS: `SC_TERRAFORM=... SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests` - Ran 348 tests, OK (skipped=3); `bash -n scripts/plan.sh` - pass
VALIDATION RESULTS: APPROVE
ASSUMPTIONS: none
RISKS: Not reviewed: a real Terraform plan against course state, the window_teardown files.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: orchestrator commit; deferred items to infra-engineer
