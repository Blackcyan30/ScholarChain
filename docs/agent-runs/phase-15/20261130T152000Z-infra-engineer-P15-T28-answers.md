# P15-T28 answers: decoupling the release, Titan throughput, Cohere, chunk size

Report: `20261130T152000Z-infra-engineer-P15-T28.md`.
This is read-only: I made only list, get and service-quotas reads in AWS, and no edits.
`IN` is the course Terraform folder `infra/terraform/environments/course`.

## A. Spark at commit X, release at a later commit Y (storage and services code only)

Yes. Y needs no EMR A, B or C round, no staging, and no data fence.
- Keep `bounded_pipeline.revision = X` in the release tfvars at Y.
  - The revision is a tfvars value, not the checkout: `data_emr` and the workflow keys are
    built from it (`IN/emr.tf:188`, `IN/workflow.tf:84, 118, 128, 154, 493, 585`).
  - With X unchanged and Y not touching Terraform workflow code, `data_emr` and the
    state machine are no-ops.
- Fence: it arms only when `aws_iam_policy.data_emr` is an update (`scripts/lib/phase12_ops.py:528-534`).
  A commit move alone does not trigger it. A'' already planned at commit 33b5690 with
  revision afba930.
- Binding check `binding["revision"] == commit` (`phase12_ops.py:1037`):
  - It runs only in `capture_workflow`, when a plan publishes a workflow version
    (`phase12_ops.py:1120-1123`), and in a pipeline run (`phase12_ops.py:2007`).
  - A release at Y publishes no version, so it does not run.
- Release side, all bound to Y:
  - `--runtime-revision` must equal HEAD (`phase12_ops.py:576`).
  - The loader descriptor `releaseRevision = var.runtime_image_git_sha` (`IN/neptune_loader.tf:333`)
    is compared with the gate's `APPROVED-COMMIT` (`scripts/lib/neptune_loader_launch.py:96, 137`).
  - Both are Y; none of them names the Spark commit.
- Spark output reaches the release only by run ID and SHAs, never by commit:
  - The view takes `run_id` and `manifest_sha256`; the loader takes
    `publication_index_sha256`, `window_run_id` and `launch_by`.
  - The ingestion manifest references the Spark run with its own commit field
    (`scripts/lib/course_window.py:145-149, 471-477`); this is the pattern
    p15-hadoop-100k-2 at afba930 already uses.
  - The window receipt must be the READY release at the manifest's commit, Y (`course_window.py:250-253`).
  - The experiment commit must be an ancestor of main (`scripts/lib/course_experiment.py:166`).
- Minimum cycle for Y:
  1. Package and push the image at Y (gate lines `APPROVED-COMMIT` Y and the image config digest).
  2. Release plan at Y, sign, apply (`deploy.sh`).
  3. Loader and ingestion as planned; the retire plan at Y.
  This is a release plan only, with no EMR plan and no staging.
- Conditions:
  - The Terraform files under `IN` that render the workflow (`workflow.tf`, `emr.tf`,
    `data_access.tf`, `workflow_access.tf`) must be identical at X and Y; otherwise the plan
    republishes the workflow and the binding check at :1037 refuses revision X.
  - Y must be on main.

## B. Titan V2 throughput levers (same model and vector space)

1. On-demand quotas, all `Adjustable False`:

| Region | rpm (L-26C560CE) | tpm (L-DE641971) |
|---|---|---|
| us-east-1 | 60 | 300,000 |
| us-east-2 | 60 | 300,000 |
| us-west-2 | 60 | 300,000 |

   Spreading over three regions would give 180 rpm, about 3x. It needs the human's ok for
   the us-east-2 rule, IAM foundation-model ARNs in two more regions
   (`IN/runtime_access.tf:20-22`), and multi-region worker code (services).
2. Batch inference (`CreateModelInvocationJob`):
   - The supported-models table lists Titan V2 single-region batch in us-east-1 and us-west-2,
     not us-east-2, and with no cross-region profile
     (docs.aws.amazon.com/bedrock/latest/userguide/batch-inference-supported.html).
     The us-east-2 quota entries exist anyway.
   - Records per job: minimum 100 (L-6F2B2616, fixed), maximum 100,000 (L-AAC5F6D6, adjustable).
   - Time: completion is not guaranteed and on-demand requests take priority; the default job
     timeout is 24 h, settable up to 168 h (capacity-limits-cost-optimization.html).
   - IAM: a service role trusted by `bedrock.amazonaws.com` with S3 read on the input and
     write on the output (plus KMS), and `iam:PassRole` plus `bedrock:CreateModelInvocationJob`
     for the caller.
   - Batch has its own job and record quotas. I found no statement that it draws on the 60 rpm.
   - Verdict: not usable for today's window.
3. Titan V2 has no inference profile (`list-inference-profiles`: none; inference type
   `ON_DEMAND` only), and rpm and tpm are not adjustable. The only adjustable Titan quota is
   provisioned model units, 0 (L-1074C53D, adjustable): provisioned throughput is a paid
   commitment, not priced here.

## C. Cohere Embed (batch per call)

- v3 is not in us-east-2: it is listed only in us-east-1 on-demand, with no US profile seen
  from us-east-2.
- v4 `cohere.embed-v4:0` is ACTIVE in us-east-2 only through an inference profile:
  `us.cohere.embed-v4:0` (us-east-1, us-east-2, us-west-2) or `global.cohere.embed-v4:0`.
- Quotas in us-east-2:

| Quota | Value | Adjustable |
|---|---|---|
| Cross-region rpm (L-EB8C1F30) | 20 | False |
| Cross-region tpm (L-4C3F0FE6) | 300,000 | True |
| Tokens per day (L-F1BB08BB), doubled for cross-region | 8.1 M, so 16.2 M | False |
| Global rpm (L-7089DC7D) | 20 | True |
| Global tpm (L-02DFBB76) | 300,000 | True |
| Global tokens per day (L-795ADAB0) | 16.2 M | False |

- Access: `get-foundation-model-availability` shows the agreement `NOT_AVAILABLE` (authorized,
  entitlement and region available).
  A human with `aws-marketplace:Subscribe` runs `bedrock create-foundation-model-agreement`
  with the listed offer, then waits for `AVAILABLE`, usually minutes.
- Dimension: v4 returns 256, 512, 1024 or 1536, so `output_dimension` 1024 matches the index
  (`IN/data.tf:59-66`, `vector_dimension` 1024; validation text names Titan only).
- Price (offer rate card, `USE2_InputTokenCount`): $0.12 per 1M input tokens.
  For 10,500 chunks at 600 to 1,000 tokens (P15-T10 basis), 6.3 to 10.5 M tokens cost $0.76 to
  $1.26, against $0.13 to $0.21 for Titan.
- Time: tokens bind, not requests (20 rpm x 96 texts = 1,920 texts a minute).
  6.3 to 10.5 M / 300k tpm is about 21 to 35 min, against about 216 min for Titan.
  One run fits the 16.2 M daily cap; a full rerun the same day may not.
- Catches:
  - Queries must embed with the same model. 20 rpm is the whole account budget for
    queries and ingestion, against Titan's 60, which hurts D and E.
  - The vector space changes, so every existing vector is re-embedded.
- Changes needed:
  - Code: storage (a new batch embedder with `input_type` document or query), the services
    worker and query paths.
  - Terraform: `IN/runtime_variables.tf:193-197` (Titan-only pin), `:185, :224, :333-337`
    (inference profiles refused by design), `IN/runtime_access.tf:15-23` (needs the profile
    ARN `arn:aws:bedrock:us-east-2:762197749394:inference-profile/us.cohere.embed-v4:0` plus
    the foundation-model ARNs in us-east-1, us-east-2 and us-west-2), the 55 rpm ceiling
    `IN/runtime.tf:60-64, 189-190`, `IN/observability.tf:130`.
  - That is a reviewed design change across three owners.

## D. Longest chunk

- No 100k export exists: p15-spark-100k-1 published nothing. I did not read any data to the Mac.
- Enforced caps: the worker refuses a text over 8192 UTF-8 bytes
  (`modules/storage/src/main/scala/scholarchain/storage/embeddings/EmbeddingBatch.scala:92`
  with `maxTextBytes = 8192` at
  `modules/services/src/main/scala/scholarchain/services/runtime/ProductionRuntime.scala:200`).
  The Titan embedder has the same 8192 bytes (`BedrockTitanEmbedder.scala:29`, at most 50000).
- Spark bounds a vector job line at 8 MiB only (`modules/spark/src/main/scala/scholarchain/spark/LoadArtifacts.scala:93-106`).
