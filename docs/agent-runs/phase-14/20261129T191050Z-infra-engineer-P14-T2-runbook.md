# P14-T2 Phase 14 runbook, updated (infra-engineer, 2026-11-29)

Report: `20261129T191050Z-infra-engineer-P14-T2.md`.
This replaces sections 0, 4, 6, 7 and 8 and the price table of
`20261129T183518Z-infra-engineer-P14-T1-runbook.md`, which stays untouched.
Sections 1 to 3, 5 and 9 and the conventions still hold, with the changes noted here.
Nothing here is approved, nothing has run against AWS, and no plan was written.
The release commit is the reviewed commit that carries this change (not `c0deb12`).

## 0. Gap status

| ID | Status | What changed |
| --- | --- | --- |
| G1 | fixed | `scripts/launch-neptune-loader.sh`: signed, durable, one RunTask per attempt |
| G2 | fixed | `scripts/push-image.sh`: Git SHA tag, registry digest receipt |
| G3 | fixed | the staging manifest (schema 3) adds `sparkJar`, create-only, with its checksum |
| G4 | fixed | `scripts/smoke-test.sh --query` runs the evidence smoke after the verified load |
| G5 | fixed | `deploy.sh` derives the origin from the applied state; no origin is signed |
| G6 | fixed | Terraform creates the EMR EBS key (`emr_storage_key.tf`); leave the ARN unset |
| G7 to G9 | open | human-only (clean `REL` checkout, `backend.hcl`, ALB removal by cleanup) |
| R2 | fixed | the in-region `amazon.nova-lite-v1:0` is the answer model; profile IDs refused |
| W1 | fixed | the watcher compared the loader's `runId` with the window run ID (see below) |

- W1 (found here): the loader document names the Spark publication run (`run:<32 hex>`),
  but the watcher compared it with the window run ID, so a real verified load was held.
  The gate now signs `APPROVED-WINDOW-LOADER-PUBLICATION-RUN-ID`.
- R2: `get-foundation-model` shows Nova Lite `ON_DEMAND` in `us-east-2`, which the task
  role's `foundation-model/<id>` grant covers.
  Plan-time validation now refuses `us.`, `global.` and the other geography prefixes.
- R1 (plan time, unchanged): the `hadoop-j09` to `spark-j09` switch may plan deletions,
  which `plan.sh` refuses; the EBS key and its alias stay through that switch.
- R3: keep `APPROVED-PLAN-SHA256` at the release plan from S6 through S7.
  The query smoke binds to it; the window plan has its own field.

## Order of operations after the fixes

1. Human: make `REL` at the new release commit and write `IN/backend.hcl` (G7, G8).
2. build-engineer, with Docker open: `bash scripts/package.sh` in `REL`.
   `package.json` gives `image.configDigest` for S1.
3. infra-engineer: the foundation plan (section 2 of T1), or the merged foundation plus
   Hadoop enable plan (one sitting fewer, NAT billed from the apply).
   In `hadoop-j09` mode leave `ebs_kms_key_arn` unset; `source_etag` is the manifest's
   `expectedETag` (`eda27bc693bebab95b75006371457fb0`).
4. infra-engineer: `run-bounded-pipeline.sh --stage --dry-run`, which now builds Hadoop
   and Spark from the Git export (two builders at most) and lists five objects.
   The manifest's `sparkJar` `checksumSHA256` is `bounded_pipeline.spark.jar_checksum_sha256`.

### Sitting S1: foundation (or merged enable), staging and image push

The T1 S1 fields, with these changes:

```text
APPROVED-STAGING-PUT-OBJECTS: sample,hadoopJar,publisher,ops,sparkJar
APPROVED-IMAGE-CONFIG-DIGEST: <image.configDigest from package.json>
IMAGE-PUSH-COST-ESTIMATE-USD: 0.01
```

deploy-engineer, after the foundation receipt is `APPLIED` (the repository exists):

```sh
cd REL && PATH=...:$PATH bash scripts/deploy.sh C --backend-config IN/backend.hcl \
  --plan IN/course-foundation.tfplan --human-gate GATE --receipt OUT/foundation.json
bash scripts/run-bounded-pipeline.sh --stage --upload C \
  --manifest IN/hadoop-stage-manifest.json --human-gate GATE --receipt OUT/stage.json
bash scripts/push-image.sh C --human-gate GATE --receipt OUT/image.json
```

- `push-image.sh` checks the local image against the signed configuration digest, logs in
  with a throwaway Docker config, pushes `<repository>:<SHA>` (IMMUTABLE), then reads the
  manifest back: its SHA-256 is `imageDigest`, and its configuration must match.
- An existing tag is verified read-only; a second push never happens.
- Stop if: staging is not `VERIFIED` or the image receipt is not `VERIFIED`.

### S2 to S5: Hadoop and Spark windows (as in T1 sections 5 and 6)

- The Spark window variables need no key ARN and use the staged Spark JAR checksum.
- Choose `course_window_admission.launch_by` late enough to cover the Spark run, the
  release apply, S7 and the loader (the loader's IAM lease ends at `launch_by`).
  It must stay within 8 hours of every plan that carries it.

## 7. Release plan and S6

- `plan.sh ... --operation release --runtime-revision <SHA> --image-digest
  <imageDigest from OUT/image.json> --cost-usd 0.92`, with the T1 variables.
- Answer model: `runtime_answer_model_id = "amazon.nova-lite-v1:0"` (R2).
- S6 (human): the plan SHA-256, cost and budget only; no `APPROVED-SMOKE-ORIGIN`.
- deploy-engineer, with `CURL_CA_BUNDLE` set to the signed ALB certificate file:

```sh
cd REL && PATH=...:$PATH bash scripts/deploy.sh C --backend-config IN/backend.hcl \
  --plan IN/course-release.tfplan --human-gate GATE --receipt OUT/release.json
```

- After apply, deploy verifies the running revisions and digests, reads
  `runtime_ingress_dns_name` from the applied state and accepts only a name that the
  signed `*.us-east-2.elb.amazonaws.com` certificate covers.
- It then waits up to 240 s for `/healthz` and `/readyz` with `--cacert`, and marks the
  receipt `READY` with its `origin`.
- No `--question` on a release: the evidence query runs after the load.

## 8. Retirement plan, capture, loader and query smoke (S7)

- infra-engineer: the retirement plan and the capture digests, as in T1 section 8.
- S7 (human): the T1 window fields, plus:

```text
APPROVED-WINDOW-LOADER-PUBLICATION-RUN-ID: <runtime_graph_views[<tenant>].run_id, run:...>
APPROVED-LOADER-MAX-ATTEMPTS: 4
LOADER-COST-ESTIMATE-USD: 0.01
```

- deploy-engineer, in this order, before the signed launch cutoff:

```sh
cd REL && bash scripts/launch-neptune-loader.sh C --run-id p14-spark-1 \
  --human-gate GATE --backend-config IN/backend.hcl --loader-evidence OUT/loader.json
bash scripts/smoke-test.sh --query --environment course --human-gate GATE \
  --deployment-receipt OUT/release.json --loader-evidence OUT/loader.json \
  --question "Who has the most distinct coauthors from 1989 to 2026?" \
  --receipt OUT/query-smoke.json
PATH=...:$PATH bash scripts/deploy.sh --teardown-window C --run-id p14-spark-1 ...
```

- The launcher checks the gate, the signed backend, the Terraform `neptune_loader_launch`
  output (private subnets, one security group, no public IP) and the live task
  definition, and refuses a first launch within 3 minutes of the cutoff.
- Per attempt it writes the intent once, then `loader.attempt-N.json`, then checks the
  seal, then calls RunTask once with an idempotency token and records
  `loader.task-N.json`.
- It waits for the stop, copies the loader's one outcome document from the log, and
  rewrites `loader.json` atomically with every attempt so far.
- It re-runs only after `pending`.
- An unclear RunTask writes no entry and is never resubmitted; a rerun resumes a recorded
  task without a second RunTask.
- Exit 0 verified, 3 still pending, 4 held or terminal, 1 refused before launch.
- The query smoke needs a `READY` release receipt bound to the signed plan, a loader
  receipt ending in a verified `LOAD_COMPLETED` load, the bearer token and `CURL_CA_BUNDLE`.
- It runs health, a graph-only `POST /v1/query`, `GET /v1/evidence/{id}`, an idempotent
  replay with a fresh key and a typed error.
- It writes `VERIFIED`, or `FAILED` with the reason, for the archive.
- Stop if: the launcher exits non-zero, or the query smoke is not `VERIFIED`; the watcher
  then still archives and retires, and it holds deletion while a load is unresolved.

## Price

| Segment | Estimate (USD) |
| --- | ---: |
| Foundation, staging (five objects), image push and ECR storage | 0.08 |
| EMR EBS key, $1 per key-month prorated, about 2 days of use | 0.07 |
| Hadoop window | 0.62 |
| Spark window with Neptune | 0.86 |
| Release window, 2 h, with the query smoke | 0.92 |
| Loader, up to 4 Fargate ARM attempts at about $0.0003 each | 0.01 |
| Capture, logs, two secrets prorated | 0.07 |
| **Worst case if every window hits its timeout** | **2.63** |
| Expected (runs of about 35 min, Neptune at 1 NCU) | about 1.70 |
| ALB after retirement, per day until cleanup | 0.97 |
| EBS key while it exists after retirement, per day | 0.03 |

- The key outlives retirement until a human removal; a deletion waits the 7-day minimum.
  Priced as billed through that window, that is at most $0.23 more.
- A $3.00 limit still covers the worst case plus half a day of ALB.

## Sittings (honest count)

| Sitting | Signs |
| --- | --- |
| S1 | foundation plan SHA, cost, budget; staging of five objects; image configuration digest and push cost |
| S2 | Hadoop enable plan SHA and cost (removed if merged into S1) |
| S3 | Hadoop run: run ID, workflow and version ARN, deploy receipt SHA, run limit |
| S4 | Spark window plan SHA and cost (needs the Hadoop readback) |
| S5 | Spark run: run ID, workflow version ARN, deploy receipt SHA, run limit |
| S6 | release plan SHA, cost, budget (no origin now) |
| S7 | retirement plan, capture, window and loader fields, including the publication run |

- Total: 7 sittings, or 6 with the S1 and S2 merge, then the human cleanup.
- That is the same count as T1, but every sitting can now finish.
- What merged: the image push and the Spark JAR now ride on S1 rather than needing
  their own sittings, and the loader launch and query smoke ride on S7.
- S3, S4, S5, S6 and S7 each need a value that exists only after the previous apply or
  run, so none of them can merge further.
