# P14-T4 runbook corrections for G10 (infra-engineer, 2026-11-29)

Report: `20261129T202719Z-infra-engineer-P14-T4.md`.
This amends `20261129T200347Z-infra-engineer-P14-T3-runbook.md` (left unchanged).
Only the lines below change; every other line of that runbook stands.
`<NEW>` is the commit the orchestrator makes for P14-T4; it replaces `2c310d6...` everywhere.
Nothing here is approved, and nothing here has written to AWS.

## Section 0, G10: fixed (option 2) at `<NEW>`

- `infra/terraform/environments/course/evidence_archive_key.tf` adds, in the foundation and
  with no count, `aws_kms_key.evidence_archive`, `aws_kms_alias.evidence_archive`
  (`alias/scholarchain-course-evidence-archive`) and the output `evidence_archive_key_arn`.
- Symmetric, single-Region, rotation on (365 days), 30-day deletion window,
  `prevent_destroy`.
- Key policy, two statements:
  - `AccountKeyAdministration`: the account root, exact administration actions only (no use,
    no `CreateGrant`, no `DisableKey`, no `ScheduleKeyDeletion`).
  - `ArchiveOperatorUseThroughS3`: `kms:GenerateDataKey` and `kms:Decrypt` only for
    `aws:PrincipalArn` `arn:aws:iam::762197749394:role/managed/AccountFullAccessRole`,
    only via `s3.us-east-2.amazonaws.com`, and only for objects under
    `arn:aws:s3:::scholarchain-course-762197749394-us-east-2-report/windows/*`.
- No Terraform role reads or writes `report/windows/`, so the operator role is the only user.
- New required input `evidence_archive_operator_role_arn`, now set in
  `IN/course-foundation.tfvars` (SHA-256 `f5390a55...84ec`) and `IN/course-hadoop.tfvars`
  (SHA-256 `5ba35352...3bf4`).
  Every later tfvars file (S4, S6, S7, cleanup) inherits the line from these.
- The watcher, readback and cleanup code are unchanged.
- Before S1: rerun the staging dry run at `<NEW>` and use its new manifest SHA-256.

## Before S1: foundation plan

- `--cost-usd 0.15` instead of `0.05` (foundation 0.05 plus the archive key to Dec 2, 0.10).

## S1

- `COST-ESTIMATE-USD: 0.15`.
- Cost: $0.17 (foundation and retention $0.05, archive key to Dec 2 $0.10, staging $0.01,
  push and ECR $0.01).
- Stop rule, replacing the KMS clause: the foundation plan has exactly two KMS lines, both
  create: `aws_kms_key.evidence_archive` and `aws_kms_alias.evidence_archive`.
  Stop on any other `aws_kms_` line, and in particular on `aws_kms_key.emr_ebs[0]` or
  `aws_kms_alias.emr_ebs[0]`: the EMR EBS key belongs to the S2 enable plan.
  Stop if the planned key policy names any principal ARN other than the account root, or
  any `aws:PrincipalArn` other than the `managed/AccountFullAccessRole` ARN above.
- After the apply, read the ARN read-only:
  `aws kms describe-key --key-id alias/scholarchain-course-evidence-archive --region us-east-2 --profile scholarchain-project --query KeyMetadata.Arn --output text`.
  It has the form `arn:aws:kms:us-east-2:762197749394:key/<uuid>`; the watcher itself
  checks that the key is `Enabled`.

## S2

- Stop rule, added: the enable plan has exactly two new KMS lines, both create:
  `aws_kms_key.emr_ebs[0]` and `aws_kms_alias.emr_ebs[0]`
  (`aws_kms_grant.emr_spot[0]` appears only in burst Spark mode, never in S2).
  Any line for `aws_kms_key.evidence_archive` or `aws_kms_alias.evidence_archive` other
  than no-op is a stop (`plan.sh` already refuses a replace or delete of an `aws_kms_key`).
- `BUDGET-REMAINING-USD: 24.83` (each later budget line drops by a further $0.10).

## S4 to S7

- Any non-no-op line for the archive key or alias in the S4, S6 or S7 retirement plan is a
  stop.
- S7: `APPROVED-WINDOW-ARCHIVE-KMS-ARN: <the describe-key Arn read after S1>`.
- S7: `BUDGET-REMAINING-USD: 22.35`.

## After S7 and cleanup

- The cleanup plan refuses any change to the archive key or alias (every `aws_kms_` address
  except the EMR EBS key, and any change naming the signed archive key ARN), so it stays.
- `--retire-emr-ebs-key` still retires only the EMR EBS key and its alias.
- The archive key keeps billing $1.00 per month while the archive is kept for grading.
  Retiring it later needs a reviewed infra change first: the key policy grants no
  `ScheduleKeyDeletion` and the resource is `prevent_destroy`.

## Timing and price

- Archive key: $1.00 per key-month prorated hourly, about $0.033 per day; from S1 tonight
  to Dec 2 23:59 UTC about 3.1 days, $0.10.
- First rotation is a year out, so no rotation charge; KMS requests (about 50 for the
  window) stay inside the 20,000 per month free tier.
- Totals: S1 0.17, S2 and S3 0.70, S4 and S5 0.86, S6 0.92, S7 0.08; 2.73 worst case,
  about 1.80 expected, then $1.00 per month while the archive key is kept.
