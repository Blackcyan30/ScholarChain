# P14-T3 final Phase 14 runbook, release commit 2c310d6 (infra-engineer, 2026-11-29)

Report: `20261129T200347Z-infra-engineer-P14-T3.md`.
This replaces the T1, T2 and T2-R1 runbooks as the operating sequence; those files stay
untouched.
Release commit `2c310d6df23f6fb679a922eeca7829f5300489cf`, account `762197749394`,
`us-east-2`, profile `scholarchain-project`.
Nothing here is approved, and nothing here has written to AWS.

## 0. Read first: two corrections to the earlier runbooks

G10 (new, blocks S4 to S7): no archive KMS key exists.
- The window watcher uploads the archive with SSE-KMS under
  `APPROVED-WINDOW-ARCHIVE-KMS-ARN` and reads the key back as `Enabled`
  (`window_teardown.py` 1289 and 1297).
- That field must be a customer key ARN (`retirement_core.py` `_key_arn`).
- Read-only `kms list-keys` shows only `aws/acm` and `aws/secretsmanager`, which S3 cannot
  use, and no Terraform file creates an archive key (only `emr_storage_key.tf`).
- So S7 cannot be signed: the watcher would hold retirement, and NAT, Neptune and the
  runtime would keep billing (about $0.86 per hour) until a human acts.
- Fix options, cheapest first (an infra-engineer source change, then review):
  1. SSE-S3 archive (`APPROVED-WINDOW-ARCHIVE-KMS-ARN: none`, like the backend field):
     $0, but it changes the reviewed watcher, readback and cleanup code.
  2. A Terraform-owned archive key in the foundation, protected like the backend:
     about $0.03 per day, $1 per month while kept; a small Terraform diff, and the
     watcher stays as reviewed.
- Recommended: option 2, landed before S1, so every sitting runs at one release commit.
  Staging prefixes, the image tag and the workflow binding are all keyed to the commit,
  so a fix after S1 means staging and pushing again at the new commit.
- With the fix, replace `2c310d6...` everywhere below with the new commit, rerun the
  staging dry run, and use its new manifest SHA-256; nothing else in the shape changes.

S1 and S2 cannot merge.
- `plan.sh` requires a fully known workflow definition in an enable plan
  (`planned_pipeline_workflow`).
- Against an empty state the definition names the EMR security group IDs and the workflow
  role ARN, which are unknown until the foundation exists, so a merged plan is refused.
- The count is therefore 7 sittings, then the human cleanup.

## 1. Conventions

- `REL` is `/Users/talha/dev/ScholarChain-release`, a linked worktree of the main repo, now
  detached at `7170a34` and clean.
  It shares the Git common directory with the track worktrees, so it sees the staging
  checkout ID and the cached JARs from the dry run.
- Every command below runs in a fresh shell as
  `cd /Users/talha/dev/ScholarChain-release && PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH <command>`.
- `IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`.
  `OUT` is `/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14`; deploy-engineer
  creates it once with `mkdir -p`.
- `C` is `--environment course --account 762197749394 --profile scholarchain-project`.
- `GATE` is `docs/agent-runs/phase-14/human-gate.md`, read from `refs/heads/main`.
  It does not exist on `main` yet; each sitting is a human commit of that file on `main`.
- One value per field: a later sitting replaces a line in place; untouched lines stay.
- Budget lines below assume each earlier step cost its estimate; the human may write the
  billed figure instead.

## 2. Inputs ready now (from P14-T3)

- Staging dry run at `2c310d6`, Hadoop and Spark built through `locked-check.sh`:
  `IN/hadoop-stage-manifest.json`, SHA-256
  `7857ebd80a35ad63d39e64972e1d16e22130866d8b5591781cc787085b6de0f7`, schema 3, five objects.
- There is no separate Spark JAR dry run; the Spark JAR is object 5 of this manifest.
- Object checksums (Base64 SHA-256): hadoopJar `5YrgjFTLuVVU//p6tO5TPVeaFj9L0n2jnr7UsPIXue4=`,
  publisher `iWgtmPDOM1QvOQ4wq1GSPIdKIhTb1eWLh2M77ThmB4k=`, ops
  `2iUH9g087LxOk+/oJrDnA+mANV3dweMfLlUikFU7Ico=`, sparkJar
  `su6zgHCyD8tpg0Ac3e7gNOs5lCL9VmcLwqn9sSX/UH4=`; sample ETag
  `eda27bc693bebab95b75006371457fb0`.
- `IN/course-foundation.tfvars` (SHA-256 `2ef984b6...40c7`): inputs unchanged by the fixes,
  only its commit comment moved to `2c310d6`.
  Complete apart from `IN/backend.hcl`, which exists (135 bytes, mode 600, human-written;
  not read by me).
- `IN/course-hadoop.tfvars` (SHA-256 `41234f07...1fa2`): the S2 enable inputs, all values
  from the manifest; Terraform validates it at the S2 plan.
- Live account (read-only today): no ECR repository, no state objects under
  `scholarchain/course/`, default VPC only.

## Before S1 (human, no spend)

1. `git -C /Users/talha/dev/ScholarChain-release switch --detach 2c310d6df23f6fb679a922eeca7829f5300489cf`,
   then `git -C /Users/talha/dev/ScholarChain-release status --porcelain` prints nothing.
2. `IN/backend.hcl` holds exactly `bucket = "scholarchain-tfstate-762197749394-use2"`,
   `key = "scholarchain/course/terraform.tfstate"`,
   `allowed_account_ids = ["762197749394"]` (plus `kms_key_id` only if the bucket uses one).
3. Open Docker for build-engineer, or move the two image lines to S2.
4. Stop if: `REL` is not clean at the release commit, or the profile resolves to another
   account.

infra-engineer, foundation plan (S3 lockfile only, $0.00):

```sh
bash scripts/plan.sh --environment course --account 762197749394 \
  --profile scholarchain-project --operation foundation \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-foundation.tfvars \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-foundation.tfplan \
  --cost-usd 0.05
```

build-engineer, Docker open: `bash scripts/package.sh` in `REL`; `image.configDigest` is in
`REL/scripts/target/release/2c310d6df23f6fb679a922eeca7829f5300489cf/package.json`.

## S1: foundation, staging, image push (FIRST SITTING POSSIBLE TONIGHT)

Possible tonight at `2c310d6`, or at the G10 fix commit once it is reviewed (recommended).

```text
APPROVED-COMMIT: 2c310d6df23f6fb679a922eeca7829f5300489cf
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: <planSha256 in IN/course-foundation.tfplan.receipt.json>
COST-ESTIMATE-USD: 0.05
BUDGET-REMAINING-USD: 25.00
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: 2c310d6df23f6fb679a922eeca7829f5300489cf
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: 7857ebd80a35ad63d39e64972e1d16e22130866d8b5591781cc787085b6de0f7
APPROVED-STAGING-ATTEMPT-ID: p14-stage-1
APPROVED-STAGING-PUT-OBJECTS: sample,hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.95
APPROVED-IMAGE-CONFIG-DIGEST: <image.configDigest in package.json>
IMAGE-PUSH-COST-ESTIMATE-USD: 0.01
```

deploy-engineer, in order:

```sh
bash scripts/deploy.sh --environment course --account 762197749394 \
  --profile scholarchain-project \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-foundation.tfplan \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/foundation.json
bash scripts/run-bounded-pipeline.sh --stage --upload --environment course \
  --account 762197749394 --profile scholarchain-project \
  --manifest /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/hadoop-stage-manifest.json \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/stage.json
bash scripts/push-image.sh --environment course --account 762197749394 \
  --profile scholarchain-project --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/image.json
```

- Cost: $0.07 (foundation and retention $0.05, staging $0.01, push and ECR $0.01).
- Stop if: the plan shows any destroy or replace, or any `aws_nat_`, `aws_neptune_`,
  `aws_lb`, `aws_ecs_service` or `aws_kms_key` line (the G10 key, once added, is the one
  allowed key); the receipt is not `APPLIED`; staging is not `VERIFIED` (a missing PUT
  needs a new attempt ID, and `--resume` is read-only); the image receipt is not `VERIFIED`.

## S2: Hadoop enable (sign tonight, apply when the Monday block starts)

infra-engineer, after `OUT/foundation.json` is `APPLIED`:

```sh
bash scripts/plan.sh --environment course --account 762197749394 \
  --profile scholarchain-project --operation foundation \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop.tfvars \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop.tfplan \
  --cost-usd 0.70
```

```text
APPROVED-PLAN-SHA256: <planSha256 in IN/course-hadoop.tfplan.receipt.json>
COST-ESTIMATE-USD: 0.70
BUDGET-REMAINING-USD: 24.93
```

deploy-engineer (NAT and the EMR EBS key bill from this apply, so apply only when S3 can
follow at once):

```sh
bash scripts/deploy.sh --environment course --account 762197749394 \
  --profile scholarchain-project \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop.tfplan \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop.json
```

- Cost 0.70: Hadoop window 0.62 (EMR 2 x m5.xlarge up to 0.95 h, EBS, NAT 1.5 h, Step
  Functions and logs) plus the EMR EBS key for about two days.
- Stop if: any destroy or replace, or the receipt is not `WORKFLOW_VERIFIED`.

## S3: Hadoop run (needs `OUT/hadoop.json`)

```text
APPROVED-RUN-ID: p14-hadoop-1
APPROVED-AWS-ACCOUNT: 762197749394
APPROVED-AWS-PROFILE: scholarchain-project
APPROVED-STATE-MACHINE-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline
APPROVED-STATE-MACHINE-VERSION-ARN: <workflow.versionArn in OUT/hadoop.json>
APPROVED-DEPLOYMENT-RECEIPT-SHA256: <shasum -a 256 OUT/hadoop.json>
APPROVED-RUN-LIMIT-USD: 0.70
```

```sh
bash scripts/run-bounded-pipeline.sh --environment course --account 762197749394 \
  --profile scholarchain-project --human-gate docs/agent-runs/phase-14/human-gate.md \
  --state-machine-arn arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline \
  --run-id p14-hadoop-1 \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop.tfplan \
  --deployment-receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop.json \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-run.json \
  --wait-seconds 3900
```

- Cost: inside the S2 estimate. This is the first RunJobFlow, the EMR proof.
- Stop if: not `SUCCEEDED` with a verified readback (264 J09 rows, 107 pairs).
  An EMR denial parks EMR; NAT then bills $0.05 per hour until a NAT-off plan, which is
  its own sitting.
  A poll timeout is resumed with `--resume` and a new receipt path.

## S4: Spark window (needs the Hadoop readback; do not start before G10 is fixed)

S4 to S7 run as one block: Neptune bills from the S4 apply until retirement.
infra-engineer writes `IN/course-spark-window.tfvars`: the S2 file with
`enable_neptune = true`, `course_window_retirement_enabled = true`,
`course_window_neptune_deletion_waiver = true`,
`course_window_admission = { run_id = "p14-spark-1", launch_by = "<plan time + 3 h, UTC>" }`
and `bounded_pipeline` in `spark-j09` mode (revision `2c310d6...`, snapshot `sample`, no key
ARN, `spark.jar = "sparkAnalytics-0.1.0-SNAPSHOT.jar"`, `jar_checksum_sha256` the sparkJar
value above, `hadoop_run_id = "p14-hadoop-1"`, the four `hadoopReadback` values from
`OUT/hadoop-run.json`, years 1989 to 2026).

```sh
bash scripts/plan.sh --environment course --account 762197749394 \
  --profile scholarchain-project --operation foundation \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-spark-window.tfvars \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-spark-window.tfplan \
  --cost-usd 0.86
```

```text
APPROVED-PLAN-SHA256: <planSha256 in IN/course-spark-window.tfplan.receipt.json>
COST-ESTIMATE-USD: 0.86
BUDGET-REMAINING-USD: 24.23
```

deploy-engineer: the S2 `deploy.sh` command with `--plan .../course-spark-window.tfplan` and
`--receipt .../spark.json`.

- Cost 0.86: Spark EMR up to 0.95 h, Neptune 1 to 2 NCU for 1 h, NAT 1 h.
- `launch_by` must cover the Spark run, S6 and the loader; each hour of slack adds up to
  about $0.45 (Neptune, NAT, runtime).
- Stop if: any delete (R1, the Hadoop to Spark switch; `plan.sh` refuses it), any
  Neptune replace, or the receipt is not `WORKFLOW_VERIFIED`.

## S5: Spark run (needs `OUT/spark.json`; must start before `launch_by`)

```text
APPROVED-RUN-ID: p14-spark-1
APPROVED-STATE-MACHINE-VERSION-ARN: <workflow.versionArn in OUT/spark.json>
APPROVED-DEPLOYMENT-RECEIPT-SHA256: <shasum -a 256 OUT/spark.json>
APPROVED-RUN-LIMIT-USD: 0.86
```

deploy-engineer: the S3 command with `--run-id p14-spark-1`,
`--plan .../course-spark-window.tfplan`, `--deployment-receipt .../spark.json` and
`--receipt .../spark-run.json`.

- Stop if: not `SUCCEEDED` with a verified Spark readback (59 metric rows).

## S6: release (needs the Spark readback, `OUT/image.json`, Neptune outputs)

infra-engineer writes `IN/course-release.tfvars`: the S4 file plus
`enable_public_ingress = true`, `ingress_ipv4_cidrs = ["<rechecked operator IPv4>/32"]`,
`runtime_ingress_certificate_arn` (the ACM ARN in STATUS), `runtime_desired_counts`
query 1, graph 1, evidence 1, `runtime_stop_at` = `launch_by` + 30 min,
`runtime_neptune_connection` from the outputs, `runtime_graph_views` from the Spark
readback, `runtime_neptune_loader`, `enable_course_alarms = true` and
`runtime_answer_model_id = "amazon.nova-lite-v1:0"`.

```sh
bash scripts/plan.sh --environment course --account 762197749394 \
  --profile scholarchain-project --operation release \
  --runtime-revision 2c310d6df23f6fb679a922eeca7829f5300489cf \
  --image-digest <imageDigest in OUT/image.json> \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-release.tfvars \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-release.tfplan \
  --cost-usd 0.92
```

```text
APPROVED-PLAN-SHA256: <planSha256 in IN/course-release.tfplan.receipt.json>
COST-ESTIMATE-USD: 0.92
BUDGET-REMAINING-USD: 23.37
```

deploy-engineer, with `CURL_CA_BUNDLE` set to the signed ALB certificate PEM:
the S2 `deploy.sh` command with `--plan .../course-release.tfplan` and
`--receipt .../release.json` (no `--question`).

- Cost 0.92 for 2 h: Fargate 4 small ARM tasks, ALB, Neptune, NAT.
- Stop if: any delete or replace, or the receipt is not `READY` with an `origin`.

## S7: retirement, capture, loader and query smoke (needs the release apply)

infra-engineer, after the last apply (any later state change voids the plan):
- `IN/course-retire.tfvars`: the release file with every desired count 0,
  `course_retire_nat = true`, `course_retire_neptune = true`.
- `bash scripts/teardown-window.sh plan` with `C`, `--run-id p14-spark-1`,
  `--launch-by <LAUNCH-BY>`, `--release emr-spark-8.2.0`, `--var-file`, `--plan
  .../course-retire.tfplan`, `--backend-config` and `--cost-usd 0.07`.
- `bash scripts/capture-dashboards.sh --hash-definitions <dir of the three reviewed
  dashboard bodies>` into `IN/dashboard-hashes.json`, then `--approval-digest` with `C`
  minus environment, `--region us-east-2`, `--run-id p14-spark-1`, `--start`, `--end`,
  `--launch-by`, `--state-machine-version-arn`, `--dashboard-hashes`, `--load-balancer`
  and `--emr-from-terminal`.
- `IN/extra-evidence.json`, the R1 selection of `grading/release.json` and
  `grading/query-smoke.json` with the release plan SHA-256 and `imageDigest`.

`APPROVED-PLAN-SHA256` stays at the release plan (the query smoke binds to it).

```text
APPROVED-DASHBOARD-CAPTURE-SHA256: <approvalSha256 from --approval-digest>
APPROVED-WINDOW-ACCOUNT: 762197749394
APPROVED-WINDOW-PROFILE: scholarchain-project
APPROVED-WINDOW-WRITER-ARN: <aws sts get-caller-identity Arn; today arn:aws:sts::762197749394:assumed-role/AccountFullAccessRole/5408e4e8-80d1-70f1-762c-3bacf15a775c>
APPROVED-WINDOW-RUN-ID: p14-spark-1
APPROVED-WINDOW-LAUNCH-BY: <launch_by from IN/course-spark-window.tfvars>
APPROVED-WINDOW-RELEASE-LABEL: emr-spark-8.2.0
APPROVED-WINDOW-MACHINE-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline
APPROVED-WINDOW-MACHINE-VERSION-ARN: <workflow.versionArn in OUT/spark.json>
APPROVED-WINDOW-DEFINITION-SHA256: <workflow.definitionSha256 in OUT/spark.json>
APPROVED-WINDOW-PLAN-SHA256: <planSha256 in IN/course-retire.tfplan.receipt.json>
APPROVED-WINDOW-BACKEND-SHA256: <shasum -a 256 IN/backend.hcl>
APPROVED-WINDOW-BACKEND-BUCKET: scholarchain-tfstate-762197749394-use2
APPROVED-WINDOW-BACKEND-STATE-KEY: scholarchain/course/terraform.tfstate
APPROVED-WINDOW-BACKEND-KMS-ARN: none
APPROVED-WINDOW-ARCHIVE-BUCKET: scholarchain-course-762197749394-us-east-2-report
APPROVED-WINDOW-ARCHIVE-PREFIX: windows
APPROVED-WINDOW-ARCHIVE-KMS-ARN: <the G10 archive key ARN>
APPROVED-WINDOW-OUTCOMES: succeeded,failed,not-started
APPROVED-WINDOW-WATCH-SECONDS: 7200
APPROVED-WINDOW-CAPTURE-START: <the S4 plan time, UTC, second precision>
APPROVED-WINDOW-CAPTURE-END: <LAUNCH-BY + 15 min>
APPROVED-WINDOW-CAPTURE-ALB: <app/<name>/<16 hex> of the release ALB>
APPROVED-WINDOW-COST-ESTIMATE-USD: 0.07
APPROVED-WINDOW-EXTRA-EVIDENCE-SHA256: <shasum -a 256 IN/extra-evidence.json>
APPROVED-WINDOW-DASHBOARD-HASHES-SHA256: <shasum -a 256 IN/dashboard-hashes.json>
APPROVED-WINDOW-LOADER-SAMPLE: dblp-sample
APPROVED-WINDOW-LOADER-TASK-DEFINITION-ARN: <neptune_loader_launch.taskDefinitionArn output>
APPROVED-WINDOW-LOADER-CLUSTER-ARN: arn:aws:ecs:us-east-2:762197749394:cluster/scholarchain-course-runtime
APPROVED-WINDOW-LOADER-NEPTUNE-RESOURCE-ID: <neptune_cluster_resource_id output>
APPROVED-WINDOW-LOADER-PUBLICATION-RUN-ID: <runtime_graph_views[<tenant>].run_id, run:...>
APPROVED-LOADER-MAX-ATTEMPTS: 4
LOADER-COST-ESTIMATE-USD: 0.01
BUDGET-REMAINING-USD: 22.45
```

`BACKEND-KMS-ARN` is `none` only if the state bucket uses SSE-S3; otherwise its key ARN.

deploy-engineer, in this order, the loader at least 3 minutes before `LAUNCH-BY`:

```sh
bash scripts/launch-neptune-loader.sh --environment course --account 762197749394 \
  --profile scholarchain-project --run-id p14-spark-1 \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --loader-evidence /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/loader.json
bash scripts/smoke-test.sh --query --environment course --account 762197749394 \
  --profile scholarchain-project --human-gate docs/agent-runs/phase-14/human-gate.md \
  --deployment-receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/release.json \
  --loader-evidence /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/loader.json \
  --question "Who has the most distinct coauthors from 1989 to 2026?" \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/query-smoke.json
mkdir -p scripts/target/staging/2c310d6df23f6fb679a922eeca7829f5300489cf/p14-spark-1/grading
cp /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/release.json \
  /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/query-smoke.json \
  scripts/target/staging/2c310d6df23f6fb679a922eeca7829f5300489cf/p14-spark-1/grading/
bash scripts/deploy.sh --teardown-window --environment course --account 762197749394 \
  --profile scholarchain-project --run-id p14-spark-1 \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-retire.tfplan \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/retire.json \
  --watch-seconds 7200 \
  --dashboard-hashes /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/dashboard-hashes.json \
  --loader-evidence /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/loader.json \
  --extra-evidence-spec /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/extra-evidence.json
```

- The query smoke needs `SCHOLARCHAIN_SMOKE_BEARER_TOKEN` from the smoke-token secret
  (never printed) and `CURL_CA_BUNDLE`.
- Cost: loader $0.01, capture and archive $0.07; retirement stops NAT and Neptune.

Loader exit codes:
- 0: verified load; run the query smoke.
- 3: still pending at the signed attempt limit or wait; rerun the same command before
  the cutoff.
- 4: held; when the message says rerun (task not readable, listing unavailable, task
  running), rerun the same command; when it names a terminal or refused attempt, stop.
- 1: refused.
  If no `loader.task-N.json` exists next to `loader.json`, nothing launched.
  If one exists (a RunTask was recorded), exit 1 means rerun the same command to resume
  that task; the launcher never makes a second launch for a recorded attempt.
  This is the deferred minor from the re-review; it stays deferred in code.

Stop if: the launcher ends non-zero after its reruns, the query smoke is not `VERIFIED`,
a critical alarm is active, or the archive readback fails.
The watcher still archives and retires in the first two cases, and holds deletion while a
load is unresolved; otherwise the inventory and its hourly cost go to the human.

## After S7 (human)

- Check: ECS at zero, NAT and Neptune gone, archive, its key and the backend intact.
- The ALB stays at $0.97 per day until `scripts/cleanup.sh`; the EMR EBS key ($0.03 per
  day) goes with `plan.sh --cleanup ... --retire-emr-ebs-key`.

## Timing and price

- Tonight: the G10 fix and its review, a new dry run, S1, then the S2 plan and signature.
- Monday block (before 23:00 CST), about 5 to 6 hours: S2 apply, S3, S4, S5, S6, S7.
- Splitting S3 from S4 across a night leaves NAT up at $0.05 per hour, or needs a NAT-off
  sitting.
- Estimates: S1 0.07, S2 and S3 0.70, S4 and S5 0.86, S6 0.92, S7 0.08; total 2.63
  worst case, about 1.70 expected, plus about $0.03 per day for the G10 key if option 2.
