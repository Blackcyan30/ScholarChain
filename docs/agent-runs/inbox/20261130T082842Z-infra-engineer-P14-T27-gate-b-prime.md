# P14-T27 gate B' sheet: the 100k binding under the fence at afba930 (infra-engineer)

Report: `20261130T082842Z-infra-engineer-P14-T27.md`.
This sheet replaces the P14-T25 gate-b-prime template.
Commit `afba930bf5d95a2edd28abf36cba074101afaa18` throughout; it is an ancestor of main.
Nothing here is approved, and nothing here has written to AWS.
`IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`.

## 1. Plan B'

- Plan: `IN/course-hadoop-afba930-b.tfplan`, planSha256
  `cd79461a1dfe00ab8db7700f31459071a0c6c2c472fa357f901a79e8da6e382e`; the receipt and
  `shasum -a 256` agree.
- Tfvars: `IN/course-hadoop-afba930-b.tfvars`, SHA-256
  `cc4d9f2c74060a9b359a4b37892e470c35e8019e97f5218c2a1f4e79663e02fd` (the receipt's
  variablesSha256).
  It is the A' file with `bounded_pipeline` moved to afba930 and bound to
  `p15-fetch-100k-1`: `run_size` integrated, the 100k key, `source_etag`
  `f391471aef14ef92c062ce90885b15b8` (the human's head-object, without quotes),
  `snapshot_label` `2026-11-01`, sha `5696daa8...e1b34b`, `input_max_bytes` 104857600, and the
  producer manifest copied unchanged (`source_sha256` is the UNVERIFIED sentinel).
  `course_corpus_fetch` and `pipeline_accepts_new_runs = false` are unchanged.
- `Plan: 0 to add, 3 to change, 0 to destroy.`; `show -json`: 3 updates, 183 no-ops.

| Address | Action |
|---|---|
| `aws_iam_policy.data_emr` | update: the input moves from the sample key to the 100k key; the JAR and two scripts move from `releases/bcafbc8...` to `releases/afba930...` |
| `aws_iam_role_policy.pipeline_emr[0]` | update: the same input and release keys; `DenyHistoricalWorkflowClusterStarts` stays |
| `aws_sfn_state_machine.bounded` | update: disabled definition `TimeoutSeconds` 3420 to 7200; `StartAt` stays `PipelineDisabled` |

- Output `pipeline_run_binding`: revision afba930, snapshotLabel `2026-11-01`, sourceSha256
  `5696daa8...e1b34b`, minAcceptedWorks 100000, executionSeconds 7200.
  `pipeline_state_machine_version_arn` changes from `:3` (known after apply).
- Receipt summary: `emrDataFence` true, no `pipelineVersioned`, `high_cost` and `stateful`
  empty, IAM lists the two updates above.
- Stateful replacements: none. Deletes: none.
- The fence holds: A' disabled starts (version `:3`), so the deploy-time drain observation
  reads a disabled workflow.

## 2. Staging at afba930

- Manifest: `IN/hadoop-stage-manifest-afba930.json`, SHA-256
  `abc8e15b4ada44ae4a0e67ddfcc43a8dd80b5a1e216af02211ec9447f89077ce` (dry run, local only).
- The JAR, publisher and ops checksums equal the tfvars values, which are unchanged since
  bcafbc8.
- Upload before the B' apply: the B' grants name `releases/afba930.../jobs/`, and the C'
  workflow checks those objects before any EMR work.

## 3. Cost

- B' plan: $0.05 (NAT and IPv4 about one hour until C'; the IAM and workflow updates are free).
- Staging: $0.01.
- Budget: 24.65 (A' 0.05 and p14-stage-6 0.01 already counted; no new spend since then
  except NAT time inside the A' estimate). After B' and staging: 24.59.

## 4. Gate content (replaces the whole phase 14 file)

```text
# Phase 14 human gate

## S2 step B' of three: the 100,000-work binding under the fence at afba930, starts off

A' landed: starts off on version :3, the EMR trust is the documented scope and staging
p14-stage-6 is VERIFIED. Step B' moves the revision to afba930 and binds the verified
100k subset p15-fetch-100k-1 under the EMR data fence; staging p14-stage-7 writes the
afba930 release objects first. Step C' enables starts.

APPROVED-COMMIT: afba930bf5d95a2edd28abf36cba074101afaa18
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: cd79461a1dfe00ab8db7700f31459071a0c6c2c472fa357f901a79e8da6e382e
COST-ESTIMATE-USD: 0.05
BUDGET-REMAINING-USD: 24.65
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: afba930bf5d95a2edd28abf36cba074101afaa18
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: abc8e15b4ada44ae4a0e67ddfcc43a8dd80b5a1e216af02211ec9447f89077ce
APPROVED-STAGING-ATTEMPT-ID: p14-stage-7
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.60
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
```

## 5. Order after the human commits the gate on main

1. deploy-engineer stages from REL at afba930 with `--stage --upload`,
   `--manifest IN/hadoop-stage-manifest-afba930.json`, the phase 14 gate and a new
   receipt. The JARs are cached under REL's git common dir by this dry run.
2. deploy-engineer applies B' with `scripts/deploy.sh` (the fence observation runs
   automatically; no `--drain-receipt`).
3. infra-engineer plans C' after both receipts exist.

## 6. C' and the integrated Hadoop run, at afba930

C' tfvars: the B' file with `pipeline_accepts_new_runs = false` removed; nothing else changes.
Expected: 0 to add, 2 to change (`pipeline_emr[0]` drops the deny; the workflow enables and
publishes), `pipelineVersioned` in the receipt.

Sign together with C' (all known before its apply):
- The C' plan lines: `APPROVED-COMMIT` (afba930), `APPROVED-ENVIRONMENT`,
  `APPROVED-PLAN-SHA256`, `COST-ESTIMATE-USD`, `BUDGET-REMAINING-USD`.
  As with C and S3, the C' cost carries the Hadoop stage, because the run check needs
  `COST-ESTIMATE-USD <= APPROVED-RUN-LIMIT-USD <= BUDGET-REMAINING-USD`.
  The cost is priced in the C' plan: 2 x m6g.xlarge for up to the 7200 s window, plus NAT.
- The constant run lines: `APPROVED-RUN-ID` (new, never `p14-hadoop-1`),
  `APPROVED-AWS-ACCOUNT` 762197749394, `APPROVED-AWS-PROFILE` scholarchain-project,
  `APPROVED-STATE-MACHINE-ARN`
  `arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline`,
  `APPROVED-RUN-LIMIT-USD` (at most the experiment manifest's `maxCostUsd`).
- The staging lines stay (p14-stage-7) and the archive lines stay carried.

Sign only after the C' apply:
- `APPROVED-DEPLOYMENT-RECEIPT-SHA256` and `APPROVED-STATE-MACHINE-VERSION-ARN` (the newly
  published version, read from the C' deploy receipt; B' and C' each publish one, so
  expect `:5`, but sign what the receipt shows).
- The integrated Hadoop experiment manifest (experiment-engineer), which pins the C' plan
  and deploy receipt SHAs, the binding's `sourceSha256` `5696daa8...e1b34b` and snapshot
  `2026-11-01`.
  It is committed on main under `docs/agent-runs/phase-15/approved/<runId>.json`, and its
  SHA-256 goes in the phase 15 gate as `APPROVED-EXPERIMENT-MANIFEST-SHA256`.

Off main: no longer an issue. afba930 is an ancestor of main, which meets
`course_experiment.py:164-166`.
Every later plan stays at afba930 or another commit on main.
