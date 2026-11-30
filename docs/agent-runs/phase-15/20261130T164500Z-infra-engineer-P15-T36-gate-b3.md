# P15-T36 gate B at X = 76b58b1 (infra-engineer)

Report: `20261130T163000Z-infra-engineer-P15-T36.md` and its addenda (this file carries the plan results).
Nothing here is approved; nothing here has written to AWS.
`IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`.

## 1. Plan B (revision to X under the EMR data fence, admission p15-spark-100k-2, starts off)

- Plan `IN/course-p15-76b58b1-b3.tfplan`, planSha256
  `4bde2b112939971ef8eb1f0d4bd44ba0309467f2a0acc16b2a0bd848a48a7d3c`; receipt and shasum agree;
  plan time 2026-11-30T16:20:06Z.
- Tfvars `IN/p15-draft-b3.tfvars`, SHA-256
  `d02d59aa381700773b6a4f91e4ba57121e116645af7a1acd4fbe557d48c2443d` (receipt `variablesSha256`).
- `Plan: 0 to add, 3 to change, 0 to destroy.`; `show -json` 3 updates, 191 no-ops; no replace,
  no delete. Receipt: `emrDataFence` true, no `pipelineVersioned`. The workflow is a no-op and stays `:8`.

| Address | Action |
|---|---|
| `aws_neptune_cluster.graph[0]` (stateful, listed first) | update in place, one attribute: `final_snapshot_identifier` `...-graph-final-66ff70e64156` to `...-graph-final-3f7f389ad406` |
| `aws_iam_policy.data_emr` | update: the Spark JAR key moves from `releases/6cc9fcf...` to `releases/76b58b1...` |
| `aws_iam_role_policy.pipeline_emr[0]` | update: the same JAR key; the window tag conditions move from `p15-spark-100k-1` to `p15-spark-100k-2` |

- The Neptune line is by design: the final snapshot name hashes the admission run ID
  (`data.tf:35-37`). Final snapshot stays on, deletion protection stays as waived, and
  nothing else on the cluster changes. The argument is used only at delete, so I expect no
  ModifyDBCluster call; the reviewer may confirm.
- Drift: `aws_iam_role.pipeline` only, as before.

## 2. Gate content (the whole phase 15 file; the B values replace the A plan lines in place)

```text
# Phase 15 human gate

## A at X: starts off at 76b58b1, staging p14-stage-11

p15-spark-100k-1 FAILED on the 4200 s Spark step. X adds the integrated Spark sizing and
window. Step A disables starts with the revision still 6cc9fcf (no fence); staging
p14-stage-11 writes the X release objects; B moves the revision to X under the fence with
a new admission; C enables starts.

A landed: "Apply complete! Resources: 0 added, 3 changed, 0 destroyed.", PipelineDisabled
live on :8, staging p14-stage-11 VERIFIED 844ff3e0.

## B at X: revision 76b58b1 under the EMR data fence, admission p15-spark-100k-2, starts off

B moves the EMR grants to the X release objects and admits the one new Spark run
p15-spark-100k-2 before launch_by 2026-11-30T20:00:00Z. Starts stay off; C enables them.

APPROVED-COMMIT: 76b58b1b28c023c5977c839fc46875507b5d1e41
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: 4bde2b112939971ef8eb1f0d4bd44ba0309467f2a0acc16b2a0bd848a48a7d3c
COST-ESTIMATE-USD: 0.45
BUDGET-REMAINING-USD: 22.65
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

- Every field appears once. The three plan lines changed to B; the staging lines stay as
  signed (p14-stage-11 is consumed and only staging reads them).
- Cost 0.45: the three updates are free. Neptune at 1 NCU ($0.1608/h) runs from the B apply
  to the release, 2.5 h worst = 0.40, plus NAT past A until the Spark start, about 0.03.
  The Spark run's own NAT is in C.
- Budget 22.65 = 22.66 (signed A) - 0.00 (A) - 0.01 (p14-stage-11, the receipt's 0.01 estimate).
  After B, C starts from 22.20.
- Window values agreed for the later files (not in B; B carries no runtime): runtime_stop_at
  2026-11-30T22:00:00Z in the release at Y; ingestion workflowSeconds 6600; latest ingestion
  launch 13:20 CST. launch_by 20:00Z is in this plan.

Stop if: the apply is not `0 added, 3 changed, 0 destroyed`, shows any replace or delete, the
Neptune change is not only `final_snapshot_identifier`, or the fence observation fails.

## 3. C at X (next)

C tfvars = `IN/p15-draft-b3.tfvars` with `pipeline_accepts_new_runs = false` removed.
Expected: 0 to add, 3 to change (workflow enabled and published `:9`, pipeline_emr window
statements, SSM pointer), `pipelineVersioned` in the receipt. Run lines: `APPROVED-RUN-ID`
p15-spark-100k-2 and `APPROVED-RUN-LIMIT-USD` 1.40 (the 9600 s window).
