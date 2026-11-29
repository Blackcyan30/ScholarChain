# Human cleanup dispatcher

The Python command takes `--account`, `--profile`, `--environment`, `--human-gate`,
`--confirm`, `--plan`, `--backend-config`, `--reviewed-deletions`, `--reviewed-before`,
`--archive` and `--receipt`.
Use `--environment course` and `--confirm cleanup:course:<account>`.
The receipt path must be new and have a `.json` extension.
Keep all inputs and outputs outside the checkout or in an ignored local directory.

## Human approval

The gate is read from the named phase's `human-gate.md` on `main`.
`APPROVED-ACCOUNT`, `APPROVED-REGION`, `APPROVED-ENVIRONMENT`, `APPROVED-COMMIT` and
`APPROVED-OPERATION` name the course account, `us-east-2`, `course`, checked-out commit
and `cleanup`.
`APPROVED-PLAN-SHA256`, `APPROVED-CLEANUP-BACKEND-SHA256`,
`APPROVED-CLEANUP-DELETE-LIST-SHA256`, `APPROVED-CLEANUP-BEFORE-SHA256` and
`APPROVED-CLEANUP-ARCHIVE-SHA256` bind the exact file bytes.
`COST-ESTIMATE-USD` must fit within `BUDGET-REMAINING-USD` and the course cap.
The embedded backend wins during Terraform saved plan application.
The dispatcher therefore checks the embedded S3 bucket, state key, optional KMS key,
account restriction, region, default workspace, encryption and lock settings before
connecting.

## Input documents

All three JSON documents use `schemaVersion` 1.

| Document | Required fields in addition to `schemaVersion` |
| --- | --- |
| Reviewed deletion list | `deletions`, an array of `address` and `physical_id` objects |
| Before inventory | `account`, `protected`, `resources` (same identity shape) |
| Archive acceptance | `target`, `bucket`, `keyArn`, `manifest`, `dashboards` |

`protected` holds `archive_bucket`, `archive_key_arn`, `backend_bucket`,
`backend_state_key` and nullable `backend_key_arn`.
`target` holds `account`, `commit`, `environment` and `region`.
`manifest` holds `key` and the full-object lowercase hex `sha256`.
Each dashboard has `name`, `definition` with a `.json` key and `screenshot` with a
`.png` key.
Both dashboard objects use the `manifest` object shape.
S3 returns the original object checksum and the reviewed KMS key for all accepted
objects.
The S3 backend config uses the course template with optional `kms_key_id`.

## Reconciliation

The local checks run before AWS connection.
The saved plan must contain only direct, reviewed deletions and unchanged resources.
The dispatcher checks the selected account, archived objects, the deployed run-start
fence, no running course EMR or Step Functions work and zero ECS activity.
It captures the independently observed Terraform state and checks that it equals the
reviewed inventory.
It verifies the state object and the protected KMS key identities separately.
After application it records the observed inventory and confirms each reviewed deletion
through its AWS API, including Neptune's available encrypted final snapshot.
An unknown apply outcome receives `APPLY_UNKNOWN` and requires human reconciliation.
Verified apply with unsuccessful reconciliation receives `APPLIED_UNVERIFIED`.
Success receives `VERIFIED` with `*.before.json` and `*.after.json` alongside the
operation receipt.

## Terraform preparation dependency

Use a separate signed preparation plan to disable new pipeline starts, deny historical
workflow starts and scale ECS to zero.
Keep DynamoDB, archive and state protections independent of the course cleanup flag.
Neptune retirement requires an explicitly approved deletion-protection change while
its backups and final snapshot settings remain enabled.
Prepare separate resource controls for retiring NAT and its private routes, Neptune
compute and storage, and final dashboards.
Retain the pipeline's access controls and observations required to prove it drained.
Validate a complete deletion-only retirement plan after the preparation plan and
archive acceptance.
