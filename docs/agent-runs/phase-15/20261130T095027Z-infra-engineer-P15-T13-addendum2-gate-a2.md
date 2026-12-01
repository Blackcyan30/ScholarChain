# P15-T13 gate A'' at 33b5690 (infra-engineer)

Report: `20261130T095027Z-infra-engineer-P15-T13-addendum2.md`.
Replaces `20261130T094513Z-infra-engineer-P15-T13-addendum-gate-a2.md` (plan SHA now filled).
Nothing here is approved, and nothing here has written to AWS.
`IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`.

## 1. Plan A''

- Plan: `IN/course-p15-33b5690-a2b.tfplan`, planSha256
  `a371527f251d622c4fcaffa7ad50446a81bb8aa3d6e2e664f1cffcfad1399b41`; the receipt and
  `shasum -a 256` agree.
- `IN/course-p15-33b5690-a2.tfplan` (no receipt) is from a failed run that hit a DNS
  error. Do not use it.
- Tfvars: `IN/course-p15-33b5690-a2.tfvars`, SHA-256
  `e23bea01453060c123f203d7116abe31511603c29b566d6d1978f25b587f3617` (the receipt's
  variablesSha256). It is the C' tfvars plus `pipeline_accepts_new_runs = false`.
  The fetch field is kept.
- `Plan: 0 to add, 2 to change, 0 to destroy.`; `show -json`: 2 updates, 184 no-ops.

| Address | Action |
|---|---|
| `aws_iam_role_policy.pipeline_emr[0]` | update: adds `DenyHistoricalWorkflowClusterStarts` |
| `aws_sfn_state_machine.bounded` | update: `StartAt` `PipelineDisabled`, publish (a new version after `:5`) |

- Stateful replacements: none. Deletes: none. `high_cost` and `stateful` are empty.
  IAM lists only `pipeline_emr[0]`.
  The receipt has no `emrDataFence` and no `pipelineVersioned`.
- `resource_drift`: `aws_iam_role.pipeline` only, which is C''s own mirrored inline policy.
- Revision stays afba930, so `aws_iam_policy.data_emr` is a no-op.

## 2. Staging p14-stage-8 at 33b5690

- Manifest: `IN/hadoop-stage-manifest-33b5690.json`, SHA-256
  `0f6a1fa3a101e0d8403fb090b6b4544fad421eb5a371c7c59edfe62a8feba4cd`; dry run exit 0.
- Release prefix `releases/33b56904.../jobs/`.
  The JAR, publisher and ops checksums equal the tfvars values.

## 3. Gate block (sign once, in `docs/agent-runs/phase-15/human-gate.md` on main)

```text
APPROVED-COMMIT: 33b56904a8a1714313be823e8514d05d7f8a4e57
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: a371527f251d622c4fcaffa7ad50446a81bb8aa3d6e2e664f1cffcfad1399b41
COST-ESTIMATE-USD: 0.10
BUDGET-REMAINING-USD: 24.40
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: 33b56904a8a1714313be823e8514d05d7f8a4e57
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: 0f6a1fa3a101e0d8403fb090b6b4544fad421eb5a371c7c59edfe62a8feba4cd
APPROVED-STAGING-ATTEMPT-ID: p14-stage-8
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.30
```

- Cost 0.10: NAT, EIP and KMS from the A'' apply to the Spark start, about 1.9 h at
  $0.05 an hour (P15-T10). The two updates are free.
- Budget 24.40 is the conservative figure: 24.60 less about 0.20 for p15-hadoop-100k-2.
  The staging budget is that less 0.10, as in the signed B' block.
- No image lines: the image is built later, at the release commit.
- Stop if the apply shows anything other than these 2 updates.
