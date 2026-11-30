# P14-T12 S2 plan detail at 034d2af (infra-engineer, 2026-11-30)

Report: `20261130T035200Z-infra-engineer-P14-T12.md`; sheet: `...-P14-T12-s2-sheet.md`.
Plan `IN/course-hadoop-034d2af.tfplan`, planSha256
`7ca0cece845e92b032d6757beae7fee99f3edb317ada2513c5b4cc95ab9bec5f` (receipt and shasum).
`terraform show -json`: 27 create, 2 update, 152 no-op; no delete, no replace.

## 1. Every address with its action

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
| `aws_sfn_state_machine.bounded` | update in place |
| `aws_subnet.public["us-east-2a"]` | create |
| `aws_subnet.public["us-east-2b"]` | create |
| `aws_vpc_security_group_egress_rule.private_https["emr_core"]` | create |
| `aws_vpc_security_group_egress_rule.private_https["emr_primary"]` | create |
| `aws_vpc_security_group_egress_rule.private_https["runtime"]` | create |
| `aws_vpc_security_group_egress_rule.private_https["worker"]` | create |

This is the T10 list plus the state machine update, as T10 predicted.

## 2. The two in-place updates

`aws_sfn_state_machine.bounded` (the expected change):
- Changed attributes: `definition`, `publish` (false to true), and the computed
  `revision_id` and `state_machine_version_arn`.
- Name, type (`STANDARD`), role ARN, logging, tracing and encryption are unchanged.
- `StartAt` moves from `PipelineDisabled` (1 state) to `ValidateRequest` (33 states, all
  33 names unique); the asset checks are `HeadAsset0..2`, `VerifyAsset0..2`,
  `VerifiedAsset0..2`, `InvalidAsset0..2` (the T11 fix).
- The definition names 034d2af 5 times and 4341029 never.
- The provider validated it at plan time; the T10 `DUPLICATE_STATE_NAME` error is gone.

`aws_iam_policy.data_emr` (also in T10; a narrowing):
- The idle policy grants broad `releases/*/jobs/*` reads, `pipeline-work/*/hadoop/*` and
  `spark/*` writes and `s3:DeleteObject`.
- The Hadoop-mode policy pins reads to the sample key and the three 034d2af job objects,
  limits writes to the named Hadoop run objects with `s3:if-none-match` `*`, drops
  `s3:DeleteObject` and the Spark prefixes, and lists only `pipeline-work/*/hadoop/`.
- No statement is kept as is; every new statement is narrower than the one it replaces.

## 3. S2 stop checks

- Delete or replace: none (plan.sh would refuse an `aws_kms_key` delete or replace).
- KMS: exactly two creates, `aws_kms_key.emr_ebs[0]` (7-day window, rotation on, single
  Region) and `aws_kms_alias.emr_ebs[0]` (`alias/scholarchain-course-emr-ebs`);
  `aws_kms_key.evidence_archive` and its alias no-op; no `aws_kms_grant.emr_spot[0]`.
- No `aws_neptune_`, `aws_lb`, `aws_ecs_service` line; all seven `aws_s3_bucket.lake` no-op.
- `aws_sfn_state_machine.bounded`: update in place only.
- `plan.sh` summary: stateful `aws_kms_key.emr_ebs[0]` (create), high cost
  `aws_nat_gateway.private_egress[0]` and `aws_emr_security_configuration.bounded[0]`
  (create), 10 IAM lines (9 create, 1 update), `pipelineVersioned` definition SHA-256
  `c7d206e0d6f0fc1804a85c3688f5447068887d336aa2979e9e66a03237dd14b9`.
- Planned `pipeline_run_binding`: mode `hadoop-j09`, revision 034d2af, `executionSeconds`
  3420, sample source SHA-256.

## 4. Cost, $0.70 (unchanged from T3 and T4)

- EMR 2 x m5.xlarge, $0.192 EC2 plus $0.048 EMR an hour each, up to 0.95 h: $0.46.
- NAT gateway $0.045 an hour and its public IPv4 $0.005 an hour, 1.5 h: $0.08.
- EMR EBS key, $1.00 a month prorated, about two days: $0.07.
- EBS, Step Functions transitions and logs: under $0.01.
- Sum about $0.62; $0.70 keeps a margin. Staging is separate, $0.01.
- NAT and the EMR EBS key keep billing after S3 until S4 or NAT-off (about $0.06 an hour).
