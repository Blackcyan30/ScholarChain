# P14-T13 audit: server-side rules that plan cannot catch (S2 re-apply to S7)

Companion to `20261130T042001Z-infra-engineer-P14-T13.md`.
Each row gives the item, the documented rule, the rendered value and the verdict.
Read-only live checks used the MCP read-only role in us-east-2.

Doc keys:
- [SC] https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-create-security-configuration.html
- [ENC] https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-encryption-enable.html
- [MS] https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-managed-scaling.html
- [CL] https://docs.aws.amazon.com/emr/latest/APIReference/API_ComputeLimits.html
- [AT] https://docs.aws.amazon.com/emr/latest/APIReference/API_AutoTerminationPolicy.html
- [IG] https://docs.aws.amazon.com/emr/latest/APIReference/API_InstanceGroupConfig.html
- [HJ] https://docs.aws.amazon.com/emr/latest/APIReference/API_HadoopJarStepConfig.html
- [NS] https://docs.aws.amazon.com/neptune/latest/userguide/neptune-serverless-capacity-scaling.html

## 1. EMR security configuration (S2 re-apply), `emr.tf`

| Field | Rule | Value | Verdict |
|---|---|---|---|
| InstanceMetadataServiceConfiguration | [SC]: if present, both fields are required | was version only | FAIL, fixed |
| MinimumInstanceMetadataServiceVersion | [SC]: 1 or 2; IMDSv2 on EMR 6.2+ | 2 | PASS |
| HttpPutResponseHopLimit | [SC]: required, 1 to 64, default 1 | 1 (added) | PASS after fix |
| EnableInTransitEncryption, EnableAtRestEncryption | [SC]: booleans | true, true | PASS |
| CertificateProviderType | [SC]: EMR, PEM or Custom; [ENC]: EMR-managed needs 7.11.0+ | EMR; emr-7.14.0 and emr-spark-8.2.0 | PASS (8.x assumed later than 7.11) |
| S3Object, CertificateProviderClass | [SC]: PEM and Custom only | absent | PASS |
| SecretTags | [SC]: optional with EMR; caller needs secretsmanager:TagResource | 6 tags, valid chars | PASS (the writer is AccountFullAccessRole) |
| SAN versus VPC DNS | [SC]: always `*.region.compute.internal` | DHCP domain-name `us-east-2.compute.internal` | PASS |
| S3EncryptionConfiguration | [SC]: SSE-S3 needs no further values | SSE-S3 only | PASS |
| LocalDisk EncryptionKeyProviderType, AwsKmsKey | [SC]: AwsKms needs a full key ARN | Terraform key ARN | PASS |
| EnableEbsEncryption | [SC]: needs AwsKms; [ENC]: 5.24.0+, service role key grant | true; both EMR roles hold the key policy | PASS |
| Authentication, Authorization, Lake Formation | [SC]: Kerberos needs cluster Kerberos attributes | absent | PASS |

Test: `tests/emr_security_configuration.tftest.hcl` (red on the old JSON at line 55, green after).

## 2. CreateCluster (RunJobFlow) from the state machine (S3 and S5)

Rendered from the saved S2 plan `course-hadoop-034d2af.tfplan` (`terraform show -json`).

| Field | Rule | Value | Verdict |
|---|---|---|---|
| ReleaseLabel | must be listed | emr-7.14.0, emr-spark-8.2.0 listed | PASS |
| InstanceType | supported for the release | m5.xlarge, m6g.xlarge listed for both | PASS |
| InstanceGroups | [IG]: InstanceCount, Role, Type required | MASTER 1, CORE 1, ON_DEMAND | PASS |
| SpotTask InstanceCount 0 | [IG]: no stated minimum | burst only, not in S3 to S7 | NOT EXERCISED |
| ManagedScalingPolicy (burst) | [CL], [MS]: core and task only; min <= max | 1, 3, core 1, on-demand 1 | PASS (burst only) |
| AutoTerminationPolicy | [AT]: 60 to 604800 s | 300 | PASS |
| SecurityConfiguration | must exist by name | `scholarchain-course-bounded-v1`, created by the fix | PASS after fix |
| Ec2SubnetId, managed SGs, ServiceAccessSecurityGroup | private subnet needs the service-access SG; v2 policy needs the `for-use-with-amazon-emr-managed-policies` tag | app subnet; 3 SGs tagged | PASS |
| Step Args | [HJ]: each string at most 10280 | launcher script 4993 bytes | PASS |
| ActionOnFailure | concurrency 1 allows CONTINUE | CONTINUE | PASS |

## 3. Step Functions definition (S2 re-apply)

| Item | Rule | Verdict |
|---|---|---|
| UpdateStateMachine JSONata definition | checked by the service on update; never reached in S2 | UNVERIFIED |

`aws stepfunctions validate-state-machine-definition` (read-only) was denied to me, verbatim:
`Execution of this operation is denied by security policy.`

## 4. Neptune (S4), `data.tf`

| Field | Rule | Value | Verdict |
|---|---|---|---|
| serverless max_capacity | [NS]: 2.5 to 128 NCU, at least the minimum | was 2 | FAIL, fixed to 2.5 |
| serverless min_capacity | [NS]: at least 1.0 | 1 | PASS |
| engine_version, family | must exist | 1.4.7.1, neptune1.4 | PASS |
| db.serverless orderable | orderable for the version | yes | PASS |
| subnet group | 2 AZs | data subnets in 2a and 2b | PASS |
| final snapshot identifier | letter first, no `--`, no trailing hyphen | `scholarchain-course-graph-final-<12 hex>` | PASS |

Test: `tests/neptune_serverless_bounds.tftest.hcl` (red at lines 28 and 40, green after).
Cost: the ceiling moves from 2 to 2.5 NCU, about $0.08 an hour more at full load.

## 5. ECS and ALB (S6, S7)

| Item | Rule | Value | Verdict |
|---|---|---|---|
| Fargate task size | valid CPU and memory pair | 256 / 512, ARM64, platform 1.4.0 | PASS |
| Secrets valueFrom | full Secrets Manager ARN | regex-validated ARN | PASS |
| Deployment percents | max at least 100 | 100 / 0 | PASS |
| ALB subnets | at least 2 AZs | public 2a and 2b | PASS |
| HTTPS listener | ISSUED cert in region, valid policy | imported RSA-2048, ISSUED, expires 2026-12-29 | PASS |
| Target group | name 32 chars max; timeout below interval | `scholarchain-cours-evidence` (27); 5 below 15 | PASS |
| Listener rules | at most 5 values; unique priorities | 3 and 1 values; 100, 110 | PASS |
| Scheduled stop | `at(yyyy-mm-ddThh:mm:ss)` with a timezone | `at(...)`, UTC | PASS (must be in the future at apply) |

## 6. Not checked

- `AWSServiceRoleForEC2Spot` (burst only): `iam:GetRole` was AccessDenied for the read-only role.
- The EMR certificate secret: EMR creates it in Secrets Manager. Its deletion with the configuration is not documented.
