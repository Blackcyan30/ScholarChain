# Cleanup runbook text for documentation-engineer (docs/runbook.md)

Companion of the P11-CLEANUP-R2 report.
It replaces the R1 companion text for step 1 and the first lines of step 2.
Steps 3 and 4 and "Reading the result" of the R1 companion stay as written.
Run cleanup only from your own terminal.
The dispatcher refuses inside an agent session before it contacts AWS.

## Step 1: save the delete-only plan

Use the same reviewed tfvars file and backend config the deploy used.
The tfvars file must set `owner` and `expiration_date`.

```text
scripts/plan.sh --cleanup --environment course --profile <profile> --account <acct> \
  --plan <new file outside the repo>.tfplan --backend-config <backend.hcl> \
  --var-file <reviewed course.tfvars> --archive <archive-acceptance.json> \
  --cost-usd <estimate> [--retire-nat] [--retire-neptune] [--delete-dashboards]
```

What it does:

- Passes the reviewed tfvars file, `aws_account_id` and `environment`.
- Adds a generated `<plan>.overrides.tfvars` that sets `course_cleanup_enabled = true`
  and `pipeline_accepts_new_runs = false`.
- Adds `course_retire_nat` for `--retire-nat`, `course_unlock_neptune_deletion` and
  `course_retire_neptune` for `--retire-neptune`, and `delete_course_dashboards` for
  `--delete-dashboards`.
- Leaves out the runtime image variables, so the ECS services, task definitions,
  scaling, ALB parts are planned for deletion.
- Prints the full Terraform plan, then `==> cleanup plan add=N change=N destroy=N`
  and one `==> delete <address> <id>` line per deletion.
- Writes `<plan>.receipt.json` and prints `APPROVED-PLAN-SHA256`,
  `APPROVED-CLEANUP-BACKEND-SHA256`, `APPROVED-CLEANUP-ARCHIVE-SHA256` and
  `COST-ESTIMATE-USD` as `==>` lines.

It refuses, and removes the saved plan and the overrides file, when:

- any change is not a plain delete (update, create or replace),
- any deletion is outside the cleanup allowlist,
- anything touches the evidence archive bucket, its KMS key or the state backend,
- Neptune deletion protection or its final snapshot is not set as required.

It never applies.
Booleans go in the generated file, not in `-var`, because a saved plan records a
`-var` value as the string `"true"` and the dispatcher would read cleanup as disabled.

With Neptune configured, first apply the separate preparation plan that sets
`course_cleanup_enabled`, `course_unlock_neptune_deletion` and
`pipeline_accepts_new_runs=false`, then use `--retire-neptune`.
Retire NAT only when `enable_private_egress` is true in the tfvars file.

## Step 2: read-only inventory

```text
scripts/cleanup.sh --inventory --out <empty dir outside the repo> \
  --account <acct> --profile <profile> --environment course \
  --confirm cleanup:course:<acct> --plan <cleanup.tfplan> \
  --backend-config <backend.hcl> --archive <archive-acceptance.json>
```

`--plan` must end in `.tfplan`.
It writes `before-inventory.json` and a draft `reviewed-deletions.json`.
It prints the five SHA-256 values as `==>` lines.
It never applies or deletes.
Review both files, then copy the five values into the gate.
