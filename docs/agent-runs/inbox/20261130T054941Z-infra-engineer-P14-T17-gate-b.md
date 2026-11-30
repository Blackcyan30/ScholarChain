# P14-T17 gate B sheet, release commit bcafbc8 (infra-engineer, 2026-11-30)

Report: `20261130T054941Z-infra-engineer-P14-T17.md`.
This sheet is for commit `bcafbc85a4f7fab10bf097dd268b4425a64b0c6f` (the P14-T16 EMR
rewrite fix and the reviewed Phase 15 runner code).
It replaces the step B and C parts of the T14 sheet (sections 3, 4, 8 and 9 there); the
T14 step A record and its section 10 evidence download stand.
Nothing here is approved, and nothing here has written to AWS.

## 0. Conventions

- `REL` is `/Users/talha/dev/ScholarChain-release`; `IN` is
  `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`; `OUT` is
  `/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14`.
- `GATE` is `docs/agent-runs/phase-14/human-gate.md`, read from `refs/heads/main`.
- Live state, read-only at 2026-11-30 05:46Z to 05:50Z: NAT `nat-06116516f4523961f`
  `available` since 04:00:32Z; one EMR security configuration,
  `scholarchain-course-bounded-v1`, created 04:52:28Z; no active EMR cluster; one state
  machine version (`:1`), 0 running executions; the definition is the one
  `PipelineDisabled` Fail state; the pipeline role lists `DenyHistoricalWorkflowClusterStarts`
  and `simulate-principal-policy` for `elasticmapreduce:RunJobFlow` prints `explicitDeny`;
  `scholarchain-course-emr-data` is at `v2`; nothing under `releases/bcafbc8.../`.
- Every shell block below uses literal command words only; each passed `bash -n`.

## 1. Human condition: the recording gate is off for the phase 14 window

The condition: confirm the S7 teardown never waits for a recording.
Result: it is skipped for phase 14; S7 does not wait and does not refuse on it.

- Code at bcafbc8, `scripts/lib/window_teardown.py:1412-1426` (`require_recording_done`):
  the gate path must match `docs/agent-runs/phase-([0-9]{2})/human-gate\.md`, and when that
  number is below 15 it returns before reading the gate (`if int(phase[1]) < 15: return None`).
- Its only caller is `read_request` (`:1452-1455`), reached only by `teardown-window.sh
  retire`, which `deploy.sh --teardown-window` execs (`scripts/deploy.sh:5-8`).
  `teardown-window.sh plan` takes no `--human-gate` and never calls it.
  No other script reads `RECORDING-DONE-UTC` (grep over `scripts/`, tests excluded).
- `scripts/lib/course_window.py:257` (the 45-minute recording margin) belongs to the
  Phase 15 experiment runner (`course_experiment.py`), not to any teardown.
- Test `test_phase_14_and_earlier_windows_need_no_recording_line` passes the phase 14 path
  with an empty gate and asserts the gate is never read; it passed (4 of 4 in the file).
- In-memory CLI check, no file written: `window.main` with the S7 `retire` arguments and
  `--human-gate docs/agent-runs/phase-14/human-gate.md`, `git` patched to fail if called and
  `_gate` patched with a sentinel, printed
  `exit 1 | stderr ==> window retirement held: SENTINEL: the window fields were read | reached ['docs/agent-runs/phase-14/human-gate.md'] | git calls 0`.
  So the retirement goes straight to its signed window fields with no recording read.
- The S7 sheet (T3 runbook section S7, unchanged by T4 and later sheets) passes exactly
  `--human-gate docs/agent-runs/phase-14/human-gate.md` to `bash scripts/deploy.sh
  --teardown-window`, run from `REL`.
- The only way S7 could stop at this check is a different path form: an absolute path or
  `./docs/...` is refused (`window operation needs the phase human gate on local main`),
  exactly as `_gate` already refused it before this commit; it never waits.

## 2. Staging at bcafbc8

- Needed: `CheckReleaseArtifacts` HEADs `releases/<revision>/jobs/...`, and nothing exists
  under `releases/bcafbc85a4f7fab10bf097dd268b4425a64b0c6f/` (read-only list, 05:46Z).
  Missing: all four, `hadoopJar`, `publisher`, `ops` and `sparkJar`.
  The DBLP sample key has no commit in it and stays `EXISTING`.
- Dry run: `IN/hadoop-stage-manifest-bcafbc8.json`, SHA-256
  `1852d60ca65f13d72a9d510443728f44712c46744ee1f1598d77593ee1f2b96c`, schema 3, five
  objects, checkout ID unchanged.
- Against the e300ef7 manifest: `sample`, `hadoopJar`, `publisher` and `sparkJar` have the
  same bytes, SHA-256 and Base64 checksum; `ops` (`phase12_ops.py`, changed in P14-T16) is
  new: 137709 bytes, checksum `MVQfO0MgvXqBnAo9JEGJIZIorqOV7uiOc3UC6b7Gkuc=`.
- New attempt ID `p14-stage-5`: the shared staging state holds attempts 2, 3 and 4 and no
  `p14-stage-5` claim.

## 3. Plan B (done in T17, $0.00)

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/plan.sh --environment course --account 762197749394 \
  --profile scholarchain-project --operation foundation \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-bcafbc8-b.tfvars \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-bcafbc8-b.tfplan \
  --cost-usd 0.05
```

- `IN/course-hadoop-bcafbc8-b.tfvars`, SHA-256
  `d3392195ebdbf6f3b8e2cb805a794253896c335c4b0394a3fa124a535f9c4263` (receipt
  `variablesSha256`).
  Changes from `course-hadoop-e300ef7-b.tfvars`, all named: `bounded_pipeline.revision`
  to bcafbc8; `hadoop_graph.ops_checksum_sha256` to the new `ops` checksum (`emr.tf:130`
  checks it against `phase12_ops.py`); the header comments and one stale comment line.
  Every other value is unchanged, `pipeline_accepts_new_runs = false` included.
- Output: `Plan: 1 to add, 2 to change, 0 to destroy.`, exit 0.
- Receipt `IN/course-hadoop-bcafbc8-b.tfplan.receipt.json`: planSha256
  `39ebe2f26ecf1202d3a98222607450a2293089366a9271eb98ce032de098be87` (equals
  `shasum -a 256`), commit bcafbc8, cost `0.05`, 1 create, 2 update, 0 delete,
  `emrDataFence` true, `high_cost` empty, `stateful` empty.
- `terraform show -json`: 1 create, 2 update, 179 no-op; no delete, no replace.

| Address | Action | What changes |
|---|---|---|
| `terraform_data.emr_security_configuration_intent[0]` | create | builtin provider; `input` `add29eaa...02be2c68` (SHA-256 of the intended JSON); no cost |
| `aws_iam_policy.data_emr` | update in place | `ReadOnlyApprovedHadoopInputsAndRun`: the three `releases/034d2af.../jobs/` keys to `releases/bcafbc8.../jobs/`; nothing else |
| `aws_iam_role_policy.pipeline_emr[0]` | update in place | `ReadPinnedPipelineMetadata`: the same three keys; `DenyHistoricalWorkflowClusterStarts` stays |

- `aws_emr_security_configuration.bounded[0]` is no-op: the P14-T15 replace is gone.
- No-op too: `aws_sfn_state_machine.bounded`, the NAT, its EIP, both KMS keys and aliases,
  every `aws_s3_bucket`; no `aws_neptune_`, `aws_lb`, `aws_ecs_service` or `aws_kms_grant`
  line.
- Output `pipeline_run_binding`: only `revision` moves, 034d2af to bcafbc8.
- The fence check `deploy.sh` runs before this apply (`nat_drain_observation`,
  `phase12_ops.py:1128-1180`) reads what step A landed; each of its inputs holds now
  (section 0).

## 4. Cost (how it is reached)

- Gate A's budget line: 24.83.
- Spent since gate A: NAT and its public IPv4 address for the 05:00Z hour, $0.05 (the
  hour A's estimate covered; the A apply, the refused plan, the P14-T16 fix and this plan
  ran in it); staging `p14-stage-4`, $0.01. The security configuration, the IAM change and
  the version publish are free. Budget for gate B: 24.83 minus 0.06 = 24.77.
- The EMR EBS key and the CA certificate secret stay prorated inside the C estimate (T14
  section 4); they are not counted twice.
- B, $0.05: NAT and IPv4 for the 06:00Z hour (the B apply, the C plan and the C gate); the
  record and the IAM change are free.
- Staging, $0.01: four PUTs and about 22 MB stored.
- C, $0.70: the T14 section 4 basis, unchanged.
- New S2 spend from here: $0.76 (B 0.05, staging 0.01, C 0.70).
- A slower path bills NAT at about $0.05 for every further started hour.

## 5. Human: the exact gate B content (replaces the whole file)

What reads it: `deploy.sh` the first five fields; staging (`approved_staging`) the eleven
staging fields; nothing reads the three archive fields, which stay as the signed S1 record.
`COST-ESTIMATE-USD` must equal the receipt's `0.05`; each field appears once.

```text
# Phase 14 human gate

## S2 step B of three: EMR data grants under the fence and staging at bcafbc8

Step A landed at e300ef7: the launch deny, the IMDS security configuration and the disabled
definition. Step B moves the EMR data grants to the P14-T16 fix commit with starts still
disabled; step C enables starts.

APPROVED-COMMIT: bcafbc85a4f7fab10bf097dd268b4425a64b0c6f
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: 39ebe2f26ecf1202d3a98222607450a2293089366a9271eb98ce032de098be87
COST-ESTIMATE-USD: 0.05
BUDGET-REMAINING-USD: 24.77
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
```

- Against gate A, only these change: the title and prose, `APPROVED-COMMIT`,
  `APPROVED-PLAN-SHA256`, `BUDGET-REMAINING-USD`, `APPROVED-STAGING-COMMIT`,
  `APPROVED-STAGING-MANIFEST-SHA256`, `APPROVED-STAGING-ATTEMPT-ID` and
  `STAGING-BUDGET-REMAINING-USD`.
- `BUDGET-REMAINING-USD` 24.77: section 4; the human may write the billed figure instead,
  and each cost must stay at or under it.
- `STAGING-BUDGET-REMAINING-USD` 24.72 is the budget line minus `COST-ESTIMATE-USD` (the
  T9 convention); if the budget line changes, write the same difference.

## 6. Human: commit gate B on main

```sh
cd /Users/talha/dev/ScholarChain
git switch main
git status --porcelain --untracked-files=all
vi docs/agent-runs/phase-14/human-gate.md
grep -n '<' docs/agent-runs/phase-14/human-gate.md
grep -c '^APPROVED-PLAN-SHA256: 39ebe2f26ecf1202d3a98222607450a2293089366a9271eb98ce032de098be87$' docs/agent-runs/phase-14/human-gate.md
grep -c 'bcafbc85a4f7fab10bf097dd268b4425a64b0c6f' docs/agent-runs/phase-14/human-gate.md
grep -c '43410296af148b364a8bb6b25bc6bef1de355f4f' docs/agent-runs/phase-14/human-gate.md
grep -c 'e300ef76c3cd91c7c86fecdceca6d84846e421d9' docs/agent-runs/phase-14/human-gate.md
grep -c '^APPROVED-STAGING-ATTEMPT-ID: p14-stage-5$' docs/agent-runs/phase-14/human-gate.md
python3 -I -c 'import collections,re,sys
c=collections.Counter(m[1] for m in (re.match(r"([A-Z0-9-]+): ", l) for l in open(sys.argv[1])) if m)
d=[k for k,v in c.items() if v>1]; print("fields",len(c),"duplicates",d); sys.exit(1 if d else 0)' \
  docs/agent-runs/phase-14/human-gate.md
git add -- docs/agent-runs/phase-14/human-gate.md
git commit -m 'docs(phase-14): sign S2 step B for bcafbc8' \
  -m 'phase 14, human gate S2 step B: EMR data grants under the fence and staging at the EMR rewrite fix'
git show refs/heads/main:docs/agent-runs/phase-14/human-gate.md | head -14
```

- Stop if: `status` prints anything before the edit, the first `grep` prints a line, the
  counts are not `1`, `2`, `1`, `0`, `1` in that order, or the last check does not print
  `fields 19 duplicates []`.
- Then move `REL` only if it is not at bcafbc8 (it is, per the orchestrator's check).

## 7. deploy-engineer, gate B (in this order, each block in a fresh shell)

Preflight (read-only):

```sh
git -C /Users/talha/dev/ScholarChain-release rev-parse HEAD
git -C /Users/talha/dev/ScholarChain-release status --porcelain --untracked-files=all
git -C /Users/talha/dev/ScholarChain-release show refs/heads/main:docs/agent-runs/phase-14/human-gate.md
shasum -a 256 /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-bcafbc8-b.tfplan
shasum -a 256 /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/hadoop-stage-manifest-bcafbc8.json
aws sts get-caller-identity --profile scholarchain-project --query Account --output text
aws emr describe-security-configuration --region us-east-2 --profile scholarchain-project \
  --no-cli-pager --name scholarchain-course-bounded-v1 --query CreationDateTime --output text
```

- Stop if: HEAD is not `bcafbc85a4f7fab10bf097dd268b4425a64b0c6f`, `status` prints
  anything, the gate differs from section 5, the plan is not `39ebe2f2...98be87`, the
  manifest is not `1852d60c...1f2b96c`, the account is not `762197749394`, or the creation
  time is not 04:52:28Z (`2026-11-29T22:52:28.580000-06:00` on this Mac).

Staging upload (four PUTs, $0.01):

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/run-bounded-pipeline.sh --stage --upload --environment course \
  --account 762197749394 --profile scholarchain-project \
  --manifest /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/hadoop-stage-manifest-bcafbc8.json \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/stage-bcafbc8.json
```

```sh
python3 -I -c 'import json,sys; r=json.load(open(sys.argv[1]))
print(r["status"], r["mode"], r["putAttempts"], r["attemptId"], r["commit"])
print([(o["objectId"], o["disposition"]) for o in r["objects"]])' \
  /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/stage-bcafbc8.json
```

- Stop if: exit is not 0, or the receipt is not `VERIFIED UPLOAD 4 p14-stage-5 bcafbc8...`
  with `sample` `EXISTING` and the four others `CREATED`.
  A missing PUT needs a new attempt ID in the gate (a human edit and commit);
  `--resume` with a new receipt path (`OUT/stage-bcafbc8-resume-1.json`) is read-only and
  is the only retry without one.

Step B apply:

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/deploy.sh --environment course --account 762197749394 \
  --profile scholarchain-project \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-bcafbc8-b.tfplan \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-bcafbc8-b.json
```

- Logs, if kept: `OUT/hadoop-bcafbc8-b.log` and `OUT/hadoop-bcafbc8-b.nocolor.log`.
- Expected: the fence check passes (no `DRAIN_RETRY` or `DRAIN_UNKNOWN`), then
  `Apply complete! Resources: 1 added, 2 changed, 0 destroyed.`; receipt `status`
  `APPLIED` with an `emrDataFence` proof.

Post-apply checks (read-only):

```sh
python3 -I -c 'import json,sys; r=json.load(open(sys.argv[1]))
print(r["status"], r["commit"], r["planSha256"], "emrDataFence" in r)' \
  /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-bcafbc8-b.json
aws emr list-security-configurations --region us-east-2 --profile scholarchain-project \
  --no-cli-pager --query 'SecurityConfigurations[].[Name,CreationDateTime]' --output text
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
  --no-cli-pager --output json | grep -c 'releases/bcafbc85a4f7fab10bf097dd268b4425a64b0c6f/jobs/'
aws iam get-role-policy --role-name scholarchain-course-bounded-pipeline \
  --policy-name run-and-terminate-course-emr --profile scholarchain-project \
  --no-cli-pager --query 'PolicyDocument.Statement[].Sid' --output text
aws iam get-policy-version --profile scholarchain-project --no-cli-pager \
  --policy-arn arn:aws:iam::762197749394:policy/scholarchain-course-emr-data \
  --version-id v3 --output json | grep -c 'releases/bcafbc85a4f7fab10bf097dd268b4425a64b0c6f/jobs/'
aws iam get-policy --profile scholarchain-project --no-cli-pager \
  --policy-arn arn:aws:iam::762197749394:policy/scholarchain-course-emr-data \
  --query Policy.DefaultVersionId --output text
aws ec2 describe-nat-gateways --region us-east-2 --profile scholarchain-project \
  --no-cli-pager --filter Name=state,Values=pending,available,failed \
  --query 'NatGateways[].[NatGatewayId,State]' --output text
aws emr list-clusters --active --region us-east-2 --profile scholarchain-project \
  --no-cli-pager --query 'Clusters[].[Id,Name]' --output text
```

- Stop if: the receipt is not `APPLIED bcafbc8... 39ebe2f2... True`; the configuration list
  is not exactly `scholarchain-course-bounded-v1` with the preflight creation time (a new
  time means it was replaced); the versions are not exactly one ARN ending in `:1`; the
  definition is not one `PipelineDisabled` Fail state with error `PipelineStartsDisabled`;
  either `grep -c` is not `3`; the Sids lack `DenyHistoricalWorkflowClusterStarts`; the
  default version is not `v3`; NAT is not one gateway `available`; any EMR cluster is active.
- Then report; infra-engineer makes the step C plan (section 8).

## 8. What plan C needs (infra-engineer, only after step B is applied)

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/plan.sh --environment course --account 762197749394 \
  --profile scholarchain-project --operation foundation \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-bcafbc8-c.tfvars \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-bcafbc8-c.tfplan \
  --cost-usd 0.70
```

- `IN/course-hadoop-bcafbc8-c.tfvars` (made in T17), SHA-256
  `4b825486a57daed3c8978815813ead832cd49f85ba81825d178be5009f61fc16`: the B file without
  `pipeline_accepts_new_runs = false` (default true) and with its own header; every value
  equals `course-hadoop-e300ef7-c.tfvars` except the revision and the `ops` checksum.
- Preconditions: REL still at bcafbc8 and clean; `OUT/hadoop-bcafbc8-b.json` `APPLIED`;
  `OUT/stage-bcafbc8.json` `VERIFIED`.
- Expected C (a prediction from the code, not a plan): 0 add, 2 update
  (`aws_sfn_state_machine.bounded` to `StartAt` `ValidateRequest`, publishing `:2`;
  `aws_iam_role_policy.pipeline_emr[0]` without the deny); `data_emr`, the record and the
  security configuration no-op; receipt `pipelineVersioned`, no `emrDataFence`.
- Gate C budget: 24.77 minus B 0.05 minus staging 0.01 = 24.71; gate C replaces only the
  first five fields (commit unchanged, plan SHA, `COST-ESTIMATE-USD: 0.70`, budget).
- S3 after C: the T14 section 9 lines and command with the bcafbc8 names:
  `OUT/hadoop-bcafbc8-c.json` (its `workflow.versionArn` and SHA-256),
  `IN/course-hadoop-bcafbc8-c.tfplan`, receipt `OUT/hadoop-run-bcafbc8.json`, run ID
  `p14-hadoop-1`, `APPROVED-RUN-LIMIT-USD: 0.70`, `--wait-seconds 3900`.
- Known risk carried from T13: the enabled JSONata definition has never reached the service,
  so an `UpdateStateMachine` error at the C apply is a stop.

## 9. Stop conditions for B, in one place

- Plan: any count or address other than section 3 (already checked; a re-plan voids it).
- Gate: a `<` left, a duplicate field, a count other than section 6 states.
- Staging: not `VERIFIED` with four `CREATED` and the sample `EXISTING`.
- Deploy B: any `DRAIN_RETRY` or `DRAIN_UNKNOWN`; a stale-plan refusal; a count other than
  1 added, 2 changed, 0 destroyed; any `aws_emr_security_configuration` action.
- Any new spend beyond section 4, any write outside the plan, or an expired session
  mid-step: stop, keep every receipt, and report; never re-sign or rerun an upload by hand.
