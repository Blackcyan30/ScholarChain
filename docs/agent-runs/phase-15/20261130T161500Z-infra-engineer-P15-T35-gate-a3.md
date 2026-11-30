# P15-T35 gate A at X = 76b58b1 (infra-engineer)

Report: `20261130T161500Z-infra-engineer-P15-T35.md`.
Nothing here is approved, and nothing here has written to AWS.
`IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`.

## 1. Plan A (starts off at X, revision kept at 6cc9fcf)

- Plan `IN/course-p15-76b58b1-a3.tfplan`, planSha256
  `20b99a86b1ccf07222eebd07bcf6ed2531c391c6e3f5150b4820a7efbf41340c`; receipt and shasum agree;
  plan time 2026-11-30T16:12:11Z.
- Tfvars `IN/p15-draft-a3.tfvars`, SHA-256
  `50d5aaeb9d28a2841bb27711839e6a17efef5edfcba9fe6c74633061d3528fea`: the applied C'' file plus
  `pipeline_accepts_new_runs = false`, nothing else.
- `Plan: 0 to add, 3 to change, 0 to destroy.`; `show -json` 3 updates, 191 no-ops; no replace,
  no delete; `stateful` and `high_cost` are empty.

| Address | Action |
|---|---|
| `aws_sfn_state_machine.bounded` | update: `StartAt` `PipelineDisabled` (only state), `TimeoutSeconds` 9600 (the X profile), publish a new version after `:7` |
| `aws_iam_role_policy.pipeline_emr[0]` | update: the four window statements give way to `DenyHistoricalWorkflowClusterStarts` |
| `aws_ssm_parameter.pipeline_window_version[0]` | update: points at the new disabled version |

- Receipt: no `emrDataFence` (`data_emr` is a no-op, revision still 6cc9fcf) and no
  `pipelineVersioned`.
- Drift (refresh only): `aws_iam_role.pipeline` (as at A'') and `aws_security_group.emr_service`.
  The latter is EMR's own managed rules; its plan action is no-op.

## 2. Gate content (replaces the whole phase 15 file)

```text
# Phase 15 human gate

## A at X: starts off at 76b58b1, staging p14-stage-11

p15-spark-100k-1 FAILED on the 4200 s Spark step. X adds the integrated Spark sizing and
window. Step A disables starts with the revision still 6cc9fcf (no fence); staging
p14-stage-11 writes the X release objects; B moves the revision to X under the fence with
a new admission; C enables starts.

APPROVED-COMMIT: 76b58b1b28c023c5977c839fc46875507b5d1e41
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: 20b99a86b1ccf07222eebd07bcf6ed2531c391c6e3f5150b4820a7efbf41340c
COST-ESTIMATE-USD: 0.00
BUDGET-REMAINING-USD: 22.66
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: 76b58b1b28c023c5977c839fc46875507b5d1e41
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: 844ff3e0a741d8c5017fdddca360c9b150a0975e136aeb84a58cbe2f33d0e89a
APPROVED-STAGING-ATTEMPT-ID: p14-stage-11
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 22.66
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
```

- Cost 0.00: the three updates are free.
  Neptune at 1 NCU plus NAT keep running at about $0.21 an hour whatever A does; that sits in
  the B and C estimates.
- Budget 22.66 is the conservative chain: 23.71 (C'') - 1.05 (the signed C'' run limit).
  p15-spark-100k-1 was estimated at about $0.50, so the billed figure is likely near 23.2.
  The human may write the billed figure.
- The image lines are dropped: nothing at X needs an image (report).
- Staging p14-stage-11 dry run: exit 0.
  Prefix `releases/76b58b1b28c023c5977c839fc46875507b5d1e41/jobs/`.
  The new sparkJar checksum is `ke8YzKHwlS2AYi3eYMppeKF+h9r72hAD8PHzWBsUWSE=`, which goes into the B tfvars.
  The other checksums equal 6cc9fcf's.

## 3. Staging p14-stage-11 (deploy-engineer, after the gate is on main; parallel with the A apply)

```text
cd /Users/talha/dev/ScholarChain-release
source toolchain/env.sh
PATH="/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH" bash scripts/run-bounded-pipeline.sh --stage --upload --environment course --account 762197749394 --profile scholarchain-project --manifest /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/hadoop-stage-manifest-76b58b1.json --human-gate docs/agent-runs/phase-15/human-gate.md --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-stage-76b58b1.json
```

Stop if: the A apply is not `0 added, 3 changed, 0 destroyed`, the live workflow does not
read `PipelineDisabled`, or the staging receipt is not `VERIFIED ... p14-stage-11 844ff3e0...`.
