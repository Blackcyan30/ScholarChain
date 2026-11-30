# P15-T10 gate drafts: A'' to the S7 teardown (infra-engineer)

Report: `20261130T092519Z-infra-engineer-P15-T10.md`.
Checks: `20261130T092519Z-infra-engineer-P15-T10-checks.md`.
Nothing here is approved, and nothing here has written to AWS.
Every block goes in `docs/agent-runs/phase-15/human-gate.md` on main, one value per field.
A later block replaces a line in place.
`IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`.
`OUT` is `/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14`.
`<X>` is the release commit.
It is the P15-T10 vector-cap commit after review, or c631a0c if the cap is dropped.
Either way it must be on main before A'' (main is at 6b592f7 now, without c631a0c).
Budget lines are a worst-case chain from 23.55 (24.60 less C' 1.05), each the balance
before that block's cost.
The human may write the billed figure instead.

## Placeholder sources

| Placeholder | Source file and field |
|---|---|
| `<X>` | `git -C REL rev-parse HEAD` after REL is detached at the merged commit |
| `<A2-PLAN>` | `planSha256` in `IN/course-p15-<X>-a2.tfplan.receipt.json` |
| `<STAGE-SHA>` | the dry run's `staging manifest SHA-256` line, `IN/hadoop-stage-manifest-<X>.json` |
| `<CONFIG-DIGEST>` | `image.configDigest` in `REL/scripts/target/release/<X>/package.json` |
| `<B2-PLAN>`, `<C2-PLAN>`, `<REL-PLAN>`, `<EXT-PLAN>` | `planSha256` in each plan's `.receipt.json` |
| `<RETIRE-PLAN>` | `planSha256` in `IN/course-p15-<X>-retire.tfplan.receipt.json` |
| `<N>` | `workflow.versionArn` in `OUT/spark-<X>-c.json` (expected `:8`; live latest is `:5`) |
| `<C2-RECEIPT>` | `shasum -a 256 OUT/spark-<X>-c.json` |
| `<DEF-SHA>` | `workflow.definitionSha256` in `OUT/spark-<X>-c.json` |
| `<SPARK-MANIFEST>` | `shasum -a 256 docs/agent-runs/phase-15/approved/p15-spark-100k-1.json` on main |
| `<INGEST-MANIFEST>` | `shasum -a 256 docs/agent-runs/phase-15/approved/p15-ingest-100k-1.json` on main |
| `<L>` | `course_window_admission.launch_by` in the filled `IN/p15-draft-b2.tfvars` |
| `<B2-TIME>` | `plannedAt` time of the B'' plan, UTC, second precision (receipt or plan log) |
| `<STOP>` | `runtime_stop_at` in the filled release file (or the extension file) |
| `<TASKDEF>` | Terraform output `neptune_loader_launch.taskDefinitionArn` after the release |
| `<NEPTUNE-ID>` | Terraform output `neptune_cluster_resource_id` after B'' |
| `<SPARK-RUN>` | `sparkReadback.runId` in `OUT/spark-run-<X>.json` |
| `<ALB>` | `app/<name>/<16 hex>` of the release ALB (release receipt `origin` host, `elbv2 describe-load-balancers`) |
| `<WRITER>` | `aws sts get-caller-identity --query Arn` at signing time |
| `<CAPTURE>` | `approvalSha256` of `capture-dashboards.sh --approval-digest` |
| `<HASHES>` | `shasum -a 256 IN/dashboard-hashes.json` (`--hash-definitions`) |
| `<EXTRA>` | `shasum -a 256 IN/extra-evidence-p15.json` |
| `<DONE>` | the human's "recording done", UTC, already past |

## A'': starts off at `<X>`, staging and image (sign one block)

```text
APPROVED-COMMIT: <X>
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: <A2-PLAN>
COST-ESTIMATE-USD: 0.10
BUDGET-REMAINING-USD: 23.55
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: <X>
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: <STAGE-SHA>
APPROVED-STAGING-ATTEMPT-ID: p15-stage-1
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 23.55
APPROVED-IMAGE-CONFIG-DIGEST: <CONFIG-DIGEST>
IMAGE-PUSH-COST-ESTIMATE-USD: 0.01
```

- Cost 0.10: NAT, EIP and KMS from the Hadoop end to the Spark start, about 1.9 h at $0.05.
- The image lines sit here because the release plan needs `--image-digest` before its own
  signature; the push then runs during B'' and the Spark run (ECR is empty today).
- Stop if: the plan is not 2 updates (state machine disabled, `pipeline_emr[0]` deny), or
  shows any delete or replace.

## B'': Spark window, Neptune, admission, fenced

```text
APPROVED-PLAN-SHA256: <B2-PLAN>
COST-ESTIMATE-USD: 0.55
BUDGET-REMAINING-USD: 23.43
```

- Window and recording fields of this step: `launch_by` `<L>` = B'' plan time + 7 h 45 min
  (expected 12:30 CST, 18:30Z); the capture starts at `<B2-TIME>`.
- Cost 0.55: Neptune at 1 NCU ($0.1608/h, Price List) from create to the release, 3.3 h worst.
- Stop if: any delete or replace, a Neptune replace, a non-no-op archive key line, or the
  receipt is not `WORKFLOW_VERIFIED`.

## C'': starts on, then the integrated Spark run lines

```text
APPROVED-PLAN-SHA256: <C2-PLAN>
COST-ESTIMATE-USD: 1.05
BUDGET-REMAINING-USD: 22.88
APPROVED-RUN-ID: p15-spark-100k-1
APPROVED-AWS-ACCOUNT: 762197749394
APPROVED-AWS-PROFILE: scholarchain-project
APPROVED-STATE-MACHINE-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline
APPROVED-RUN-LIMIT-USD: 1.05
```

Added after the C'' apply:

```text
APPROVED-STATE-MACHINE-VERSION-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline:<N>
APPROVED-DEPLOYMENT-RECEIPT-SHA256: <C2-RECEIPT>
APPROVED-EXPERIMENT-MANIFEST-SHA256: <SPARK-MANIFEST>
```

- 1.05 checks out: EMR 2 x m6g.xlarge $0.386/h x 2.17 h = 0.84, EBS 0.05, NAT 0.11,
  other 0.03 = 1.03 worst; expected 0.44. Neptune during the run is in B''.
- `COST-ESTIMATE-USD <= APPROVED-RUN-LIMIT-USD <= BUDGET-REMAINING-USD` holds.

## Release (image lines carried from A'')

```text
APPROVED-PLAN-SHA256: <REL-PLAN>
COST-ESTIMATE-USD: 2.00
BUDGET-REMAINING-USD: 21.83
```

- Image: `APPROVED-IMAGE-CONFIG-DIGEST` and `IMAGE-PUSH-COST-ESTIMATE-USD` stay as signed at
  A''; `plan.sh --runtime-revision <X> --image-digest <imageDigest in OUT/image-<X>.json>`.
- `runtime_stop_at` `<STOP>` = release plan time + 7 h 55 min (expected 14:53 CST).
- Cost 2.00: the stack outside the 4 h ingestion limit, 3.7 h at $0.53/h worst (Neptune
  2.5 NCU $0.402, NAT and EIP $0.050, ALB $0.0405, three tasks $0.0296, worker $0.0099).

## Loader and window fields, plus the ingestion (one sitting after READY)

```text
APPROVED-WINDOW-ACCOUNT: 762197749394
APPROVED-WINDOW-PROFILE: scholarchain-project
APPROVED-WINDOW-RUN-ID: p15-spark-100k-1
APPROVED-WINDOW-LAUNCH-BY: <L>
APPROVED-WINDOW-BACKEND-SHA256: 6efcc2acb50c431de6159c26d08fecc7e8770d7212e9712fd953136e3385f25b
APPROVED-WINDOW-LOADER-SAMPLE: dblp-integrated-100k
APPROVED-WINDOW-LOADER-TASK-DEFINITION-ARN: <TASKDEF>
APPROVED-WINDOW-LOADER-CLUSTER-ARN: arn:aws:ecs:us-east-2:762197749394:cluster/scholarchain-course-runtime
APPROVED-WINDOW-LOADER-NEPTUNE-RESOURCE-ID: <NEPTUNE-ID>
APPROVED-WINDOW-LOADER-PUBLICATION-RUN-ID: <SPARK-RUN>
APPROVED-LOADER-MAX-ATTEMPTS: 4
LOADER-COST-ESTIMATE-USD: 0.02
APPROVED-EXPERIMENT-MANIFEST-SHA256: <INGEST-MANIFEST>
APPROVED-EXPERIMENT-COST-LIMIT-USD: 1.85
BUDGET-REMAINING-USD: 19.83
```

- The loader runs at least 3 minutes before `<L>`; the query smoke binds
  `APPROVED-PLAN-SHA256` = `<REL-PLAN>`, so it runs before any extension plan.
- 1.85 checks out: 4 h of the stack at $0.29/h (Neptune idle at 1 NCU) = 1.16, Titan
  6.6 to 11 M tokens x $0.00002/1K = 0.13 to 0.22, S3 Vectors 0.02; 1.31 to 1.40 expected.
  It covers an average stack rate up to $0.41/h; Neptune at 2.5 NCU for all 4 h is 2.36.

## Optional stop-only extension (before 09:10 and before `<L>`)

```text
APPROVED-PLAN-SHA256: <EXT-PLAN>
COST-ESTIMATE-USD: 1.15
BUDGET-REMAINING-USD: 17.96
```

- Same release file with only `runtime_stop_at` = extension plan time + 7 h 55 min (about
  16:55 CST); expected plan: the runtime stop schedules update, nothing else.
- Cost 1.15: 2.1 h more at $0.53/h worst.

## S7: window retirement and teardown (sign after "recording done")

The retire plan is made after the last apply and before `<L>` (`workflow.tf:629-634`).

```text
APPROVED-DASHBOARD-CAPTURE-SHA256: <CAPTURE>
APPROVED-WINDOW-WRITER-ARN: <WRITER>
APPROVED-WINDOW-RELEASE-LABEL: emr-spark-8.2.0
APPROVED-WINDOW-MACHINE-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline
APPROVED-WINDOW-MACHINE-VERSION-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline:<N>
APPROVED-WINDOW-DEFINITION-SHA256: <DEF-SHA>
APPROVED-WINDOW-PLAN-SHA256: <RETIRE-PLAN>
APPROVED-WINDOW-BACKEND-BUCKET: scholarchain-tfstate-762197749394-use2
APPROVED-WINDOW-BACKEND-STATE-KEY: scholarchain/course/terraform.tfstate
APPROVED-WINDOW-BACKEND-KMS-ARN: none
APPROVED-WINDOW-ARCHIVE-BUCKET: scholarchain-course-762197749394-us-east-2-report
APPROVED-WINDOW-ARCHIVE-PREFIX: windows
APPROVED-WINDOW-ARCHIVE-KMS-ARN: arn:aws:kms:us-east-2:762197749394:key/35048336-a90f-4ef0-beaf-0f1e492ae0f5
APPROVED-WINDOW-OUTCOMES: succeeded,failed,not-started
APPROVED-WINDOW-WATCH-SECONDS: 7200
APPROVED-WINDOW-CAPTURE-START: <B2-TIME>
APPROVED-WINDOW-CAPTURE-END: <STOP>
APPROVED-WINDOW-CAPTURE-ALB: <ALB>
APPROVED-WINDOW-COST-ESTIMATE-USD: 0.07
APPROVED-WINDOW-EXTRA-EVIDENCE-SHA256: <EXTRA>
APPROVED-WINDOW-DASHBOARD-HASHES-SHA256: <HASHES>
RECORDING-DONE-UTC: <DONE>
BUDGET-REMAINING-USD: 16.81
```

- The loader and window lines above stay; `_WINDOW_KEYS` (`window_teardown.py:1387`) reads
  them all.
- Capture rules: `<B2-TIME> < <L> <= <STOP>` and at most 24 h (`dashboard_capture.py:144-145`).
- `BACKEND-KMS-ARN` is `none`: the state bucket is SSE-S3 (`AES256`, read today).
- The watcher acts only after `<L>` + 30 s (`window_teardown.py:1159-1160`) and only after one
  past `RECORDING-DONE-UTC` (`window_teardown.py:1409-1422`).
- Expected deletions: NAT, EIP, Neptune cluster and writer, app egress routes, private HTTPS
  rules and the four runtime stop schedules (worker included); nothing else but capacity.
