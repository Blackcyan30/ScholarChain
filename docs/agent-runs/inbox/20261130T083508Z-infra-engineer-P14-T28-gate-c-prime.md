# P14-T28 gate C' sheet: starts on at afba930 and the integrated 100k Hadoop run (infra-engineer)

Report: `20261130T083508Z-infra-engineer-P14-T28.md`.
Commit `afba930bf5d95a2edd28abf36cba074101afaa18` throughout; it is an ancestor of main.
Nothing here is approved, and nothing here has written to AWS.
`IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`.

## 1. Plan C'

- Plan: `IN/course-hadoop-afba930-c.tfplan`, planSha256
  `9fa24fa2fe64dca047ac5600954cb352033506e7f2ceeda17fee48034d294267`; the receipt and
  `shasum -a 256` agree.
- Tfvars: `IN/course-hadoop-afba930-c.tfvars`, SHA-256
  `e75606ed2745e8ffcda0e8bc1044f6e111ba71b8d3da4dc383e6df969618f143` (the receipt's
  variablesSha256).
  It is the B' file without `pipeline_accepts_new_runs = false`; every other value is unchanged.
- `Plan: 0 to add, 2 to change, 0 to destroy.`; `show -json`: 2 updates, 184 no-ops.

| Address | Action |
|---|---|
| `aws_iam_role_policy.pipeline_emr[0]` | update: drops only `DenyHistoricalWorkflowClusterStarts` |
| `aws_sfn_state_machine.bounded` | update: `StartAt` `PipelineDisabled` to `ValidateRequest`, publish; output version changes from `:4` |

- Receipt: `pipelineVersioned` with definitionSha256
  `dbfd22a6e5b9925426a5aa77dfb79ec07ea828d2379aee1c93b8800f2f0b71cf`, no `emrDataFence`,
  `high_cost` and `stateful` empty, IAM lists `pipeline_emr[0]` only.
- Stateful replacements: none. Deletes: none.
- The definition, checked in `show -json`: input head `IfMatch` `"f391471a...5b15b8"`;
  size check `ContentLength = 71036857 and <= 104857600`, `FULL_OBJECT`, ChecksumSHA256
  `VpbaqLCin7aH7J+e6Nfyk//a7Wx9fLJ9hUwTO7Lhs0s=` (equal to the fetch result);
  2 x `m6g.xlarge` On-Demand (Primary 1, Core 1); `IdleTimeout` 300; execution timeout
  7200 s; the cluster tags include `for-use-with-amazon-emr-managed-policies`; the launcher
  passes the 100k key, sha `5696daa8...e1b34b`, bound 104857600 and floor 100000.

### EMR data grants converged (stands in for the parked readback)

- `aws_iam_policy.data_emr`: no-op after refresh, and absent from `resource_drift`.
  So the live default policy version equals the B' configuration (100k input key, afba930
  release keys).
- `aws_iam_role.emr_service[0]` and `aws_iam_role.emr_ec2[0]`: no-op.
- `resource_drift` lists only `aws_iam_role.pipeline`, attribute `inline_policy`.
  Its live `run-and-terminate-course-emr` document equals the B' applied
  `pipeline_emr[0]` document exactly, and `deliver-pipeline-logs` is unchanged.
  That is the role's mirrored view of B''s own apply, not an outside change.

## 2. The integrated Hadoop run

- Run ID: `p15-hadoop-100k-1` (proposed; it matches `[a-z0-9][a-z0-9-]{0,47}`). The
  experiment manifest's `runId` must be the same string.
- Prices, read-only from the Price List API: m6g.xlarge us-east-2 EC2 $0.154/h plus EMR
  $0.039/h, so $0.193/h a node and $0.386/h for the pair.
- Worst case $1.05:
  - EMR: 2 nodes x 2.17 h (the 7200 s window plus termination) = $0.84.
  - EBS: $0.05.
  - NAT and IPv4: 2.5 h from the C' apply to the run's end, $0.13.
  - KMS, secret, logs and requests: $0.03.
- Expected about $0.40:
  - Cluster about 0.75 h (start, J01 to J09 on 71 MB with one reducer, publish,
    terminate): $0.29.
  - EBS: $0.02. NAT: about 1.25 h, $0.06. Other: $0.02.
- Run limit: `APPROVED-RUN-LIMIT-USD: 1.05`.
  The experiment manifest's `maxCostUsd` for this stage must be at least 1.05.
- As with C and S3, the C' plan carries the run's cost (`COST-ESTIMATE-USD` 1.05, the
  plan's `--cost-usd`), because the run check needs
  `COST-ESTIMATE-USD <= APPROVED-RUN-LIMIT-USD <= BUDGET-REMAINING-USD`.
- Budget: 24.60 now; 23.55 after the worst case.

## 3. Gate content, signed with C' (replaces the whole phase 14 file)

```text
# Phase 14 human gate

## S2 step C' of three: pipeline starts on at afba930, then the integrated 100k Hadoop run

A' and B' landed: the EMR trust is the documented scope, the 100,000-work binding of
p15-fetch-100k-1 and the afba930 grants are live under the fence (version :4), and staging
p14-stage-7 is VERIFIED. Step C' enables and publishes the pipeline. The run lines below
wait for their two receipt lines.

APPROVED-COMMIT: afba930bf5d95a2edd28abf36cba074101afaa18
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: 9fa24fa2fe64dca047ac5600954cb352033506e7f2ceeda17fee48034d294267
COST-ESTIMATE-USD: 1.05
BUDGET-REMAINING-USD: 24.60
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: afba930bf5d95a2edd28abf36cba074101afaa18
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: abc8e15b4ada44ae4a0e67ddfcc43a8dd80b5a1e216af02211ec9447f89077ce
APPROVED-STAGING-ATTEMPT-ID: p14-stage-7
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.60
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
APPROVED-RUN-ID: p15-hadoop-100k-1
APPROVED-AWS-ACCOUNT: 762197749394
APPROVED-AWS-PROFILE: scholarchain-project
APPROVED-STATE-MACHINE-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline
APPROVED-RUN-LIMIT-USD: 1.05
```

The staging lines are p14-stage-7, carried unchanged from the B' gate (that attempt is
consumed and VERIFIED).

## 4. Lines added only after the C' apply (append to the same file)

```text
APPROVED-STATE-MACHINE-VERSION-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline:<N>
APPROVED-DEPLOYMENT-RECEIPT-SHA256: <shasum -a 256 of the C' deploy receipt>
```

- `<N>` is expected to be 5. Sign the `workflow.versionArn` the C' receipt shows, and only
  if its status is `WORKFLOW_VERIFIED`.
- Also after the apply, experiment-engineer writes the integrated Hadoop experiment
  manifest: runId `p15-hadoop-100k-1`, the C' plan SHA above, the deploy receipt SHA,
  dataset `inputSha256` `5696daa8...e1b34b`, snapshot `2026-11-01`, and `maxCostUsd` at least
  1.05.
  It is committed on main under `docs/agent-runs/phase-15/approved/p15-hadoop-100k-1.json`,
  and its SHA-256 goes in the phase 15 gate as `APPROVED-EXPERIMENT-MANIFEST-SHA256`.
- afba930 is on main, so `course_experiment.py:164-166` passes.
