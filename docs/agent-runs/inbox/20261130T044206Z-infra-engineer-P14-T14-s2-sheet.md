# P14-T14 S2 re-plan sheet, release commit e300ef7 (infra-engineer, 2026-11-30)

Report: `20261130T044206Z-infra-engineer-P14-T14.md`.
This sheet is for commit `e300ef76c3cd91c7c86fecdceca6d84846e421d9` (the P14-T13 fix).
It replaces the T12 S2 sheet from its section 3 on; the T12 sections 1 and 2 stay as the
record of the failed 034d2af sitting.
Nothing here is approved, and nothing here has written to AWS.

## 0. Conventions

- `REL` is `/Users/talha/dev/ScholarChain-release`; `IN` is
  `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`; `OUT` is
  `/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14`.
- `GATE` is `docs/agent-runs/phase-14/human-gate.md`, read from `refs/heads/main`.
- Live state, read-only at 2026-11-30 04:35Z: NAT `nat-06116516f4523961f` `available`
  since 04:00:32Z; no EMR security configuration; no active EMR cluster; the state machine
  has 0 versions and 0 executions; the artifact bucket holds the 4341029 and 034d2af job
  objects and nothing under e300ef7.
- Every shell block below uses literal command words only.
  Each passed `bash -n`.

## 1. The one-step re-plan is refused; S2 now takes three applies

The work order's plan (`IN/course-hadoop-e300ef7.tfplan`) ran, and `plan.sh` refused it
after Terraform printed `Plan: 1 to add, 3 to change, 0 to destroy.`, verbatim:

```text
==> plan failed: keep pipeline starts disabled while updating shared EMR data grants
```

- That plan has no receipt, so `deploy.sh` can never apply it; it stays only as a record.
- Its four actions: create `aws_emr_security_configuration.bounded[0]`; update in place
  `aws_iam_policy.data_emr`, `aws_iam_role_policy.pipeline_emr[0]` and
  `aws_sfn_state_machine.bounded`.
- The third update was not expected: the failed apply landed both IAM policies pinned to
  the 034d2af keys, so moving the revision to e300ef7 rewrites both.
- `phase12_ops.py:522-528` (`inspect_plan`): when `aws_iam_policy.data_emr` updates and
  `aws_iam_role_policy.pipeline_emr[0]` already exists, the plan must set
  `pipeline_accepts_new_runs = false`; it then marks the receipt `emrDataFence`.
- `phase12_ops.py:700-707` (`deploy`): a fenced plan runs `nat_drain_observation`
  (`:1122-1174`) before the apply, and that check reads live state: a disabled-only
  definition and the `DenyHistoricalWorkflowClusterStarts` statement in the live
  `run-and-terminate-course-emr` policy.
- The live policy came from the enabled 034d2af plan (`workflow_access.tf:127`, the deny
  exists only while starts are disabled), so a fenced plan made now fails that check.
- The path the scripts allow, without a script or Terraform edit:
  - A (now): revision stays 034d2af, starts disabled. `data_emr` does not move, so no
    fence; the apply adds the deny, creates the fixed security configuration and keeps
    the definition disabled.
  - B (after A): revision e300ef7, starts disabled. The fence holds, and the drain check
    passes on what A landed; `data_emr` and the pipeline policy move to e300ef7.
  - C (after B): revision e300ef7, starts enabled. `data_emr` no longer moves; the
    definition is enabled and published.
- Each plan can only be made after the one before it is applied: a saved plan goes stale
  when the state changes. So each step is its own plan, gate and apply.
- Not done here (the work order forbids edits): a `phase12_ops.py` change that would
  accept a machine with no published version and a disabled definition as drained,
  which would fold A, B and C into one plan.
  That is infra-engineer work with a review, and NAT keeps billing while it runs.

## 2. Why staging runs again (from the scripts at e300ef7)

- `phase12_ops.py:1029-1030` (`pipeline_binding`) requires `bounded_pipeline.revision`
  to equal the clean HEAD at the step C workflow capture and at the S3 run, so steps B and
  C must say e300ef7.
- `emr.tf:160` and `workflow.tf:117` derive every asset key from that revision
  (`releases/<revision>/jobs/...`); `CheckReleaseArtifacts` HEADs those keys first in the
  S3 run and fails with `PinnedReleaseAssetUnavailable` (`workflow.tf:429`) when one is
  missing.
- `phase12_ops.py:2206` builds `artifactPrefix` from the commit, and `approved_staging`
  (`:2241-2272`) requires `APPROVED-STAGING-COMMIT` to equal HEAD.
- Missing under `releases/e300ef76c3cd91c7c86fecdceca6d84846e421d9/jobs/`: all four,
  `hadoopJar`, `publisher`, `ops` and `sparkJar` (read-only list at 04:35Z).
  The DBLP sample key has no commit in it and stays `EXISTING`.
- Dry run done in T14: `IN/hadoop-stage-manifest-e300ef7.json`, SHA-256
  `2172b491f83e366454475479315499f084327f80b187911736d9c8f7ff3b89a1`, schema 3, five
  objects, checkout ID unchanged.
  All five digests (bytes, SHA-256, Base64 checksum, sample ETag) equal the 034d2af
  manifest; only `commit`, `artifactPrefix` and the four keys moved.
- New attempt ID `p14-stage-4`: the shared staging state holds `attempt-p14-stage-2.json`
  and `attempt-p14-stage-3.json`, and no `p14-stage-4` claim.
- Staging rides on gate A because it has no hourly cost and step B is the first to grant
  the e300ef7 keys.

## 3. The plans

### Step A (done in T14, $0.00)

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/plan.sh --environment course --account 762197749394 \
  --profile scholarchain-project --operation foundation \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-e300ef7-a.tfvars \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-e300ef7-a.tfplan \
  --cost-usd 0.05
```

- `IN/course-hadoop-e300ef7-a.tfvars`, SHA-256
  `33115ee1ac0711f2a86da10366db03c4255b86c2f8fced7d614aa50dc7f417ed` (receipt
  `variablesSha256`): the T12 values unchanged, plus `pipeline_accepts_new_runs = false`.
- Receipt `IN/course-hadoop-e300ef7-a.tfplan.receipt.json`: planSha256
  `002acf03e8c9946d062d59d4bb26a8852dfd5d5b8dadb551752dd7d2863a00a5` (equals
  `shasum -a 256`), commit e300ef7, cost `0.05`, 1 create, 2 update, 0 delete, no
  `emrDataFence`, no `pipelineVersioned`.
- `terraform show -json`: 1 create, 2 update, 178 no-op; no delete, no replace.

| Address | Action | What changes |
|---|---|---|
| `aws_emr_security_configuration.bounded[0]` | create | `scholarchain-course-bounded-v1`, IMDS version 2 and hop limit 1 |
| `aws_iam_role_policy.pipeline_emr[0]` | update in place | adds only `DenyHistoricalWorkflowClusterStarts` (RunJobFlow, `*`); no statement removed or changed |
| `aws_sfn_state_machine.bounded` | update in place | `publish` false to true; still 1 state `PipelineDisabled` (Fail), its error `NoApprovedPipelineConfiguration` to `PipelineStartsDisabled`, timeout 2700 to 3420 |

- A publishes version 1 of the disabled definition, so the step C version is `:2`.
- `aws_iam_policy.data_emr`, the NAT, its EIP, both KMS keys and aliases and all seven
  `aws_s3_bucket.lake` are no-op; no `aws_neptune_`, `aws_lb`, `aws_ecs_service` or
  `aws_kms_grant` line.

### Steps B and C (infra-engineer, each only after the step before it is applied)

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/plan.sh --environment course --account 762197749394 \
  --profile scholarchain-project --operation foundation \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-e300ef7-b.tfvars \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-e300ef7-b.tfplan \
  --cost-usd 0.05
```

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/plan.sh --environment course --account 762197749394 \
  --profile scholarchain-project --operation foundation \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-e300ef7-c.tfvars \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-e300ef7-c.tfplan \
  --cost-usd 0.70
```

- B tfvars SHA-256 `a0a6bd5a67e15a8cda11fb04b4d5673e5a85128801f23c514a7344d8e01981d7`;
  C tfvars SHA-256 `656c495c2b273da873ed8316316b8adbf661aea5123d7963ab8f6c9d4e728198`.
  C is the T12 values with only the revision moved; B is C plus the starts switch.
- Expected B: 0 add, 2 update (`aws_iam_policy.data_emr`,
  `aws_iam_role_policy.pipeline_emr[0]`), receipt `emrDataFence` true.
- Expected C: 0 add, 2 update (`aws_sfn_state_machine.bounded` to `StartAt`
  `ValidateRequest`, `aws_iam_role_policy.pipeline_emr[0]` without the deny), receipt
  `pipelineVersioned`.
- Each gets its own sheet with its SHA; those are predictions from the code, not plans.

## 4. Cost (how it is reached)

- Already spent by the failed S2: staging $0.01, NAT $0.045 and its public IPv4 $0.005 for
  the 04:00Z hour (billed by the started hour), the EMR EBS key about $0.001: $0.06.
  Budget for gate A: 24.89 minus 0.06 = 24.83.
- A, $0.05: NAT and IPv4 for the next hour (A apply, B plan, B gate); the configuration,
  the IAM change and the version publish are free.
- B, $0.05: the same, for the hour of the B apply, C plan and C gate.
- C, $0.70 (the T12 basis, restarted from the C apply): EMR 2 x m5.xlarge at $0.240 an
  hour each for up to 0.95 h, $0.46; NAT and IPv4 for 1.5 h, $0.08; the EMR EBS key
  prorated to Dec 2, $0.07; the EMR-managed CA certificate secret in Secrets Manager
  ($0.40 a month prorated, new with T13), $0.03; EBS, transitions and logs, $0.01.
  Sum $0.65; $0.70 keeps a margin for a slow gate.
- Staging, $0.01 (four PUTs and about 22 MB stored).
- New S2 spend from here: $0.81 (A 0.05, B 0.05, C 0.70, staging 0.01); with the $0.06
  spent, S2 is $0.87 against the $0.71 planned.
- A slower path bills NAT at about $0.05 for every further started hour.

## 5. Human: the exact gate A content (replaces the whole file)

What reads it: `deploy.sh` (`approvals`, `phase12_ops.py:250-264`) the first five lines;
staging (`approved_staging`) the eleven staging lines; nothing reads the three archive
lines, which stay as the signed S1 record.
`COST-ESTIMATE-USD` must equal the receipt's `0.05`; each field appears once.

```text
# Phase 14 human gate

## S2 re-plan, step A of three: EMR data fence and staging at e300ef7

The S2 apply at 034d2af failed part way (26 of 27 creates; the security configuration and
the state machine update did not land). Step A keeps starts disabled; B and C follow.

APPROVED-COMMIT: e300ef76c3cd91c7c86fecdceca6d84846e421d9
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: 002acf03e8c9946d062d59d4bb26a8852dfd5d5b8dadb551752dd7d2863a00a5
COST-ESTIMATE-USD: 0.05
BUDGET-REMAINING-USD: 24.83
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: e300ef76c3cd91c7c86fecdceca6d84846e421d9
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: 2172b491f83e366454475479315499f084327f80b187911736d9c8f7ff3b89a1
APPROVED-STAGING-ATTEMPT-ID: p14-stage-4
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.78
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
```

- `BUDGET-REMAINING-USD` 24.83: section 4; the human may write the billed figure instead,
  and each cost must stay at or under it.
- `STAGING-BUDGET-REMAINING-USD` 24.78 is the budget line minus `COST-ESTIMATE-USD` (the
  T9 convention); if the budget line changes, write the same difference.
- Gates B and C replace only the first five lines; the staging and archive lines stay.

## 6. Human: commit gate A on main

```sh
cd /Users/talha/dev/ScholarChain
git switch main
git status --porcelain --untracked-files=all
vi docs/agent-runs/phase-14/human-gate.md
grep -n '<' docs/agent-runs/phase-14/human-gate.md
grep -c '^APPROVED-PLAN-SHA256: 002acf03e8c9946d062d59d4bb26a8852dfd5d5b8dadb551752dd7d2863a00a5$' docs/agent-runs/phase-14/human-gate.md
grep -c 'e300ef76c3cd91c7c86fecdceca6d84846e421d9' docs/agent-runs/phase-14/human-gate.md
grep -c '43410296af148b364a8bb6b25bc6bef1de355f4f' docs/agent-runs/phase-14/human-gate.md
grep -c '034d2afe5b1e0601ff294abe4d497c579b7909bd' docs/agent-runs/phase-14/human-gate.md
python3 -I -c 'import collections,re,sys
c=collections.Counter(m[1] for m in (re.match(r"([A-Z0-9-]+): ", l) for l in open(sys.argv[1])) if m)
d=[k for k,v in c.items() if v>1]; print("fields",len(c),"duplicates",d); sys.exit(1 if d else 0)' \
  docs/agent-runs/phase-14/human-gate.md
git add -- docs/agent-runs/phase-14/human-gate.md
git commit -m 'docs(phase-14): sign S2 step A for e300ef7' \
  -m 'phase 14, human gate S2 step A: EMR data fence and staging at the IMDS fix'
git show refs/heads/main:docs/agent-runs/phase-14/human-gate.md | head -12
```

- Stop if: `status` prints anything before the edit, the first `grep` prints a line, the
  counts are not `1`, `2`, `1`, `0` in that order, or the last check does not print
  `fields 19 duplicates []`.

## 7. deploy-engineer, gate A (in this order, each block in a fresh shell)

Preflight (read-only):

```sh
git -C /Users/talha/dev/ScholarChain-release rev-parse HEAD
git -C /Users/talha/dev/ScholarChain-release status --porcelain --untracked-files=all
git -C /Users/talha/dev/ScholarChain-release show refs/heads/main:docs/agent-runs/phase-14/human-gate.md
shasum -a 256 /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-e300ef7-a.tfplan
shasum -a 256 /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/hadoop-stage-manifest-e300ef7.json
aws sts get-caller-identity --profile scholarchain-project --query Account --output text
```

- Stop if: HEAD is not `e300ef76c3cd91c7c86fecdceca6d84846e421d9`, `status` prints
  anything, the gate differs from section 5, the plan is not `002acf03...2863a00a5`, the
  manifest is not `2172b491...7ff3b89a1`, or the account is not `762197749394`.

Staging upload (four PUTs, $0.01):

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/run-bounded-pipeline.sh --stage --upload --environment course \
  --account 762197749394 --profile scholarchain-project \
  --manifest /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/hadoop-stage-manifest-e300ef7.json \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/stage-e300ef7.json
```

```sh
python3 -I -c 'import json,sys; r=json.load(open(sys.argv[1]))
print(r["status"], r["mode"], r["putAttempts"], r["attemptId"], r["commit"])
print([(o["objectId"], o["disposition"]) for o in r["objects"]])' \
  /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/stage-e300ef7.json
```

- Stop if: exit is not 0, or the receipt is not `VERIFIED UPLOAD 4 p14-stage-4 e300ef7...`
  with `sample` `EXISTING` and the four others `CREATED`.
  A missing PUT needs a new attempt ID in the gate (a human edit and commit);
  `--resume` with a new receipt path (`OUT/stage-e300ef7-resume-1.json`) is read-only and
  is the only retry without one.

Step A apply:

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/deploy.sh --environment course --account 762197749394 \
  --profile scholarchain-project \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-e300ef7-a.tfplan \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-e300ef7-a.json
```

- Logs, if kept: `OUT/hadoop-e300ef7-a.log` and `OUT/hadoop-e300ef7-a.nocolor.log`.
- Expected: `Apply complete! Resources: 1 added, 2 changed, 0 destroyed.`; receipt
  `status` `APPLIED` (no workflow capture in this step).

Post-apply checks (read-only):

```sh
python3 -I -c 'import json,sys; r=json.load(open(sys.argv[1]))
print(r["status"], r["commit"], r["planSha256"])' \
  /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-e300ef7-a.json
aws emr list-security-configurations --region us-east-2 --profile scholarchain-project \
  --no-cli-pager --query 'SecurityConfigurations[].Name' --output text
aws stepfunctions list-state-machine-versions --region us-east-2 \
  --profile scholarchain-project --no-cli-pager \
  --state-machine-arn arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline \
  --query 'stateMachineVersions[].stateMachineVersionArn' --output text
aws stepfunctions describe-state-machine --region us-east-2 \
  --profile scholarchain-project --no-cli-pager \
  --state-machine-arn arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline \
  --query definition --output text
aws iam get-role-policy --role-name scholarchain-course-bounded-pipeline \
  --policy-name run-and-terminate-course-emr --profile scholarchain-project \
  --no-cli-pager --query 'PolicyDocument.Statement[].Sid' --output text
aws ec2 describe-nat-gateways --region us-east-2 --profile scholarchain-project \
  --no-cli-pager --filter Name=state,Values=pending,available,failed \
  --query 'NatGateways[].[NatGatewayId,State]' --output text
aws emr list-clusters --active --region us-east-2 --profile scholarchain-project \
  --no-cli-pager --query 'Clusters[].[Id,Name]' --output text
```

- Stop if: the receipt is not `APPLIED` at e300ef7 and `002acf03...`; the configuration
  list is not exactly `scholarchain-course-bounded-v1`; the versions are not exactly one
  ARN ending in `:1`; the definition is not one `PipelineDisabled` Fail state with error
  `PipelineStartsDisabled`; the Sids lack `DenyHistoricalWorkflowClusterStarts`; NAT is
  not one gateway `available`; any EMR cluster is active.
- Then report; infra-engineer makes the step B plan (section 3).

## 8. Stop conditions for S2, in one place

- Plans (A, B, C): any delete or replace; any `aws_kms_`, `aws_nat_gateway`, `aws_eip`,
  `aws_neptune_`, `aws_lb`, `aws_ecs_service`, `aws_s3_bucket` or `aws_kms_grant` line
  other than no-op; any action list other than section 3 states; no `planSha256`.
- Gate: a `<` left, a duplicate field, a count other than section 6 states.
- Staging: not `VERIFIED` with four `CREATED` and the sample `EXISTING`.
- Deploy A: not `APPLIED`; a stale-plan refusal; a count other than 1 added, 2 changed,
  0 destroyed; another `CreateSecurityConfiguration` error.
- Deploy B: any `DRAIN_RETRY` or `DRAIN_UNKNOWN` status (the fence check before the
  apply), or a count other than 0 added, 2 changed, 0 destroyed.
- Deploy C: not `WORKFLOW_VERIFIED`; a version ARN not ending in `:2`; an
  `UpdateStateMachine` error (the enabled JSONata definition has never reached the
  service; T13 RISKS).
- Any new spend beyond section 4, any write outside the plan, or an expired session
  mid-step: stop, keep every receipt, and report; never re-sign or rerun an upload by hand.

## 9. What S3 needs from S2

- `OUT/hadoop-e300ef7-c.json` with `status` `WORKFLOW_VERIFIED`, its SHA-256 and its
  `workflow.versionArn` (expected to end in `:2`).
- `OUT/stage-e300ef7.json` `VERIFIED`: the four e300ef7 objects the workflow HEADs first.
- `IN/course-hadoop-e300ef7-c.tfplan` unchanged (S3 hashes it against
  `APPROVED-PLAN-SHA256`), so the five gate C lines stay through S3.
- The human adds these seven lines below the gate C lines and commits on main; the two
  values with `<...>` come from the C receipt and are filled before the section 6
  `grep '<'` check, which must then print nothing:

```text
APPROVED-RUN-ID: p14-hadoop-1
APPROVED-AWS-ACCOUNT: 762197749394
APPROVED-AWS-PROFILE: scholarchain-project
APPROVED-STATE-MACHINE-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline
APPROVED-STATE-MACHINE-VERSION-ARN: <workflow.versionArn in OUT/hadoop-e300ef7-c.json>
APPROVED-DEPLOYMENT-RECEIPT-SHA256: <shasum -a 256 of OUT/hadoop-e300ef7-c.json>
APPROVED-RUN-LIMIT-USD: 0.70
```

- `APPROVED-RUN-LIMIT-USD` 0.70: `approved_run` (`phase12_ops.py:309-352`) needs the
  gate C estimate (0.70) at or under the limit at or under `BUDGET-REMAINING-USD`
  (24.73 by section 4).
- `p14-hadoop-1` is unused: the machine has run no execution (read-only list at 04:35Z).
- deploy-engineer, S3 run:

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/run-bounded-pipeline.sh --environment course --account 762197749394 \
  --profile scholarchain-project --human-gate docs/agent-runs/phase-14/human-gate.md \
  --state-machine-arn arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline \
  --run-id p14-hadoop-1 \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-e300ef7-c.tfplan \
  --deployment-receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-e300ef7-c.json \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-run-e300ef7.json \
  --wait-seconds 3900
```

- 3900 is the most this binding allows (`executionSeconds` 3420 plus 480 readback).
- Stop if: not `SUCCEEDED` with the verified readback (264 J09 rows, 0 rejected, 107 pairs)
  and `clusterTermination.state` `TERMINATED`.
  A poll timeout is resumed with `--resume` and a new receipt path
  (`OUT/hadoop-run-e300ef7-resume-1.json`); it never starts a second run.
- After S3 the NAT gateway, its address, the EMR EBS key and the certificate secret keep
  billing until S4 or a NAT-off sitting.

## 10. S3 EMR evidence download (read-only, after the S3 run receipt exists)

Small files for committing as evidence: EMR cluster and step descriptions, the Hadoop
counters, run manifests, stage receipts, driver result, publication index and seal, and the
step logs, both `syslog.gz` and `stderr.gz` for every step.
Cost is a few dozen GET and LIST requests and well under 1 MB of transfer, under $0.001.
EMR copies the step logs to S3 at termination; if the two `find` counts print `0`, wait
five minutes and rerun only the `aws s3 sync` line for `steps/` (sync is idempotent).

```sh
set -euo pipefail
ev=/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/p14-hadoop-1-evidence
mkdir "$ev"
cid="$(python3 -I -c 'import json,sys; r=json.load(open(sys.argv[1]))
assert r["runId"] == "p14-hadoop-1" and r["status"] == "SUCCEEDED", r["status"]
print(r["output"]["clusterId"])' \
  /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-run-e300ef7.json)"
[[ "$cid" =~ ^j-[A-Za-z0-9]+$ ]]
printf '%s\n' "$cid" > "$ev/cluster-id.txt"
aws emr describe-cluster --cluster-id "$cid" --region us-east-2 \
  --profile scholarchain-project --no-cli-pager > "$ev/emr-describe-cluster.json"
aws emr list-steps --cluster-id "$cid" --region us-east-2 \
  --profile scholarchain-project --no-cli-pager > "$ev/emr-list-steps.json"
aws s3 sync s3://scholarchain-course-762197749394-us-east-2-curated/pipeline-work/p14-hadoop-1/hadoop/ \
  "$ev/hadoop-publication/" --exclude '*' --include '*.json' --include '*_SUCCESS' \
  --region us-east-2 --profile scholarchain-project --no-cli-pager
aws s3 ls "s3://scholarchain-course-762197749394-us-east-2-log/emr/$cid/" --recursive \
  --summarize --region us-east-2 --profile scholarchain-project --no-cli-pager \
  > "$ev/emr-log-listing.txt"
aws s3 sync "s3://scholarchain-course-762197749394-us-east-2-log/emr/$cid/steps/" \
  "$ev/emr-logs/steps/" --exclude '*' --include '*/syslog.gz' --include '*/stderr.gz' \
  --include '*/stdout.gz' --include '*/controller.gz' \
  --region us-east-2 --profile scholarchain-project --no-cli-pager
find "$ev/emr-logs/steps" -name syslog.gz | wc -l
find "$ev/emr-logs/steps" -name stderr.gz | wc -l
for f in "$ev"/emr-logs/steps/*/syslog.gz "$ev"/emr-logs/steps/*/stderr.gz; do
  printf '%s counter blocks in %s\n' "$(gzip -dc "$f" | grep -c 'Counters: ' || true)" "${f#"$ev"/}"
done | tee "$ev/counter-blocks.txt"
python3 -I -c 'import hashlib,pathlib,sys; root=pathlib.Path(sys.argv[1])
files=sorted(p for p in root.rglob("*") if p.is_file() and p.name != "SHA256SUMS")
lines=[hashlib.sha256(p.read_bytes()).hexdigest()+"  "+str(p.relative_to(root)) for p in files]
(root/"SHA256SUMS").write_text("\n".join(lines)+"\n"); print(len(files),"files")' "$ev"
grep -c '_counters.json' "$ev/SHA256SUMS"
tail -2 "$ev/emr-log-listing.txt"
```

- Expected: 4 `_counters.json` files (one per job: J01, J07, J08, J09); one `syslog.gz`
  and one `stderr.gz` per step, with the two `find` counts equal to the step count in
  `emr-list-steps.json`; `counter-blocks.txt` shows a nonzero count for each job step in
  one of the two files (the Hadoop client may print counters to either).
- The listing's `Total Size` shows the whole EMR log prefix; the YARN container logs under
  `containers/` stay in S3 unless the human asks for them.
- No secret value reaches EMR; still, review the files before committing.
- Committing: documentation-engineer copies `p14-hadoop-1-evidence/` unchanged into the
  phase 14 folder at the milestone; no other agent writes a phase folder.
