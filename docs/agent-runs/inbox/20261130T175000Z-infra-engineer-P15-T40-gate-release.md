# P15-T40 release at Y = ec56547, gate DRAFT (infra-engineer)

Nothing here is approved; nothing here has written to AWS.
`IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`; `OUT` is
`/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14`; `REL` is
`/Users/talha/dev/ScholarChain-release`.
Placeholders: `<SPARK-RUN>`, `<LOAD-MANIFEST>`, `<PUB-INDEX>` (sparkReadback of p15-spark-100k-2);
`<CONFIG-DIGEST>` (`image.configDigest` in `REL/scripts/target/release/ec56547.../package.json`);
`<IMAGE-DIGEST>` (`imageDigest` in `OUT/image-ec56547.json`); `<REL-PLAN>`; `<TASKDEF>`
(Terraform output `neptune_loader_launch.taskDefinitionArn` after the release);
`<INGEST-MANIFEST>` (`shasum -a 256 docs/agent-runs/phase-15/approved/p15-ingest-100k-1.json` on main).

## 1. Drafts

- `IN/p15-draft-release.tfvars` (SHA-256 `b76103f9...3bcc3ed` before filling): the C file at X
  unchanged (revision X, Spark checksum, admission p15-spark-100k-2, launch_by 20:00Z, cap 10500),
  plus public ingress, the runtime at Y, 3 Regions x 13 rpm with 4 workers, stop 22:00Z, the
  Neptune pins, the view, and the loader (load_max_seconds 900).
  `metric_version` is `temporal-coauthorship-v1`: Spark's coauthor edge policyVersion
  (`SparkInputs.scala:25`), which `BoundedGraphReaders.scala:234-235` matches.
- `IN/p15-draft-retire.tfvars` (`19390b8f...86b76e`): the release file with desired counts 0, the two
  image pins and both retirements.
- Y = ec56547 leaves workflow.tf, emr.tf, data_access.tf and workflow_access.tf identical to X
  (`git diff --stat X Y` lists only runtime.tf, runtime_access.tf, runtime_variables.tf and a
  test). So the release plans the workflow, data_emr and pipeline_emr as no-ops, with no fence
  and no new version.

## 2. Gate content (the whole phase 15 file at the release)

The A, B and C sections stay as signed, with one line each added after "landed".
Sign 1 (image) replaces the C plan and run lines with:

```text
## Release at Y: runtime ec56547 over the X pipeline, loader and three-Region ingestion window

APPROVED-COMMIT: ec56547ce06834f1e92fd6973a4d71291b911eed
APPROVED-ENVIRONMENT: course
APPROVED-IMAGE-CONFIG-DIGEST: <CONFIG-DIGEST>
IMAGE-PUSH-COST-ESTIMATE-USD: 0.01
BUDGET-REMAINING-USD: 20.80
```

Sign 2 (release plan) adds:

```text
APPROVED-PLAN-SHA256: <REL-PLAN>
COST-ESTIMATE-USD: 1.40
```

Sign 3 (after READY: loader, window and ingestion) adds these lines and replaces BUDGET-REMAINING-USD:

```text
APPROVED-WINDOW-ACCOUNT: 762197749394
APPROVED-WINDOW-PROFILE: scholarchain-project
APPROVED-WINDOW-RUN-ID: p15-spark-100k-2
APPROVED-WINDOW-LAUNCH-BY: 2026-11-30T20:00:00Z
APPROVED-WINDOW-BACKEND-SHA256: 6efcc2acb50c431de6159c26d08fecc7e8770d7212e9712fd953136e3385f25b
APPROVED-WINDOW-LOADER-SAMPLE: dblp-integrated-100k
APPROVED-WINDOW-LOADER-TASK-DEFINITION-ARN: <TASKDEF>
APPROVED-WINDOW-LOADER-CLUSTER-ARN: arn:aws:ecs:us-east-2:762197749394:cluster/scholarchain-course-runtime
APPROVED-WINDOW-LOADER-NEPTUNE-RESOURCE-ID: cluster-6U7NUCR4HNG6LV22LBQAUYJ3EY
APPROVED-WINDOW-LOADER-PUBLICATION-RUN-ID: <SPARK-RUN>
APPROVED-LOADER-MAX-ATTEMPTS: 4
LOADER-COST-ESTIMATE-USD: 0.02
APPROVED-EXPERIMENT-MANIFEST-SHA256: <INGEST-MANIFEST>
APPROVED-EXPERIMENT-COST-LIMIT-USD: 1.30
BUDGET-REMAINING-USD: 19.39
```

- These carried lines stay unchanged: staging p14-stage-11 (all 11 lines) and the three archive
  lines. The C run lines (`APPROVED-RUN-ID`, `-AWS-ACCOUNT`, `-AWS-PROFILE`,
  `-STATE-MACHINE-ARN`, `-RUN-LIMIT-USD`, `-STATE-MACHINE-VERSION-ARN`,
  `-DEPLOYMENT-RECEIPT-SHA256`) stay as signed; no further pipeline run reads them.
  The C `APPROVED-EXPERIMENT-MANIFEST-SHA256` line is replaced at sign 3.
  The backend SHA-256 was re-read today (`IN/backend.hcl`).
- Release 1.40: the stack outside the 110 min ingestion limit, from the apply (about 11:50) to the
  stop (16:00), about 2.4 h at $0.56/h worst = 1.34. That is Neptune at 2.5 NCU $0.402, NAT and
  EIP $0.050, ALB $0.0405, three tasks $0.0296, and four workers $0.0396.
- Ingestion 1.30: 110 min of the stack at $0.56/h = 1.03; Titan 6.3 to 10.5 M tokens = 0.13 to
  0.21; S3 Vectors 0.02; cross-Region NAT bytes under 0.01. That is 1.26 worst; the manifest
  `maxCostUsd` must be at most 1.30.
- Budget chain: 22.20 (C) - 1.40 (C run limit) = 20.80; - 1.40 (release) - 0.01 (push) = 19.39;
  after the ingestion, 18.07.

## 3. Ingestion manifest fields that need the Spark readback (experiment-engineer, `course_window.py:162-180`)

- `source`: `commit` 76b58b1b28c023c5977c839fc46875507b5d1e41, `runId` p15-spark-100k-2,
  `resultSha256` = shasum of `REL/scripts/target/experiments/76b58b1.../p15-spark-100k-2/result.json`.
- `ingestion.publication`: `prefix` (the p15-spark-100k-2 Spark publish prefix) and
  `loadManifestsSha256` = `<LOAD-MANIFEST>`.
- `ingestion.minChunks` 10000, `maxChunks` 10500, `expectedFirstWrites` and `maxMessages` from the
  export's vector line and shard counts, plus `priorVectors`, `priorDeadLetters` and `drainSamples`.
- `ingestion.scaling`: `targetPerTask` 1, `countsInFlight` true, `minCapacity` 0, `maxCapacity` 4.
- `limits`: `workflowSeconds` 6600, `pollSeconds` at most 300, `maxCostUsd` "1.30";
  `deploymentReceiptSha256` = shasum of the release READY receipt.
- `commit` = Y (the window receipt must be the READY release at the manifest commit,
  `course_window.py:250-253`).

## 4. Retire plan (infra-engineer, right after the release apply)

```text
cd /Users/talha/dev/ScholarChain-release && source toolchain/env.sh
PATH="/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH" bash scripts/plan.sh --window-retirement --environment course --account 762197749394 --profile scholarchain-project --run-id p15-spark-100k-2 --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-p15-ec56547-retire.tfplan --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl --launch-by 2026-11-30T20:00:00Z --cost-usd 0.07 --release emr-spark-8.2.0 --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/p15-draft-retire.tfvars
```

Start it by 13:55 CST and after the last apply. It needs the filled retire file and an IPv4 equal to the release's.
