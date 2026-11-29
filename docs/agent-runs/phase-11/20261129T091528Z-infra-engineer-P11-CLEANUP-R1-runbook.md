# Cleanup runbook text for documentation-engineer (docs/runbook.md)

Companion of the P11-CLEANUP-R1 report.
The same text is in `cleanup.sh --help`.
Run cleanup only from your own terminal.
The dispatcher refuses inside an agent session before it contacts AWS.

## Step 1: get a delete-only plan

`scripts/plan.sh` has no cleanup operation, so it refuses cleanup plans.
Produce the plan by hand with a raw `terraform plan -out` against the course
environment with the reviewed backend config and these variables:
`course_cleanup_enabled=true`, plus `course_unlock_neptune_deletion=true` after the
separate Neptune preparation apply.
The plan may only delete: NAT and its EIP and routes, egress rules, ECS services and
task definitions, scaling targets and schedules, the ALB parts, the Neptune parts and
the dashboards.
The dispatcher rejects anything else (storage, keys, state, roles).

## Step 2: read-only inventory

```text
scripts/cleanup.sh --inventory --out <empty dir outside the repo> \
  --account <acct> --profile <profile> --environment course \
  --confirm cleanup:course:<acct> --plan <cleanup.tfplan> \
  --backend-config <backend.hcl> --archive <archive-acceptance.json>
```

It writes `before-inventory.json` and a draft `reviewed-deletions.json`.
It prints the five SHA-256 values as `==>` lines.
It never applies or deletes.
Review both files, then copy the five values into the gate.

## Step 3: the gate

`--confirm` is exactly `cleanup:course:<12-digit account>`.
`docs/agent-runs/phase-NN/human-gate.md` on `main` holds one `NAME: value` line per
field.

| Field | Value |
| --- | --- |
| APPROVED-ACCOUNT | the course account |
| APPROVED-REGION | us-east-2 |
| APPROVED-ENVIRONMENT | course |
| APPROVED-COMMIT | the clean checked-out HEAD |
| APPROVED-OPERATION | cleanup |
| APPROVED-PLAN-SHA256 | sha256 of the `.tfplan` |
| APPROVED-CLEANUP-BACKEND-SHA256 | sha256 of the backend config |
| APPROVED-CLEANUP-DELETE-LIST-SHA256 | sha256 of `reviewed-deletions.json` |
| APPROVED-CLEANUP-BEFORE-SHA256 | sha256 of `before-inventory.json` |
| APPROVED-CLEANUP-ARCHIVE-SHA256 | sha256 of the archive acceptance file |
| COST-ESTIMATE-USD | must not exceed BUDGET-REMAINING-USD |
| BUDGET-REMAINING-USD | what is left of the $25 cap |

## Step 4: apply

Run `scripts/cleanup.sh` with the apply options (see `--help`).
The receipt and all inputs must be outside the repository, and the tree must be clean.
Terraform gets 3600 s by default (`--apply-deadline-seconds`, 600 to 14400).
At the deadline it is sent SIGINT and given 900 s to release the state lock.
It is never killed.
If it does not stop, the dispatcher names its process ID and leaves it running.

## Reading the result

A run that stops with `inventory drift` applied nothing.
`<receipt>.before.json` holds the inventory it observed.
Compare it with the reviewed one, then regenerate the drafts and the gate.
