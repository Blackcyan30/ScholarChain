# P14-T10 evidence: the S2 enable plan fails at 4341029 (infra-engineer, 2026-11-30)

Report: `20261130T031229Z-infra-engineer-P14-T10.md`.
Nothing here has written to AWS; no S2 sheet is written, because there is no plan to sign.

## 1. Command (in REL at 4341029, clean before and after)

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/plan.sh --environment course --account 762197749394 \
  --profile scholarchain-project --operation foundation \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-4341029.tfvars \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-4341029.tfplan \
  --cost-usd 0.70
```

## 2. Verbatim error (ANSI colour removed), exit 1

```text
Plan: 27 to add, 1 to change, 0 to destroy.
...
Error: invalid Step Functions State Machine definition: ERROR (DUPLICATE_STATE_NAME): Duplicate State name: HeadAsset
ERROR (DUPLICATE_STATE_NAME): Duplicate State name: InvalidAsset
ERROR (DUPLICATE_STATE_NAME): Duplicate State name: VerifiedAsset
ERROR (DUPLICATE_STATE_NAME): Duplicate State name: VerifyAsset
ERROR (DUPLICATE_STATE_NAME): Duplicate State name: HeadAsset
ERROR (DUPLICATE_STATE_NAME): Duplicate State name: InvalidAsset
ERROR (DUPLICATE_STATE_NAME): Duplicate State name: VerifiedAsset
ERROR (DUPLICATE_STATE_NAME): Duplicate State name: VerifyAsset

  with aws_sfn_state_machine.bounded,
  on workflow.tf line 591, in resource "aws_sfn_state_machine" "bounded":
 591: resource "aws_sfn_state_machine" "bounded" {

==> plan failed: terraform failed with exit 1
```

## 3. Cause (read from REL source at 4341029)

- `workflow.tf:397-431`: `CheckReleaseArtifacts` is a `Parallel` state with one branch per
  entry of `local.pipeline_verified_assets` (`workflow.tf:128-138`).
- Every branch reuses the names `HeadAsset`, `VerifyAsset`, `VerifiedAsset` and
  `InvalidAsset`.
- Step Functions requires state names unique across the whole state machine, branches
  included; the AWS provider validates the definition at plan time.
- Hadoop mode has 3 assets (jar, publisher, ops): 2 duplicates per name, the 8 errors above.
- Spark mode has 2 assets (jar, publication marker): the S4 enable plan fails the same way.
- The Terraform tests use no live validation, so this first showed against the real API.
- Fix shape (infra-engineer source change, not made here): index the branch names, for
  example `for i, asset in local.pipeline_verified_assets` with `HeadAsset${i}` and the
  same suffix on the three other names and their `StartAt` and `Next`, plus a
  `tftest.hcl` assertion that all state names in the rendered definition are unique.
- `plan.sh` and `phase12_ops.py` read none of these names (only `StartAt` of the machine,
  `ValidateRequest`), so the scripts need no change.

## 4. Planned addresses before the error (not signable)

The state machine update is missing from this list because its planning failed.

| Address | Action |
|---|---|
| `aws_eip.nat[0]` | create |
| `aws_emr_security_configuration.bounded[0]` | create |
| `aws_iam_instance_profile.emr_ec2[0]` | create |
| `aws_iam_policy.data_emr` | update in place |
| `aws_iam_role.emr_ec2[0]` | create |
| `aws_iam_role.emr_service[0]` | create |
| `aws_iam_role_policy.emr_ec2_pass[0]` | create |
| `aws_iam_role_policy.emr_storage_key["ec2"]` | create |
| `aws_iam_role_policy.emr_storage_key["service"]` | create |
| `aws_iam_role_policy.pipeline_emr[0]` | create |
| `aws_iam_role_policy_attachment.emr_ec2[0]` | create |
| `aws_iam_role_policy_attachment.emr_service[0]` | create |
| `aws_internet_gateway.public[0]` | create |
| `aws_kms_alias.emr_ebs[0]` | create |
| `aws_kms_key.emr_ebs[0]` | create |
| `aws_nat_gateway.private_egress[0]` | create |
| `aws_route.app_egress["us-east-2a"]` | create |
| `aws_route.app_egress["us-east-2b"]` | create |
| `aws_route.public_ipv4[0]` | create |
| `aws_route_table.public[0]` | create |
| `aws_route_table_association.public["us-east-2a"]` | create |
| `aws_route_table_association.public["us-east-2b"]` | create |
| `aws_subnet.public["us-east-2a"]` | create |
| `aws_subnet.public["us-east-2b"]` | create |
| `aws_vpc_security_group_egress_rule.private_https["emr_core"]` | create |
| `aws_vpc_security_group_egress_rule.private_https["emr_primary"]` | create |
| `aws_vpc_security_group_egress_rule.private_https["runtime"]` | create |
| `aws_vpc_security_group_egress_rule.private_https["worker"]` | create |

- That is 27 creates and 1 update, no delete or replace; the only KMS lines are the
  `emr_ebs[0]` key and alias creates, as the T4 S2 stop rule expects.
- No archive key, Neptune, load balancer or ECS service line.
- Expected once fixed: the same list plus `aws_sfn_state_machine.bounded` update in place
  (`PipelineDisabled` to `ValidateRequest`, `publish = true`).

## 5. S2 inputs and their sources (all read-only)

| Input | Value | Source |
|---|---|---|
| account | `762197749394` | `aws sts get-caller-identity` |
| `revision` | `43410296af...6f4f` | REL `git rev-parse HEAD`; must equal it (`pipeline_binding`) |
| `source_etag` | `eda27bc693bebab95b75006371457fb0` | `OUT/stage-4341029.json`, `s3api head-object` |
| `source_sha256` | `60070d17...a30f` | manifest object `sample` |
| jar, publisher, ops checksums | as in T4 tfvars | `s3api head-object --checksum-mode ENABLED` |
| operator role ARN | `...role/managed/AccountFullAccessRole` | `iam get-role` |
| `runtime_api_secret_arn` | `...api-config-8Z2h5N` | `secretsmanager describe-secret` (ARN only) |
| live state machine | `ACTIVE`, `StartAt` `PipelineDisabled`, no versions | `stepfunctions` describe, list versions |
| KMS aliases | only `alias/scholarchain-course-evidence-archive` | `kms list-aliases` |

## 6. Files left behind

- `IN/course-hadoop-4341029.tfvars`, SHA-256
  `5e771f62886a6f63158abfe06a42511e137c0d6626a4c3e03c2d287eac6e4aed`: the T4 file with only
  `revision` and comments moved; reusable as is only if the fix lands at 4341029, which it
  cannot (a fix is a new commit, so `revision` moves again).
- `IN/course-hadoop-4341029.tfplan`, SHA-256
  `3f7bd793f9a741e710b87dc4149ccd37d24418dda0c5bd3eaca0dcaba0d32acf`: an errored plan that
  Terraform wrote; it has no receipt, `deploy.sh` cannot accept it, and it must never be
  signed.
  Left in place as evidence; `plan.sh` refuses to reuse the path.
