# P15-T37 gate C at X = 76b58b1, DRAFT before the plan (infra-engineer)

This is a draft: `<C3-PLAN>` is filled after "B applied" in the final gate file, which replaces this one.
Nothing here is approved; nothing here has written to AWS.
`IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`; `OUT` is
`/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14`.

## 1. C tfvars

`IN/p15-draft-c3.tfvars`, SHA-256 `9e0b781be48e8ba193f61f6b6a02f43a8ad6cf9fd2587c68f20fcbd3b9745cb0`:
the B file with `pipeline_accepts_new_runs = false` removed; nothing else changes.
Expected: 0 to add, 3 to change: workflow enabled and published (`:9` expected), `pipeline_emr[0]`
window statements for p15-spark-100k-2, and the SSM window pointer. `pipelineVersioned` should
appear in the receipt, with no fence.

## 2. Gate content (the whole phase 15 file)

Sign with the C plan:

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

## C at X: starts on, then the integrated Spark run p15-spark-100k-2

C enables starts for the one admitted run, which must start before 14:00 CST.

APPROVED-COMMIT: 76b58b1b28c023c5977c839fc46875507b5d1e41
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: <C3-PLAN>
COST-ESTIMATE-USD: 1.40
BUDGET-REMAINING-USD: 22.20
APPROVED-RUN-ID: p15-spark-100k-2
APPROVED-AWS-ACCOUNT: 762197749394
APPROVED-AWS-PROFILE: scholarchain-project
APPROVED-STATE-MACHINE-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline
APPROVED-RUN-LIMIT-USD: 1.40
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

Appended after the C apply, before the run (one line each), as at 8198005:

```text
APPROVED-STATE-MACHINE-VERSION-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline:<N>
APPROVED-DEPLOYMENT-RECEIPT-SHA256: <shasum -a 256 OUT/hadoop-76b58b1-c3.json>
APPROVED-EXPERIMENT-MANIFEST-SHA256: <shasum -a 256 docs/agent-runs/phase-15/approved/p15-spark-100k-2.json on main>
```

- Field check against the C'' gate at 8198005: every field it carried is here, except the two
  image lines. Those are read only by `image_push.py:128-134`; no image is needed at X, and Y
  signs its own. The run fields match `phase12_ops.py:314-327` (`approved_run`), and the
  manifest line is `course_experiment.py:30`.
- `COST-ESTIMATE-USD <= APPROVED-RUN-LIMIT-USD <= BUDGET-REMAINING-USD` holds (1.40, 1.40, 22.20)
  (`phase12_ops.py:333`).
- Cost 1.40: EMR pair $0.386/h for the 9600 s window plus termination, 2.83 h = 1.09; EBS 0.07;
  NAT and EIP 0.15; other 0.03 = 1.34 worst.
- Budget 22.20 = 22.65 (B) - 0.45 (B).
- `<N>` is `workflow.versionArn` in the C deploy receipt; expect `:9` (A published `:8`).

## 3. p15-spark-100k-2.json (experiment-engineer, after the C apply)

Copy p15-spark-100k-1.json (8198005) and change these fields:

| Field | Value |
|---|---|
| `runId` | `p15-spark-100k-2` |
| `commit` | `76b58b1b28c023c5977c839fc46875507b5d1e41` |
| `planSha256` | `<C3-PLAN>` (`planSha256` in `IN/course-p15-76b58b1-c3.tfplan.receipt.json`) |
| `deploymentReceiptSha256` | `shasum -a 256 OUT/hadoop-76b58b1-c3.json` (the C deploy receipt; its name is deploy-engineer's choice) |
| `limits.workflowSeconds` | at least 9600 and at most 10800: the definition `TimeoutSeconds` 9600 must fit (`course_experiment.py:412-414`); 9600 |
| `limits.pollSeconds` | from workflowSeconds to workflowSeconds + 480 (`:136-139`); 10080 |
| `limits.maxCostUsd` | at least the run limit, `"1.40"` (`:564-565`) |

Unchanged: `experimentId` integrated, `mode` spark-j09, `account`, `profile`, `region`,
`environment`, `stateMachineArn`, `limits.instanceType` m6g.xlarge, and
`dataset` (`snapshot` 2026-11-01, `inputSha256` `56e3168e...742e59`, the input inventory).
The launcher takes `--plan IN/course-p15-76b58b1-c3.tfplan --deployment-receipt
OUT/hadoop-76b58b1-c3.json --run-gate docs/agent-runs/phase-15/human-gate.md`.
