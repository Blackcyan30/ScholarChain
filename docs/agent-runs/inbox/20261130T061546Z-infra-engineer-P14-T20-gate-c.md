# P14-T20 gate C sheet: starts on, corpus fetch, image push, S3 (infra-engineer)

Report: `20261130T061546Z-infra-engineer-P14-T20.md`.
Commit `bcafbc85a4f7fab10bf097dd268b4425a64b0c6f` throughout.
This sheet replaces the T17 sheet section 8 and the T14 sections 9 and 10.
Nothing here is approved, and nothing here has written to AWS.

INCOMPLETE: the fetch plan C has no SHA-256 yet.
The AWS session expired during it (`==> plan failed: AWS CLI returned ExpiredToken`,
06:13Z), and no `.tfplan` was written.
After the human logs in, infra-engineer reruns section 2 and writes an addendum with the
SHA, counts and every address.
Until then `APPROVED-PLAN-SHA256` stays a `<...>` placeholder, and the section 5 check
refuses it.

## 0. Conventions

- `REL` is `/Users/talha/dev/ScholarChain-release`; `IN` is
  `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`; `OUT` is
  `/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14`.
- Live state, read-only at 06:11Z: no CodeBuild project, no
  `scholarchain-course-corpus-fetch` role, no `/scholarchain/course/codebuild` log group,
  nothing under `raw/dblp-subset/` or `artifact/corpus-fetch/`; the ECR repository
  `scholarchain-course-runtime` exists and is `IMMUTABLE`.
- No `REL/scripts/target/release/bcafbc8.../package.json` exists, so the image is not
  built yet.
- Every shell block uses literal command words only; each passed `bash -n`.

## 1. Plain plan C: superseded, never sign it

- `IN/course-hadoop-bcafbc8-c.tfplan`: planSha256
  `8bee82e9ed0ee29fd5831a105cadd64fd5c16ec8e5659cb2074237c2072e2801` (receipt and
  `shasum` agree), variablesSha256 `4b825486...9f61fc16`, cost `0.70`.
- `Plan: 0 to add, 2 to change, 0 to destroy.`; `show -json`: 2 updates, 180 no-ops.
- `aws_sfn_state_machine.bounded`: only `definition` changes, `StartAt` `ValidateRequest`,
  21 states, `publish` true; output `pipeline_state_machine_version_arn` changes (`:2`).
- `aws_iam_role_policy.pipeline_emr[0]`: drops only `DenyHistoricalWorkflowClusterStarts`.
- Receipt: `pipelineVersioned` with definitionSha256 `0cda874b...68ef35d2`, no
  `emrDataFence`, `high_cost` and `stateful` empty.
- This matches the T17 prediction exactly.
  The human then asked for the fetch, so this plan is superseded: never sign it.

## 2. Fetch plan C (to run after the AWS login)

`IN/course-hadoop-bcafbc8-c-fetch.tfvars`, SHA-256
`c5c357b5157dd824474e5d49ea3fc8abd902b8414f1167e1f0d18406e38e5ed0`, passed
`terraform fmt -check`.
It is the C file with a new header and this block added; nothing else changes:

```text
course_corpus_fetch = {
  revision   = "bcafbc85a4f7fab10bf097dd268b4425a64b0c6f"
  bounds     = ["integrated-100k"]
  expires_at = "2026-11-30T18:00:00Z"
}
```

- `revision`: `check_project` (`corpus_fetch.py:117`) needs the live
  `SCHOLARCHAIN_REVISION` to equal the clean HEAD that runs the fetch, which is `REL` at
  bcafbc8.
- `bounds`: option 1 needs only `integrated-100k`.
  `burst-250k` can be added later as an in-place update in any later plan of this state.
- `expires_at` 18:00Z (noon CST): it covers the fetch beside S3 and two refusals.
  After it the grants lapse and the job is inert; a later plan can move it in place.

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/plan.sh --environment course --account 762197749394 \
  --profile scholarchain-project --operation foundation \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-bcafbc8-c-fetch.tfvars \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-bcafbc8-c-fetch.tfplan \
  --cost-usd 0.70
```

Expected, from the code: `Plan: 4 to add, 2 to change, 0 to destroy.`

| Address | Action |
|---|---|
| `aws_cloudwatch_log_group.corpus_fetch[0]` | create, 7-day retention |
| `aws_iam_role.corpus_fetch[0]` | create, CodeBuild trust |
| `aws_iam_role_policy.corpus_fetch[0]` | create, 3 statements |
| `aws_codebuild_project.corpus_fetch[0]` | create, `scholarchain-course-corpus-fetch` |
| `aws_sfn_state_machine.bounded` | update, as section 1 |
| `aws_iam_role_policy.pipeline_emr[0]` | update, as section 1 |

- Receipt: `pipelineVersioned` with the same definition SHA, no `emrDataFence`; IAM lists
  the pipeline policy plus the new role and its policy.
- Stop if: any other count or address; any delete or replace; any `aws_emr_`,
  `aws_nat_`, `aws_eip`, `aws_kms_`, `aws_s3_bucket`, `aws_neptune_`, `aws_lb` or
  `aws_ecs_service` action; `aws_iam_policy.data_emr` not no-op; a definition SHA other
  than `0cda874b...68ef35d2`.

## 3. Cost

- Gate C budget: 24.71, the T17 basis: 24.77 minus B 0.05 minus staging 0.01; the
  deploy report confirms it. The human may write the billed figure instead.
- C and S3, $0.70 (T14 section 4, unchanged): EMR 2 x m5.xlarge up to 0.95 h $0.46;
  NAT and IPv4 1.5 h $0.08; EMR EBS key prorated $0.07; EMR CA secret $0.03; EBS and logs
  $0.01.
- Fetch resources at rest: $0 (a project, a role and an empty log group).
- Fetch run: at most $0.38 (`WORST_CASE_USD`, 75 minutes at the Linux small rate); $0
  inside the CodeBuild free tier. S3 storage for the subset is under $0.01.
- Image push: $0.01 (ECR storage to Dec 2; the upload and basic scan are free).
- Total new commitment: at most $1.09; the phase 15 budget line is 24.71 - 0.70 - 0.01 =
  24.00.
- NAT keeps billing about $0.05 for each started hour until NAT-off.

## 4. Human, in order

### 4a. Image build (anytime now, before the gate commit if possible)

1. Open Docker Desktop and wait until `docker info` answers.
2. build-engineer, routed by the orchestrator, in `REL`:

```sh
cd /Users/talha/dev/ScholarChain-release
source toolchain/env.sh
bash scripts/package.sh
python3 -I -c 'import json,sys; d=json.load(open(sys.argv[1])); print(d["commit"], d["image"]["configDigest"])' \
  /Users/talha/dev/ScholarChain-release/scripts/target/release/bcafbc85a4f7fab10bf097dd268b4425a64b0c6f/package.json
```

- `push-image.sh` does not build; it needs this `package.json` (`image_push.py:48-55`).
- The printed `sha256:...` is the value of `APPROVED-IMAGE-CONFIG-DIGEST`.
- Keep Docker open until the push receipt is `VERIFIED` (section 6).
- If the package is not ready at the gate C commit, add the two image lines with the S3
  lines (section 7) instead; never commit while the S3 run polls.

### 4b. Merge track-1 into main (needed by the fetch)

`corpus_fetch.py:72` runs `git merge-base --is-ancestor <HEAD> refs/heads/main`.
That passes when bcafbc8 equals main or is an ancestor of it; today it fails (exit 1).
Read-only check at 06:14Z: `git merge-tree --write-tree` of main and track-1 (0d811ab)
exits 0 with no conflict.
Main changed only `docs/agent-runs/phase-14/human-gate.md` since the merge base `c0deb12`,
and track-1 does not touch it, so the merged blob equals main's (`99509b33`).
The merge brings 39 commits and 167 files into main, and with them the human's
ratification.
The smallest merge that passes is bcafbc8 itself (35 commits, also conflict-free); use
`bcafbc85a4f7fab10bf097dd268b4425a64b0c6f` in place of `track-1` below for that.

```sh
cd /Users/talha/dev/ScholarChain
git switch main
git status --porcelain --untracked-files=all
git merge-tree --write-tree refs/heads/main refs/heads/track-1
git merge --no-ff -m 'Merge track-1 work for the phase 14 S2 fixes and the phase 15 corpus fetch' track-1
git diff --quiet HEAD^1 HEAD -- docs/agent-runs/phase-14/human-gate.md && echo gate-unchanged
git merge-base --is-ancestor bcafbc85a4f7fab10bf097dd268b4425a64b0c6f refs/heads/main && echo fetch-commit-on-main
```

- Stop if: `status` prints anything; `merge-tree` prints more than one line (a tree ID)
  or exits nonzero; the merge stops; either check does not print its word.

### 4c. Gate C content (replaces the whole phase 14 file)

What reads it: `deploy.sh` (`approvals`, `phase12_ops.py:254-270`) reads its five fields;
`approved_run` (`:313-330`) reads the run fields;
`push-image.sh` (`image_push.py:128-135`) reads commit, environment, image digest, push
cost and budget; staging reads its eleven fields; the archive fields stay as the signed S1
record.
`gate_fields` (`:238-251`) fetches only the names asked for, each exactly once:

```text
for name in names:
    matches = [line[len(name) + 2:] for line in content.splitlines() if line.startswith(name + ": ")]
    require(len(matches) == 1 and matches[0], f"human gate requires exactly one {name}")
```

So the five constant S3 lines and the two image lines can be signed now: the C deploy
never asks for them, and they need no C apply value.

```text
# Phase 14 human gate

## S2 step C of three: pipeline starts on at bcafbc8, with the Phase 15 corpus fetch job

Steps A and B landed (the launch deny, the IMDS security configuration, the fenced EMR data
grants and staging at bcafbc8). Step C enables and publishes the pipeline and creates the
corpus fetch job. The S3 run lines below wait for their two receipt lines.

APPROVED-COMMIT: bcafbc85a4f7fab10bf097dd268b4425a64b0c6f
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: <planSha256 of IN/course-hadoop-bcafbc8-c-fetch.tfplan, P14-T20 addendum>
COST-ESTIMATE-USD: 0.70
BUDGET-REMAINING-USD: 24.71
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: bcafbc85a4f7fab10bf097dd268b4425a64b0c6f
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: 1852d60ca65f13d72a9d510443728f44712c46744ee1f1598d77593ee1f2b96c
APPROVED-STAGING-ATTEMPT-ID: p14-stage-5
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.72
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
APPROVED-RUN-ID: p14-hadoop-1
APPROVED-AWS-ACCOUNT: 762197749394
APPROVED-AWS-PROFILE: scholarchain-project
APPROVED-STATE-MACHINE-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline
APPROVED-RUN-LIMIT-USD: 0.70
APPROVED-IMAGE-CONFIG-DIGEST: <image.configDigest printed in section 4a>
IMAGE-PUSH-COST-ESTIMATE-USD: 0.01
```

- Against gate B, only these change: the title and prose, `APPROVED-PLAN-SHA256`,
  `COST-ESTIMATE-USD` and `BUDGET-REMAINING-USD`; seven lines are added at the end.
- The staging lines stay exactly as signed at B (nothing rereads them in C or S3).
- `APPROVED-RUN-LIMIT-USD` 0.70: `approved_run` needs estimate 0.70 <= limit <= 24.71.
- Without the image lines (package not ready): drop the last two; the field count is 24.

### 4d. Phase 15 gate (a new file, `docs/agent-runs/phase-15/human-gate.md`)

`corpus_fetch.py:73-76` reads these seven fields from main, each exactly once; `approve`
(`:69-83`) needs the commit, run ID, bound, account and profile to equal the command, and
0.38 <= limit <= budget.

```text
# Phase 15 human gate

## Corpus fetch: the integrated-100k DBLP subset into the raw bucket

One CodeBuild build outside the VPC, from the dataset scripts at bcafbc8. It runs beside
the Phase 14 S3 run, after the Phase 14 S2 step C apply creates the job.

APPROVED-CORPUS-FETCH-COMMIT: bcafbc85a4f7fab10bf097dd268b4425a64b0c6f
APPROVED-CORPUS-FETCH-RUN-ID: p15-fetch-100k-1
APPROVED-CORPUS-FETCH-BOUND: integrated-100k
APPROVED-CORPUS-FETCH-ACCOUNT: 762197749394
APPROVED-CORPUS-FETCH-PROFILE: scholarchain-project
CORPUS-FETCH-COST-LIMIT-USD: 0.38
BUDGET-REMAINING-USD: 24.00
```

- `BUDGET-REMAINING-USD` 24.00 is the phase 14 line minus C and S3 (0.70) and the push
  (0.01); without the push in this sitting, 24.01.
- Later phase 15 sittings replace these lines; the recording and window fields come later.

## 5. Human: commit both gates on main (after 4b)

```sh
cd /Users/talha/dev/ScholarChain
git switch main
git status --porcelain --untracked-files=all
vi docs/agent-runs/phase-14/human-gate.md
mkdir -p docs/agent-runs/phase-15
vi docs/agent-runs/phase-15/human-gate.md
grep -n '<' docs/agent-runs/phase-14/human-gate.md docs/agent-runs/phase-15/human-gate.md
grep -c 'bcafbc85a4f7fab10bf097dd268b4425a64b0c6f' docs/agent-runs/phase-14/human-gate.md
grep -c '^APPROVED-RUN-LIMIT-USD: 0.70$' docs/agent-runs/phase-14/human-gate.md
grep -c '39ebe2f26ecf1202d3a98222607450a2293089366a9271eb98ce032de098be87' docs/agent-runs/phase-14/human-gate.md
grep -c '8bee82e9ed0ee29fd5831a105cadd64fd5c16ec8e5659cb2074237c2072e2801' docs/agent-runs/phase-14/human-gate.md
grep -c '^APPROVED-IMAGE-CONFIG-DIGEST: sha256:[0-9a-f]\{64\}$' docs/agent-runs/phase-14/human-gate.md
grep -c '^APPROVED-CORPUS-FETCH-COMMIT: bcafbc85a4f7fab10bf097dd268b4425a64b0c6f$' docs/agent-runs/phase-15/human-gate.md
python3 -I -c 'import collections,re,sys
for p in sys.argv[1:]:
    c=collections.Counter(m[1] for m in (re.match(r"([A-Z0-9-]+): ", l) for l in open(p)) if m)
    d=[k for k,v in c.items() if v>1]; print(p,"fields",len(c),"duplicates",d)
    if d: sys.exit(1)' \
  docs/agent-runs/phase-14/human-gate.md docs/agent-runs/phase-15/human-gate.md
git add -- docs/agent-runs/phase-14/human-gate.md docs/agent-runs/phase-15/human-gate.md
git commit -m 'docs(phase-14): sign S2 step C for bcafbc8 and the phase 15 corpus fetch' \
  -m 'phase 14, human gate S2 step C: starts on, the fetch job, the image push and the S3 constants; phase 15 corpus fetch gate'
git show refs/heads/main:docs/agent-runs/phase-14/human-gate.md | sed -n 9,13p
```

- Stop if: `status` prints anything before the edit; the first `grep` prints a line; the
  counts are not `2`, `1`, `0`, `0`, `1`, `1` in that order (the fifth is `0` without the
  image lines); the last check does not print `fields 26 duplicates []` (24 without the
  image lines) and `fields 7 duplicates []`.

## 6. deploy-engineer, gate C (each block in a fresh shell)

Preflight (read-only):

```sh
git -C /Users/talha/dev/ScholarChain-release rev-parse HEAD
git -C /Users/talha/dev/ScholarChain-release status --porcelain --untracked-files=all
git -C /Users/talha/dev/ScholarChain-release show refs/heads/main:docs/agent-runs/phase-14/human-gate.md
git -C /Users/talha/dev/ScholarChain-release show refs/heads/main:docs/agent-runs/phase-15/human-gate.md
git -C /Users/talha/dev/ScholarChain-release merge-base --is-ancestor bcafbc85a4f7fab10bf097dd268b4425a64b0c6f refs/heads/main
shasum -a 256 /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-bcafbc8-c-fetch.tfplan
aws sts get-caller-identity --profile scholarchain-project --query Account --output text
aws stepfunctions list-executions --region us-east-2 --profile scholarchain-project \
  --no-cli-pager \
  --state-machine-arn arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline \
  --query 'executions[].name' --output text
```

- Stop if: HEAD is not bcafbc8; `status` prints anything; a gate differs from section 4;
  the ancestor check exits nonzero; the plan SHA is not the addendum value; the account is
  not `762197749394`; any execution exists (`p14-hadoop-1` must be unused).

Step C apply:

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/deploy.sh --environment course --account 762197749394 \
  --profile scholarchain-project \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-bcafbc8-c-fetch.tfplan \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-bcafbc8-c.json
```

- Logs, if kept: `OUT/hadoop-bcafbc8-c.log` and `OUT/hadoop-bcafbc8-c.nocolor.log`.
- Expected: no fence check (no `emrDataFence`); `Apply complete! Resources: 4 added, 2
  changed, 0 destroyed.`; receipt `WORKFLOW_VERIFIED`.
- An `UpdateStateMachine` error is a stop (T13 risk: the enabled JSONata definition has
  never reached the service); keep the receipt and report.

Post-apply checks (read-only):

```sh
python3 -I -c 'import json,sys; r=json.load(open(sys.argv[1]))
print(r["status"], r["commit"], r["planSha256"], "emrDataFence" in r)
print(r["workflow"]["versionArn"], r["workflow"]["definitionSha256"], r["workflow"]["binding"]["revision"])' \
  /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-bcafbc8-c.json
shasum -a 256 /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-bcafbc8-c.json
aws stepfunctions list-state-machine-versions --region us-east-2 \
  --profile scholarchain-project --no-cli-pager \
  --state-machine-arn arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline \
  --query 'stateMachineVersions[].stateMachineVersionArn' --output text
aws iam get-role-policy --role-name scholarchain-course-bounded-pipeline \
  --policy-name run-and-terminate-course-emr --profile scholarchain-project \
  --no-cli-pager --query 'PolicyDocument.Statement[].Sid' --output text
aws emr list-security-configurations --region us-east-2 --profile scholarchain-project \
  --no-cli-pager --query 'SecurityConfigurations[].[Name,CreationDateTime]' --output text
aws codebuild batch-get-projects --names scholarchain-course-corpus-fetch --region us-east-2 \
  --profile scholarchain-project --no-cli-pager \
  --query 'projects[].[name,timeoutInMinutes,queuedTimeoutInMinutes,concurrentBuildLimit,environment.type]' \
  --output text
aws logs describe-log-groups --region us-east-2 --profile scholarchain-project --no-cli-pager \
  --log-group-name-prefix /scholarchain/course/codebuild/corpus-fetch \
  --query 'logGroups[].[logGroupName,retentionInDays]' --output text
aws ec2 describe-nat-gateways --region us-east-2 --profile scholarchain-project \
  --no-cli-pager --filter Name=state,Values=pending,available,failed \
  --query 'NatGateways[].[NatGatewayId,State]' --output text
aws emr list-clusters --active --region us-east-2 --profile scholarchain-project \
  --no-cli-pager --query 'Clusters[].[Id,Name]' --output text
```

- Stop if: the receipt is not `WORKFLOW_VERIFIED bcafbc8... <plan SHA> False` with a
  version ending `:2`, definition `0cda874b...68ef35d2` and binding revision bcafbc8; the
  versions are not exactly `:1` and `:2`; the Sids still list
  `DenyHistoricalWorkflowClusterStarts`;
  the configuration is not only `scholarchain-course-bounded-v1` at
  `2026-11-29T22:52:28.580000-06:00`; the project line is not
  `scholarchain-course-corpus-fetch 75 15 1 ARM_CONTAINER`; the log group is not
  `/scholarchain/course/codebuild/corpus-fetch 7`; NAT is not one `available`; any EMR
  cluster is active.
- Report the version ARN and the receipt SHA-256: the human signs them next (section 7).

Image push (only when the two image lines are signed; Docker open):

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/push-image.sh --environment course --account 762197749394 \
  --profile scholarchain-project --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/image-bcafbc8.json
python3 -I -c 'import json,sys; r=json.load(open(sys.argv[1]))
print(r["status"], r["disposition"], r["commit"], r["imageDigest"], r["configDigest"])' \
  /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/image-bcafbc8.json
```

- It may run before or after the C apply; it needs no NAT and changes no Terraform state.
- Stop if: exit is not 0, or the receipt is not `VERIFIED CREATED bcafbc8...` with the
  signed config digest.
  A rerun with a new receipt path is safe: an existing tag is `EXISTING`.
- After `VERIFIED` the human may quit Docker.
- Later sittings need `imageDigest`: the S6 release plan takes `plan.sh --runtime-revision
  bcafbc85a4f7fab10bf097dd268b4425a64b0c6f --image-digest <imageDigest>`.
  `plan.sh` makes a release deploy HEAD, so the image is valid only while `REL` stays at
  bcafbc8; a fix commit needs a new package, gate lines and push.

## 7. Human: the two S3 lines (after the C post-apply checks)

Add these two lines at the end of the phase 14 gate and commit on main, before the run
starts.
Values: the first is `workflow.versionArn` in `OUT/hadoop-bcafbc8-c.json` (expected to end
in `:2`); the second is `shasum -a 256` of that same file; deploy-engineer reports both.

```text
APPROVED-STATE-MACHINE-VERSION-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline:2
APPROVED-DEPLOYMENT-RECEIPT-SHA256: <shasum -a 256 of OUT/hadoop-bcafbc8-c.json>
```

```sh
cd /Users/talha/dev/ScholarChain
git switch main
git status --porcelain --untracked-files=all
shasum -a 256 /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-bcafbc8-c.json
python3 -I -c 'import json,sys; print(json.load(open(sys.argv[1]))["workflow"]["versionArn"])' \
  /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-bcafbc8-c.json
vi docs/agent-runs/phase-14/human-gate.md
grep -n '<' docs/agent-runs/phase-14/human-gate.md
grep -c '^APPROVED-STATE-MACHINE-VERSION-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline:2$' docs/agent-runs/phase-14/human-gate.md
grep -c '^APPROVED-DEPLOYMENT-RECEIPT-SHA256: [0-9a-f]\{64\}$' docs/agent-runs/phase-14/human-gate.md
git add -- docs/agent-runs/phase-14/human-gate.md
git commit -m 'docs(phase-14): sign the S3 Hadoop sample run' \
  -m 'phase 14, human gate S3: the C receipt and the published version for p14-hadoop-1'
```

- Stop if: `status` prints anything before the edit; the first `grep` prints a line;
  either count is not `1`; the version printed does not end in `:2`.
- If the image lines were not in gate C, add them here too (four lines).
- No gate commit after this until the run receipt is terminal: `--resume` rereads main.

## 8. deploy-engineer: S3 run and the fetch beside it (two shells)

Shell 1, the S3 run:

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/run-bounded-pipeline.sh --environment course --account 762197749394 \
  --profile scholarchain-project --human-gate docs/agent-runs/phase-14/human-gate.md \
  --state-machine-arn arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline \
  --run-id p14-hadoop-1 \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-bcafbc8-c-fetch.tfplan \
  --deployment-receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-bcafbc8-c.json \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-run-bcafbc8.json \
  --wait-seconds 3900
```

- Before the start it checks the gate, the plan SHA, the C receipt SHA, the published
  version, the binding and the live definition; then one `StartExecution` on `:2`.
- Polls every 10 s up to 3900 s (binding 3420 s plus 480 s readback, the most allowed).
- Expected: `SUCCEEDED`, verified readback (264 J09 rows, 0 rejected, 107 pairs),
  `clusterTermination.state` `TERMINATED`.
- Stop if: any other status. A poll timeout (`POLL_TIMEOUT`) is resumed read-only with
  `--resume` and the new receipt `OUT/hadoop-run-bcafbc8-resume-1.json`; it never starts a
  second run. Never rerun without `--resume`.

Shell 2, the fetch (only after the C post-apply checks show the project):

```sh
cd /Users/talha/dev/ScholarChain-release && \
bash scripts/run-corpus-fetch.sh --account 762197749394 --profile scholarchain-project \
  --run-id p15-fetch-100k-1 --bound integrated-100k
python3 -I -c 'import json,sys; r=json.load(open(sys.argv[1])); s=r.get("subset") or {}
print(r["status"], r["runId"], r["bound"], r["commit"], s.get("works"), s.get("bytes"), s.get("sha256"))' \
  /Users/talha/dev/ScholarChain-release/scripts/target/corpus-fetch/bcafbc85a4f7fab10bf097dd268b4425a64b0c6f/p15-fetch-100k-1/result.json
```

- It polls every 20 s, up to 6000 s by default, and stops the build at that deadline.
- Expected: exit 0, `VERIFIED p15-fetch-100k-1 integrated-100k bcafbc8...` with `works`
  about 102000; `result.json` holds the values the B' binding signs.
- Stop if: any other status. The evidence folder is create-only, so a rerun with the same
  run ID refuses; a written XML key makes a rerun refuse too (create-only bucket). Either
  needs a human decision and a new run ID in the phase 15 gate; never delete by hand.

## 9. S3 EMR evidence download (read-only, after the run receipt is SUCCEEDED)

Small files for committing: the cluster and step descriptions, the Hadoop counters, run
manifests, stage receipts, driver result, publication index and seal, and the step logs
(`syslog.gz`, `stderr.gz`, `stdout.gz`, `controller.gz` for every step).
Cost: a few dozen GET and LIST requests, under 1 MB, under $0.001.
EMR copies step logs at termination; if the two `find` counts print `0`, wait five
minutes and rerun only the `steps/` sync line (it is idempotent).

```sh
set -euo pipefail
ev=/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/p14-hadoop-1-evidence
mkdir "$ev"
python3 -I -c 'import json,re,sys; r=json.load(open(sys.argv[1])); o=r["output"]
assert r["runId"] == "p14-hadoop-1" and r["status"] == "SUCCEEDED", r["status"]
assert re.fullmatch(r"j-[A-Za-z0-9]+", o["clusterId"]), o["clusterId"]
assert o["evidencePrefix"] == "s3://scholarchain-course-762197749394-us-east-2-curated/pipeline-work/p14-hadoop-1/hadoop/", o["evidencePrefix"]
assert o["logUri"] == "s3://scholarchain-course-762197749394-us-east-2-log/emr/" + o["clusterId"] + "/", o["logUri"]
print(o["clusterId"])' \
  /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-run-bcafbc8.json > "$ev/cluster-id.txt"
cid="$(cat "$ev/cluster-id.txt")"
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

- Expected: 4 `_counters.json` (J01, J07, J08, J09); the two `find` counts each equal the
  step count in `emr-list-steps.json`; `counter-blocks.txt` nonzero for each job step in
  one of its two files.
- Container logs under `containers/` stay in S3 unless the human asks.
- No secret value reaches EMR; still, review before committing.
- documentation-engineer copies `p14-hadoop-1-evidence/` unchanged to
  `docs/agent-runs/phase-14/evidence/p14-hadoop-1/` at the milestone and commits it; no
  other agent writes a phase folder.
- The fetch evidence (`REL/scripts/target/corpus-fetch/bcafbc8.../p15-fetch-100k-1/`,
  three small files) is copied the same way to `docs/agent-runs/phase-15/evidence/`.

## 10. Later tfvars

Every later tfvars of this state keeps `course_corpus_fetch` unchanged, for Phase 14 and
Phase 15 alike: S4-A, S4-B, S4-C, S6, the retire plan and any NAT-off plan.
Dropping it deletes the four resources, which `change_summary` refuses
(`phase12_ops.py:391-393`); they are not on the cleanup allowlist
(`infra/terraform/execution.md`, Bounded corpus fetch).
