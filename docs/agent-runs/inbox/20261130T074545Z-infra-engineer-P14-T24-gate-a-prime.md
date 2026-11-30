# P14-T24 gate A' sheet: starts off at bd2e574, EMR trust and tag fix, staging (infra-engineer)

Report: `20261130T074545Z-infra-engineer-P14-T24.md`.
Commit `bd2e574e5354e8332bb244e5ffde41ab59510bb6` throughout.
Nothing here is approved, and nothing here has written to AWS.
`IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`.

## 1. Plan A'

- Plan: `IN/course-hadoop-bd2e574-a.tfplan`, planSha256
  `acca4e4bc3a62961c3b297f6772d6c4cad999d8bb255e9ba2bf05490ad404ba8`; the receipt and
  `shasum -a 256` agree.
- Tfvars: `IN/course-hadoop-bd2e574-a.tfvars`, SHA-256
  `e9de891466f8de0c1d6ad92a7006a1a7be3d67c1b5aef449013cfdbd5ba27d4b` (the receipt's
  variablesSha256).
  It is `course-hadoop-bcafbc8-c-fetch.tfvars` with a new header and
  `pipeline_accepts_new_runs = false`; every other value, `course_corpus_fetch` included,
  is unchanged.
- `Plan: 0 to add, 3 to change, 0 to destroy.`; `show -json`: 3 updates, 183 no-ops.

| Address | Action |
|---|---|
| `aws_iam_role.emr_service[0]` | update: trust `aws:SourceArn` `...:cluster/*` to `...:*` |
| `aws_iam_role_policy.pipeline_emr[0]` | update: launch tag key and value added to both RunJobFlow tag conditions; `DenyHistoricalWorkflowClusterStarts` added |
| `aws_sfn_state_machine.bounded` | update: `StartAt` `ValidateRequest` to `PipelineDisabled` |

- Output `pipeline_state_machine_version_arn` changes from `:2` (known after apply).
- Receipt summary: no `emrDataFence` (the revision stays bcafbc8, so
  `aws_iam_policy.data_emr` is a no-op), no `pipelineVersioned`, `high_cost` and
  `stateful` empty, IAM lists the two updates above.
- Stateful replacements: none. Deletes: none.

## 2. Staging at bd2e574

- Manifest: `IN/hadoop-stage-manifest-bd2e574.json`, SHA-256
  `b2ec9eefbd7a29579e2b14791a64edb15c7e616728ae4729a274ef3e6acc7e88` (dry run, local
  only).
- The four new keys are under `releases/bd2e574.../jobs/`; a read-only listing found none
  there at 07:28Z.
- The Hadoop JAR, publisher and ops checksums equal the bcafbc8 ones in the tfvars, so B'
  moves only the revision and the binding.
- The sample is not in the PUT scope: it already exists at the same key since S2.
  If it is missing, the upload refuses with "missing staging objects exceed the approved
  PUT scope" and writes nothing.

## 3. Cost

- A' plan: $0.05 (NAT and IPv4 about one hour until C'; the updates themselves are free).
- Staging: $0.01 (four PUTs, about 22 MB stored to Dec 2).
- Budget basis: 24.71 minus about 0.01 billed since = 24.70.
  After A' and staging: 24.64.

## 4. Gate content (replaces the whole phase 14 file)

The S3 run lines (`APPROVED-RUN-ID` through `APPROVED-DEPLOYMENT-RECEIPT-SHA256`) are
dropped: A' starts no run.
The archive preflight lines are carried unchanged.

```text
# Phase 14 human gate

## S2 step A' of three: pipeline starts off at bd2e574, EMR service role trust and launch tag

The S3 run p14-hadoop-1 failed at EMR validation with 0 instance hours. Step A' disables
new starts, widens the EMR service role trust to the documented scope and adds the
for-use-with-amazon-emr-managed-policies launch tag; then staging writes the bd2e574 release
objects. Step B' moves the revision under the fence; step C' enables starts.

APPROVED-COMMIT: bd2e574e5354e8332bb244e5ffde41ab59510bb6
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: acca4e4bc3a62961c3b297f6772d6c4cad999d8bb255e9ba2bf05490ad404ba8
COST-ESTIMATE-USD: 0.05
BUDGET-REMAINING-USD: 24.70
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: bd2e574e5354e8332bb244e5ffde41ab59510bb6
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: b2ec9eefbd7a29579e2b14791a64edb15c7e616728ae4729a274ef3e6acc7e88
APPROVED-STAGING-ATTEMPT-ID: p14-stage-6
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.65
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
```

## 5. Order after the human commits the gate on main

1. deploy-engineer applies A' with `scripts/deploy.sh` from `REL` at bd2e574 (no
   `--drain-receipt`; no fence in this plan).
2. deploy-engineer stages with `bash scripts/run-bounded-pipeline.sh --stage --upload`,
   `--manifest IN/hadoop-stage-manifest-bd2e574.json`, the phase 14 gate and a new
   receipt; staging state lives under REL's git common dir, where this dry run cached the
   JARs.
3. infra-engineer plans B' only after both receipts exist, because the A' apply makes any
   earlier plan stale.
