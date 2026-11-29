# P14-T1 Phase 14 runbook (infra-engineer, 2026-11-29)

Report: `20261129T183518Z-infra-engineer-P14-T1.md`.
Release commit `c0deb124f62468a281f92e6cb220fa4cbecd3277`, account `762197749394`,
`us-east-2`, profile `scholarchain-project`.
Nothing here is approved and nothing here has run against AWS except read-only checks.

## 0. Read this first: the deployed sample proof cannot finish as built

The code at `c0deb12` has gaps that stop the sequence before the evidence-backed smoke.
Each one is a source change; none can be worked around by an operator.

| ID | Gap (file) | Effect | Owner |
| --- | --- | --- | --- |
| G1 | No Neptune loader launcher exists; the corrected R6 contract says "The launcher is not built yet" (`scripts/`, only the watcher in `window_teardown.py`) | Neptune stays empty, so the graph-only query has nothing to cite | infra-engineer |
| G2 | No ECR push path: `package.sh` builds and `--load`s the image locally only | `deploy.sh` `verify_ecr` and the release plan need a Git-SHA tag and digest in ECR | infra-engineer (script), build-engineer (image) |
| G3 | No Spark JAR staging: `--stage` covers only sample, Hadoop JAR, publisher, ops | The spark-j09 workflow reads `artifacts/jobs/<spark jar>`, which nothing uploads | infra-engineer |
| G4 | The evidence query smoke runs only inside `deploy.sh` release, right after apply; `smoke-test.sh` live checks only `/healthz` and `/readyz` | The loader task definition first exists after that release apply, so the smoke always runs against an empty Neptune and fails, and no script reruns it after the load | infra-engineer |
| G5 | `deploy.sh` checks `APPROVED-SMOKE-ORIGIN` before apply; the ALB exists only in a release plan (`runtime_public` needs an image digest) and its DNS name has a random suffix | The first release deploy refuses before apply, because no one can sign the origin in advance | infra-engineer |
| G6 | `bounded_pipeline.ebs_kms_key_arn` must be an existing customer KMS key; none is in the STATUS setup values | No Hadoop or Spark plan can be written; read-only `list-keys` shows `5a36bfd8-...` (describe denied) and the AWS-managed ACM key | human names the key |
| G7 | Every path-walking script requires a clean tree at the approved commit; the track-1 tree is dirty with notes and every new inbox report | `plan.sh` refused here (`dirty working tree`); worktree creation is human-only | human |
| G8 | The hook blocks any agent command whose text contains `.tfstate`, so an agent cannot write `backend.hcl` | The human writes the three backend lines (section 1) | human |
| G9 | ALB removal: `plan.sh` refuses every delete except a task-definition replacement, and the window plan does not delete the ALB | The ALB costs $0.0405 per hour ($0.97 per day) until the human runs `cleanup.sh` | human |

Risks to check at plan time, not proven gaps:
- R1: switching `bounded_pipeline` from `hadoop-j09` to `spark-j09` may plan deletions of
  Hadoop-only resources, which `plan.sh` refuses ("replacement/deletion requires human
  handling").
- R2: the answer model must be the in-region `amazon.nova-lite-v1:0`.
  The task role grants only `arn:aws:bedrock:us-east-2::foundation-model/<id>`, so the
  `us.` inference profile would be denied.
- R3: the gate file allows one value for each field name.
  Each new plan replaces `APPROVED-PLAN-SHA256`, `COST-ESTIMATE-USD` and
  `BUDGET-REMAINING-USD` in the same `human-gate.md`, and git history keeps the old ones.
- R4: retention for the Neptune final snapshot is not priced; the sample is well under 1 GB.

Recommended order: fix G1 to G5 in one infra-engineer task group with review, then
resume this runbook from step 1 at the new release commit.
Steps 1 to 5 below do not depend on G1 to G5 and can run first if the human wants the
foundation and Hadoop proof early.

## Conventions

- `REL` is a clean checkout at the release commit, made by the human (G7), for example
  `git -C ~/dev/ScholarChain-release switch --detach c0deb124f62468a281f92e6cb220fa4cbecd3277`.
  Every script below runs from `REL`.
- `IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14` (plans, inputs).
  `OUT` is `/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14` (receipts).
- Terraform 1.17.2 is not on PATH; prefix plan and deploy commands with
  `PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH`.
- Common flags `C`: `--environment course --account 762197749394 --profile scholarchain-project`.
- `GATE` is `docs/agent-runs/phase-14/human-gate.md`; the scripts read it from
  `refs/heads/main`, so each signature is a human commit on local `main`.
- Every gate sitting also writes `APPROVED-COMMIT: <release SHA>`,
  `APPROVED-ENVIRONMENT: course` and a fresh `BUDGET-REMAINING-USD`.

## 1. Human prechecks (one sitting, no spend)

1. Make `REL` (G7) and write `IN/backend.hcl` (G8), exactly these three lines:
   `bucket = "scholarchain-tfstate-762197749394-use2"`,
   `key = "scholarchain/course/terraform.tfstate"`,
   `allowed_account_ids = ["762197749394"]`.
   The window watcher accepts only these keys (and `kms_key_id`), each a JSON value.
2. Recheck the operator IPv4 (`71.57.88.27/32`).
3. Name the EBS KMS key ARN for EMR (G6) and the report-archive KMS key ARN.
4. Confirm the backend bucket has versioning and encryption (the read-only role is denied
   `GetBucketVersioning`).
5. Stop if: `REL` is not clean at the release SHA, or the profile resolves to another
   account.

## 2. Foundation plan (infra-engineer) - first saved plan

```sh
cd REL && PATH=...:$PATH bash scripts/plan.sh C --operation foundation \
  --backend-config IN/backend.hcl --var-file IN/course-foundation.tfvars \
  --plan IN/course-foundation.tfplan --cost-usd 0.05
```

- Creates: VPC (no NAT), lake buckets, DynamoDB, SQS, S3 Vectors, ECR, ECS cluster at
  zero tasks, the inert workflow, three dashboards, IAM roles.
- Account read-only today: no dashboards, no ECR repository, default VPC only, empty
  state prefix; expect all creates and zero destroys.
- Cost: plan $0.00 (one S3 lockfile PUT and DELETE); apply and retention to 2026-12-02
  $0.05 (the three dashboards fit the free allowance, everything else is empty).
- Stop if: any destroy or replace, any `aws_nat_`, `aws_neptune_`, `aws_lb` or
  `aws_ecs_service` line, or the account guard fails.

## 3. Staging dry run (infra-engineer, local, no AWS write)

```sh
cd REL && bash scripts/run-bounded-pipeline.sh --stage --dry-run C \
  --manifest IN/hadoop-stage-manifest.json
```

- Builds the Hadoop release from a Git export through `scripts/locked-check.sh` (two
  builders at most) and prints the manifest SHA-256.
- Run it before sitting S1 so both signatures go into one sitting.

## Sitting S1 (human): foundation apply plus staging, one commit

```text
APPROVED-COMMIT: c0deb124f62468a281f92e6cb220fa4cbecd3277
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: <foundation plan SHA-256 from the receipt>
COST-ESTIMATE-USD: 0.05
BUDGET-REMAINING-USD: 25.00
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: c0deb124f62468a281f92e6cb220fa4cbecd3277
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: <dry-run manifest SHA-256>
APPROVED-STAGING-ATTEMPT-ID: p14-stage-1
APPROVED-STAGING-PUT-OBJECTS: sample,hadoopJar,publisher,ops
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.95
```

## 4. Foundation apply and staging (deploy-engineer)

```sh
cd REL && PATH=...:$PATH bash scripts/deploy.sh C --backend-config IN/backend.hcl \
  --plan IN/course-foundation.tfplan --human-gate GATE --receipt OUT/foundation.json
bash scripts/run-bounded-pipeline.sh --stage --upload C \
  --manifest IN/hadoop-stage-manifest.json --human-gate GATE --receipt OUT/stage.json
```

- Cost: $0.05 plus $0.01. Stop if: the receipt is not `APPLIED`, or staging is not
  `VERIFIED`; a missing PUT needs a fresh approval, and `--resume` is read-only.
- In the same window: the human opens Docker, and the image is built with
  `bash scripts/package.sh` and pushed (G2, path not built yet; ECR about $0.01).

## 5. Hadoop enable plan (infra-engineer) and S2

- Variables: the foundation file plus `enable_private_egress = true` and
  `bounded_pipeline` in `hadoop-j09` mode: `revision` = release SHA, `source_etag` from
  the staging receipt (the MD5 of the sample is `eda27bc693bebab95b75006371457fb0` under
  SSE-S3), three Base64 checksums from the manifest, `ebs_kms_key_arn` (G6).
- `plan.sh C --operation foundation ... --plan IN/course-hadoop.tfplan --cost-usd 0.62`.
- Cost 0.62: EMR 2 x m5.xlarge for up to 0.95 h at $0.240 ($0.46), EBS $0.02, NAT and
  IPv4 for 1.5 h ($0.08), Step Functions and logs $0.03, rounded up.
- S2 (human): replace `APPROVED-PLAN-SHA256`, `COST-ESTIMATE-USD: 0.62`, the budget.
- deploy-engineer: `deploy.sh` with that plan; the receipt must be `WORKFLOW_VERIFIED`.
- Fewer sittings: steps 2 and 5 can merge into one first plan (foundation plus Hadoop
  enable), which removes S2; it needs the dry run first and bills NAT from the apply.
  It departs from the reviewed Phase 11 order, so the human chooses.

## Sitting S3 (human): Hadoop run, needs the S2 deploy receipt

```text
APPROVED-RUN-ID: p14-hadoop-1
APPROVED-AWS-ACCOUNT: 762197749394
APPROVED-AWS-PROFILE: scholarchain-project
APPROVED-STATE-MACHINE-ARN: <workflow.arn from OUT/hadoop.json>
APPROVED-STATE-MACHINE-VERSION-ARN: <workflow.versionArn from OUT/hadoop.json>
APPROVED-DEPLOYMENT-RECEIPT-SHA256: <SHA-256 of OUT/hadoop.json>
APPROVED-RUN-LIMIT-USD: 0.62
```

`APPROVED-PLAN-SHA256` and `COST-ESTIMATE-USD` stay as in S2; the run checks
estimate <= limit <= budget.

```sh
cd REL && bash scripts/run-bounded-pipeline.sh C --human-gate GATE \
  --state-machine-arn <arn> --run-id p14-hadoop-1 --plan IN/course-hadoop.tfplan \
  --deployment-receipt OUT/hadoop.json --receipt OUT/hadoop-run.json --wait-seconds 3900
```

- This is the first RunJobFlow, which is the EMR proof.
  A denial parks EMR; the NAT then stays up at $0.05 per hour until a NAT-off plan.
- Stop if: not `SUCCEEDED` with a verified readback; expect 264 J09 rows and 107 pairs.

## 6. Spark JAR staging (G3, not built) and Spark window plan (infra-engineer)

- Variables: `bounded_pipeline` in `spark-j09` mode with the `hadoopReadback` SHA-256
  values, `enable_neptune = true`, `course_window_retirement_enabled = true`,
  `course_window_admission = { run_id = "p14-spark-1", launch_by = <UTC> }`,
  `course_window_neptune_deletion_waiver = true`, egress still on.
- `plan.sh ... --operation foundation --plan IN/course-spark-window.tfplan --cost-usd 0.86`.
- Cost 0.86: Spark EMR up to 0.95 h ($0.46 plus $0.02), Neptune serverless 1 to 2 NCU for
  1 h ($0.32 at most), NAT 1 h ($0.05), rounded up. Neptune bills from this apply.
- S4 (human): plan SHA-256, cost 0.86, budget. Stop if R1 shows any delete.
- deploy-engineer applies; S5 signs the Spark run like S3 (`p14-spark-1`, new receipt
  SHA and version ARN); the run then goes through `run-bounded-pipeline.sh`.
- Stop if: the Spark readback is not verified; expect 59 metric rows.

## 7. Release plan (infra-engineer, after G1, G2, G4, G5 are fixed)

- `plan.sh ... --operation release --runtime-revision <SHA> --image-digest <ECR digest>
  --cost-usd 0.92`, with variables: public ingress and `ingress_ipv4_cidrs`, the
  certificate ARN, `runtime_desired_counts` query 1, graph 1, evidence 1,
  `runtime_stop_at` 3 h ahead, `runtime_neptune_connection` from the outputs,
  `runtime_graph_views` from the Spark readback, `runtime_neptune_loader`,
  `enable_course_alarms = true`, the answer model `amazon.nova-lite-v1:0` (R2).
- Cost 0.92 for 2 h: Fargate 4 small ARM tasks $0.08, ALB $0.08, Neptune $0.64, NAT
  $0.10, rounded up.
- S6 (human): plan SHA-256, cost, budget, `APPROVED-SMOKE-ORIGIN` (blocked by G5).
- deploy-engineer: `deploy.sh ... --base-url <origin> --question "Who has the most
  distinct coauthors from 1989 to 2026?"` with `SCHOLARCHAIN_SMOKE_BEARER_TOKEN` and
  `CURL_CA_BUNDLE=~/.scholarchain/alb-cert.pem` set; the token is never printed.
  As built this smoke runs before any load (G4).

## 8. Retirement plan, loader launch and capture (S7, one sitting)

- infra-engineer: `bash scripts/teardown-window.sh plan C --run-id p14-spark-1
  --launch-by <UTC> --release emr-spark-8.2.0 --var-file IN/course-retire.tfvars
  --plan IN/course-retire.tfplan --backend-config IN/backend.hcl --cost-usd <est>`.
  The variables keep the window, set every desired count to 0, `course_retire_nat` and
  `course_retire_neptune` to true; the plan deletes NAT, EIP, Neptune and its writer
  and keeps the archive, its key, the backend and the final snapshot.
  It must be saved after the last apply; any later state change voids it.
- infra-engineer: `capture-dashboards.sh --hash-definitions` and `--approval-digest`
  give the dashboard hash file and the capture digest.
- S7 (human): `APPROVED-DASHBOARD-CAPTURE-SHA256` and every `APPROVED-WINDOW-*` field:
  ACCOUNT, PROFILE, WRITER-ARN, RUN-ID, LAUNCH-BY, RELEASE-LABEL, MACHINE-ARN,
  MACHINE-VERSION-ARN, DEFINITION-SHA256, PLAN-SHA256, BACKEND-SHA256, BACKEND-BUCKET,
  BACKEND-STATE-KEY, BACKEND-KMS-ARN (`none`), ARCHIVE-BUCKET
  (`scholarchain-course-762197749394-us-east-2-report`), ARCHIVE-PREFIX (`windows`),
  ARCHIVE-KMS-ARN, OUTCOMES, WATCH-SECONDS (up to 36000), CAPTURE-START, CAPTURE-END,
  CAPTURE-ALB, COST-ESTIMATE-USD, EXTRA-EVIDENCE-SHA256, DASHBOARD-HASHES-SHA256,
  LOADER-SAMPLE, LOADER-TASK-DEFINITION-ARN, LOADER-CLUSTER-ARN,
  LOADER-NEPTUNE-RESOURCE-ID, plus the loader launch approval (G1 defines its fields).
- deploy-engineer: start the launcher first (G1), then `bash scripts/deploy.sh
  --teardown-window C --run-id p14-spark-1 --plan IN/course-retire.tfplan
  --backend-config IN/backend.hcl --human-gate GATE --receipt OUT/retire.json
  --watch-seconds <n> --dashboard-hashes <file> --loader-evidence OUT/loader.json`.
  The watcher archives, verifies the readback and applies the signed plan; it holds
  deletion while a load is unresolved.
- Cost: the capture is about $0.003; the retirement stops NAT and Neptune billing.
- Stop if: the load is not terminal, an alarm is critical, or the archive readback fails;
  then the inventory and its hourly cost (about $0.86 per hour) go to the human.

## 9. After retirement (human)

- Check: ECS at zero, NAT and Neptune gone, archive, key and backend intact.
- The ALB stays (G9) at $0.97 per day until `scripts/cleanup.sh`, which only the human
  runs.

## Price and sittings

| Segment | Estimate (USD) |
| --- | ---: |
| Foundation apply and retention, staging, ECR | 0.07 |
| Hadoop window | 0.62 |
| Spark window with Neptune | 0.86 |
| Release window, 2 h | 0.92 |
| Capture, logs, two secrets prorated | 0.07 |
| **Worst case if every window hits its timeout** | **2.54** |
| Expected (runs of about 35 min, Neptune at 1 NCU) | about 1.60 |
| ALB after retirement, per day until cleanup | 0.97 |

- The proposed $2.00 limit covers the expected case only; a $3.00 limit covers the
  worst case plus half a day of ALB.
- Sittings: S1 (foundation plus staging), S2 (Hadoop enable; removed by the merge
  option), S3 (Hadoop run), S4 (Spark window), S5 (Spark run), S6 (release), S7
  (retirement, capture, loader), then cleanup.
  S3, S5 and S7 need values that exist only after the previous apply, so they cannot
  merge.
