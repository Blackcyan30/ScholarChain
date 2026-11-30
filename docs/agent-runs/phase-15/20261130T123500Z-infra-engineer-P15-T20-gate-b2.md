# P15-T20 gate B'' re-plan at 6cc9fcf (infra-engineer)

Report: `20261130T123500Z-infra-engineer-P15-T20.md`.
Replaces the P15-T17 gate-b2 sheet; its plans and staging p14-stage-9 are spent.
Nothing here is approved, and nothing here has written to AWS.
`IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`.
Times are CST (UTC-6) on 2026-11-30 unless they end in `Z`.

## 1. Staging p14-stage-10 (dry run at 6cc9fcf, exit 0)

- Manifest `IN/hadoop-stage-manifest-6cc9fcf.json`, SHA-256
  `68a83a81778c9c89263ec02bd5756311aef56235231d91740bcfc1963c2e311d`; shasum agrees.
- Prefix `releases/6cc9fcffc7877470bdcf3d5173767db91bdbf3c7/jobs/`.
- All five checksums equal the 67ea8b9 manifest; sparkJar
  `eWEPwal6XF9sveTkUhFZGaH4zbtUmE7Ms9TERHJucrE=` equals the tfvars.

## 2. Plan B'' (cap 10500)

- Plan `IN/course-p15-6cc9fcf-b2.tfplan`, planSha256
  `12adb9e444330c7af04f2fdc865d8002533007dd197bffb80323de645cf8b0d9`; receipt and shasum
  agree; plan time 2026-11-30T12:34:44Z.
- Tfvars `IN/course-p15-6cc9fcf-b2.tfvars`, SHA-256
  `9e04b8121818c451fd5d8489db6b4bf8ed1ab18d7adeb3a89c52fc5eaf21ae98`.
  It is the signed 10500 file with only `revision` (and the header) changed.
- `Plan: 3 to add, 3 to change, 0 to destroy.`; `show -json` 3 creates, 3 updates,
  188 no-ops; no delete, no replace.

| Address | Action |
|---|---|
| `aws_neptune_cluster_parameter_group.graph[0]` | update in place: `neptune_query_timeout` 120000 to 30000, `pending-reboot` |
| `aws_iam_policy.data_emr` | update: Spark JAR key `releases/67ea8b9...` to `releases/6cc9fcf...` (one line) |
| `aws_iam_role_policy.pipeline_emr[0]` | update: the same one key |
| `aws_neptune_cluster.graph[0]` | create |
| `aws_neptune_cluster_instance.graph[0]` | create |
| `aws_iam_policy.data_graph_loader[0]` | create (it names the cluster, so it did not land) |

- Leftovers are no-ops: `neptune_bulk_read[0]` role and policy, subnet group, SSM
  `pipeline_window_version[0]`.
  They show as refresh drift only, as expected after `APPLY_UNKNOWN`.
- Stateful: Neptune cluster and instance created, nothing replaced.
  `deletion_protection` false (signed waiver), final snapshot on, backups 1 day,
  encrypted, parameter group `scholarchain-course-graph`.
- Receipt: `emrDataFence` true; workflow a no-op (starts stay off on `:6`).
- `pipeline_run_binding`: `maxVectorDocuments` 10500, revision 6cc9fcf.

## 3. Gate content (replaces the whole phase 15 file)

```text
# Phase 15 human gate

## B'' re-plan: Spark window, Neptune, admission p15-spark-100k-1, fenced at 6cc9fcf, staging p14-stage-10

The 67ea8b9 B'' apply failed on the Neptune parameter group (APPLY_UNKNOWN; its free
resources landed). 6cc9fcf applies neptune_query_timeout at reboot. Step B'' stages
p14-stage-10, then finishes the window with starts still off. Step C'' enables.

APPROVED-COMMIT: 6cc9fcffc7877470bdcf3d5173767db91bdbf3c7
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: 12adb9e444330c7af04f2fdc865d8002533007dd197bffb80323de645cf8b0d9
COST-ESTIMATE-USD: 0.55
BUDGET-REMAINING-USD: 24.28
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: 6cc9fcffc7877470bdcf3d5173767db91bdbf3c7
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: 68a83a81778c9c89263ec02bd5756311aef56235231d91740bcfc1963c2e311d
APPROVED-STAGING-ATTEMPT-ID: p14-stage-10
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 23.73
APPROVED-IMAGE-CONFIG-DIGEST: <DIGEST-6cc9fcf>
IMAGE-PUSH-COST-ESTIMATE-USD: 0.01
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
POST-APPLY-CHECK: aws neptune describe-db-clusters --db-cluster-identifier scholarchain-course-graph shows DBClusterParameterGroupStatus in-sync on every member
```

- `<DIGEST-6cc9fcf>` is `image.configDigest` in
  `REL/scripts/target/release/6cc9fcffc7877470bdcf3d5173767db91bdbf3c7/package.json`.
- `POST-APPLY-CHECK` is a human record line; no script reads it.
  deploy-engineer runs the read after the apply; anything other than `in-sync` (for
  example `pending-reboot`) is a stop before C''.

Cost and budget:
- The failed apply spent $0.00 on its own: two IAM updates, an IAM role and policy, a
  subnet group, a standard SSM parameter and a parameter group are all free.
  Staging p14-stage-9 spent its signed 0.01 (four PUTs); no image was pushed.
  The NAT kept running, which this estimate covers.
- 24.28 = 24.29 - 0.00 (failed B'') - 0.01 (p14-stage-9).
- 0.55: Neptune 1 NCU ($0.1608/h) from the apply (about 07:00) to the release apply,
  3.0 h worst = 0.48, plus NAT past the A'' estimate (to about 06:10) until the Spark
  start (about 07:30), 1.3 h x $0.05 = 0.07.
- Staging balance 23.73 = 24.28 - 0.55; after staging and the image push C'' starts
  from 23.71.

Order after the human commits the gate on main:
1. deploy-engineer stages p14-stage-10 with `--stage --upload`, manifest
   `IN/hadoop-stage-manifest-6cc9fcf.json`, the phase 15 gate and a new receipt.
2. deploy-engineer applies with `scripts/deploy.sh`, then runs the `POST-APPLY-CHECK` read.
3. The image push follows during B'' and the Spark run.

Stop if: the staging receipt is not `VERIFIED ... p14-stage-10 68a83a81...`, the apply is
not `3 added, 3 changed, 0 destroyed`, it shows a replace or delete, or the parameter group
status is not `in-sync`.

## 4. Window (unchanged values, checked against the new plan time)

- `launch_by` 2026-11-30T20:00:00Z (14:00) is in this plan; `runtime_stop_at`
  2026-11-30T21:30:00Z (15:30) comes with the release.
- `<B2-TIME>` is now 2026-11-30T12:34:44Z; `<B2-TIME> < L <= STOP` holds.
- C'' plan after 06:00 and before 14:00; release plan at or after 07:30 (or STOP = its plan
  time + 7 h 55 min if it is earlier) and before 14:00; ingestion launch by 10:40;
  retire plan after the last apply and started by 13:55.
- The slip is about 45 min against P15-T17: ingestion about 09:35 still ends about 13:05,
  inside STOP minus 50 min, and D and E then end about 14:20.
