# P14-T12 S2 sheet, release commit 034d2af (infra-engineer, 2026-11-30)

Report: `20261130T035200Z-infra-engineer-P14-T12.md`.
This sheet is for commit `034d2afe5b1e0601ff294abe4d497c579b7909bd` (the P14-T11 fix).
It replaces the S2 parts of the T3 and T4 runbooks; their S4 to S7 lines stand.
Nothing here is approved, and nothing here has written to AWS.

## Conventions

- `REL` is `/Users/talha/dev/ScholarChain-release`; `IN` is
  `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`; `OUT` is
  `/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14`.
- `GATE` is `docs/agent-runs/phase-14/human-gate.md`, read from `refs/heads/main`.
- Live state, read-only at 2026-11-30 03:40Z: the foundation is applied (154 resources);
  the state machine is `ACTIVE`, `StartAt` `PipelineDisabled`, with no versions; the only
  KMS alias is `alias/scholarchain-course-evidence-archive`; the artifact bucket holds
  only the four `releases/4341029.../jobs/` objects; no 034d2af object exists yet.
- Every shell block below uses literal command words only.
  Each passed `bash -n`.

## 1. Why staging runs again (from the scripts at 034d2af)

- `phase12_ops.py:1029` `pipeline_binding` requires `bounded_pipeline.revision` to equal
  the clean HEAD, so the S2 tfvars must say 034d2af.
- `emr.tf:160` and `workflow.tf:128-138` derive every asset key from that revision
  (`releases/<revision>/jobs/...`); `CheckReleaseArtifacts` HEADs those keys at the start
  of the S3 run and fails with `PinnedReleaseAssetUnavailable` when one is missing.
- `phase12_ops.py:2206` builds `artifactPrefix` from the commit, and `approved_staging`
  (`:2241-2272`) requires `APPROVED-STAGING-COMMIT` to equal HEAD.
- So S3 needs the four commit-bound objects staged under 034d2af; the DBLP sample key has
  no commit in it and stays `EXISTING`.
- Dry run done in T12: `IN/hadoop-stage-manifest-034d2af.json`, SHA-256
  `877f652d13369496495ea76032b39af8a59a8c5d975101bd7d921b280c79b5f9`, schema 3,
  five objects, checkout ID unchanged.
  All five digests (bytes, SHA-256, Base64 checksum, sample ETag) equal the 4341029
  manifest; only `commit` and `artifactPrefix` moved.
  No module source, `phase12_ops.py` or `bounded_hadoop_publication.py` changed between
  the two commits, so the tfvars checksums stay as they were.

## 2. infra-engineer, the S2 plan (done in T12, $0.00)

Kept for the record and for any resit (a new plan path each time).

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/plan.sh --environment course --account 762197749394 \
  --profile scholarchain-project --operation foundation \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-034d2af.tfvars \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-034d2af.tfplan \
  --cost-usd 0.70
```

- `IN/course-hadoop-034d2af.tfvars`, SHA-256
  `161089ee68c9939438e0fd2ae0240cc2d17225dd94ae7c71504caffe18eeab86` (receipt
  `variablesSha256`): the T10 file with only `revision` and comments moved.
- Receipt `IN/course-hadoop-034d2af.tfplan.receipt.json`: planSha256
  `7ca0cece845e92b032d6757beae7fee99f3edb317ada2513c5b4cc95ab9bec5f` (equals
  `shasum -a 256`), commit 034d2af, cost `0.70`, 27 create, 2 update, 0 delete.
- The 29 actions, the explanation of both updates and the cost are in the report's
  plan file `20261130T035200Z-infra-engineer-P14-T12-plan.md`.

## 3. Human: the exact gate content (replaces the whole file)

What each script reads from it (`gate_fields` matches `NAME: ` at line start, exactly once):
- `deploy.sh` (`approvals`, `phase12_ops.py:250-262`): `APPROVED-COMMIT`,
  `APPROVED-ENVIRONMENT`, `APPROVED-PLAN-SHA256`, `COST-ESTIMATE-USD` (must equal the
  receipt's `0.70`) and `BUDGET-REMAINING-USD` (at least the cost).
- Staging upload (`approved_staging`, `:2241-2272`): the nine `APPROVED-STAGING-*` and
  `STAGING-*` lines; estimate at or under limit at or under staging budget.
- S3 run (`approved_run`, `:309-352`): the same five S2 lines plus its own seven (section 7),
  so the S2 lines must stay unchanged through S3.
- No script reads the archive preflight or retirement-date lines; they stay as the signed
  S1 record.
- The S1 plan, cost and staging values are replaced in place: a field may appear once only,
  and `deploy.sh` would refuse the S1 commit and plan SHA at 034d2af.

No `<...>` values are left; paste as is.

```text
# Phase 14 human gate

## S2: Hadoop enable and staging at 034d2af

S1 was applied at 4341029 (foundation APPLIED, staging VERIFIED, archive key preflight
VERIFIED). S2 replaces the S1 plan, cost and staging lines; the archive lines stay.

APPROVED-COMMIT: 034d2afe5b1e0601ff294abe4d497c579b7909bd
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: 7ca0cece845e92b032d6757beae7fee99f3edb317ada2513c5b4cc95ab9bec5f
COST-ESTIMATE-USD: 0.70
BUDGET-REMAINING-USD: 24.89
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: 034d2afe5b1e0601ff294abe4d497c579b7909bd
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: 877f652d13369496495ea76032b39af8a59a8c5d975101bd7d921b280c79b5f9
APPROVED-STAGING-ATTEMPT-ID: p14-stage-3
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.19
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
```

- `BUDGET-REMAINING-USD` 24.89: 25.00 minus the S1 staging 0.01 and the archive key to
  Dec 2, 0.10 (T4 estimate; it bills since the 0f32377 apply).
  The human may write the billed figure instead; each cost must stay at or under it.
- `STAGING-BUDGET-REMAINING-USD` 24.19 is `BUDGET-REMAINING-USD` minus `COST-ESTIMATE-USD`
  (the T9 convention); if the budget line changes, write the same difference.
- `APPROVED-STAGING-ATTEMPT-ID` `p14-stage-3`: `p14-stage-2` is consumed
  (`attempt-p14-stage-2.json` exists in the shared staging state), and no `p14-stage-3`
  claim exists.
- `APPROVED-STAGING-PUT-OBJECTS` lists only the four missing objects, in manifest order;
  the sample exists, so a missing sample is refused instead of being uploaded again.
- S2 total new spend: $0.71 (enable and Hadoop run 0.70, staging 0.01).

## 4. Human: commit the gate on main

```sh
cd /Users/talha/dev/ScholarChain
git switch main
git status --porcelain --untracked-files=all
vi docs/agent-runs/phase-14/human-gate.md
grep -n '<' docs/agent-runs/phase-14/human-gate.md
grep -c '^APPROVED-PLAN-SHA256: 7ca0cece845e92b032d6757beae7fee99f3edb317ada2513c5b4cc95ab9bec5f$' docs/agent-runs/phase-14/human-gate.md
grep -c '034d2afe5b1e0601ff294abe4d497c579b7909bd' docs/agent-runs/phase-14/human-gate.md
grep -c '43410296af148b364a8bb6b25bc6bef1de355f4f' docs/agent-runs/phase-14/human-gate.md
grep -c '0f323772d18261eefa75730dbc4d7c4b36f706d1' docs/agent-runs/phase-14/human-gate.md
python3 -I -c 'import collections,re,sys
c=collections.Counter(m[1] for m in (re.match(r"([A-Z0-9-]+): ", l) for l in open(sys.argv[1])) if m)
d=[k for k,v in c.items() if v>1]; print("fields",len(c),"duplicates",d); sys.exit(1 if d else 0)' \
  docs/agent-runs/phase-14/human-gate.md
git add -- docs/agent-runs/phase-14/human-gate.md
git commit -m 'docs(phase-14): sign the S2 gate for 034d2af' \
  -m 'phase 14, human gate S2: Hadoop enable plan and staging at the state name fix'
git show refs/heads/main:docs/agent-runs/phase-14/human-gate.md | head -12
```

- Stop if: `status` prints anything before the edit, the first `grep` prints a line, the
  counts are not `1`, `2`, `1`, `0` in that order, or the last check does not print
  `fields 19 duplicates []`.

## 5. deploy-engineer, S2 (in this order, each block in a fresh shell)

Apply S2 only when S3 can follow at once: the NAT gateway, its public IPv4 and the EMR EBS
key bill from the apply (about $0.06 an hour together).
Staging runs first: it has no hourly cost, so a staging stop leaves nothing billing.

Preflight (read-only):

```sh
git -C /Users/talha/dev/ScholarChain-release rev-parse HEAD
git -C /Users/talha/dev/ScholarChain-release status --porcelain --untracked-files=all
git -C /Users/talha/dev/ScholarChain-release show refs/heads/main:docs/agent-runs/phase-14/human-gate.md
shasum -a 256 /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-034d2af.tfplan
shasum -a 256 /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/hadoop-stage-manifest-034d2af.json
aws sts get-caller-identity --profile scholarchain-project --query Account --output text
```

- Stop if: HEAD is not `034d2afe5b1e0601ff294abe4d497c579b7909bd`, `status` prints
  anything, the gate differs from section 3, the plan is not `7ca0cece...ab9bec5f`, the
  manifest is not `877f652d...c79b5f9`, or the account is not `762197749394`.

Staging upload (four PUTs, $0.01):

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/run-bounded-pipeline.sh --stage --upload --environment course \
  --account 762197749394 --profile scholarchain-project \
  --manifest /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/hadoop-stage-manifest-034d2af.json \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/stage-034d2af.json
```

```sh
python3 -I -c 'import json,sys; r=json.load(open(sys.argv[1]))
print(r["status"], r["mode"], r["putAttempts"], r["attemptId"], r["commit"])
print([(o["objectId"], o["disposition"]) for o in r["objects"]])' \
  /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/stage-034d2af.json
```

- Stop if: exit is not 0, or the receipt is not `VERIFIED UPLOAD 4 p14-stage-3 034d2af...`
  with `sample` `EXISTING` and the four others `CREATED`.
  A missing PUT needs a new attempt ID in the gate (a human edit and commit);
  `--resume` with a new receipt path (`OUT/stage-034d2af-resume-1.json`) is read-only and
  is the only retry without one.

Enable apply:

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/deploy.sh --environment course --account 762197749394 \
  --profile scholarchain-project \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-034d2af.tfplan \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-034d2af.json
```

- Logs, if kept: `OUT/hadoop-034d2af.log` and `OUT/hadoop-034d2af.nocolor.log`.
- Expected: `Apply complete! Resources: 27 added, 2 changed, 0 destroyed.`, then the
  workflow capture; receipt `status` `WORKFLOW_VERIFIED`.
- Terraform refuses the saved plan as stale if the state changed after T12; that is a
  stop and needs a new plan and gate, never a raw apply.

Post-apply checks (read-only):

```sh
python3 -I -c 'import json,sys; r=json.load(open(sys.argv[1]))
print(r["status"], r["commit"], r["planSha256"]); print(r["workflow"]["versionArn"])' \
  /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-034d2af.json
shasum -a 256 /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-034d2af.json
aws stepfunctions list-state-machine-versions --region us-east-2 \
  --profile scholarchain-project --no-cli-pager \
  --state-machine-arn arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline
aws ec2 describe-nat-gateways --region us-east-2 --profile scholarchain-project \
  --no-cli-pager --filter Name=state,Values=pending,available,failed \
  --query 'NatGateways[].[NatGatewayId,State]' --output text
aws emr list-clusters --active --region us-east-2 --profile scholarchain-project \
  --no-cli-pager --query 'Clusters[].[Id,Name]' --output text
aws kms list-aliases --region us-east-2 --profile scholarchain-project --no-cli-pager \
  --query "Aliases[?starts_with(AliasName,'alias/scholarchain')].AliasName" --output text
```

- Stop if: the receipt is not `WORKFLOW_VERIFIED` at 034d2af and `7ca0cece...`; the
  version ARN does not end in `:1`; more than one version is listed; NAT is not one
  gateway `available`; any EMR cluster is active; the aliases are not exactly
  `alias/scholarchain-course-emr-ebs` and `alias/scholarchain-course-evidence-archive`.

## 6. Stop conditions for S2, in one place

- Plan (resits): any delete or replace; any `aws_kms_` line other than the create of
  `aws_kms_key.emr_ebs[0]` and `aws_kms_alias.emr_ebs[0]`; any non-no-op line for the
  evidence archive key or alias; `aws_kms_grant.emr_spot[0]`; any `aws_neptune_`,
  `aws_lb`, `aws_ecs_service` or `aws_s3_bucket` change; `aws_sfn_state_machine.bounded`
  other than update in place; no `planSha256`.
- Gate: a `<` left, a duplicate field, a count other than stated in section 4.
- Staging: not `VERIFIED` with four `CREATED` and the sample `EXISTING`.
- Deploy: not `WORKFLOW_VERIFIED`; a stale-plan refusal; any resource count other than
  27 added, 2 changed, 0 destroyed.
- Any new spend beyond $0.71, any write outside the plan, or an expired session mid-step:
  stop, keep every receipt, and report; never re-sign or rerun an upload by hand.

## 7. What S3 needs from S2

- `OUT/hadoop-034d2af.json` with `status` `WORKFLOW_VERIFIED`, its SHA-256 and its
  `workflow.versionArn` (section 5 post-apply block prints both).
- `OUT/stage-034d2af.json` `VERIFIED`: the four 034d2af objects the workflow HEADs first.
- `IN/course-hadoop-034d2af.tfplan` unchanged (S3 hashes it against
  `APPROVED-PLAN-SHA256`).
- The five S2 gate lines unchanged; the human adds these seven lines below them and
  commits on main (the two `<...>` values come from the S2 receipt; fill them before the
  section 4 `grep '<'` check, which must then print nothing):

```text
APPROVED-RUN-ID: p14-hadoop-1
APPROVED-AWS-ACCOUNT: 762197749394
APPROVED-AWS-PROFILE: scholarchain-project
APPROVED-STATE-MACHINE-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline
APPROVED-STATE-MACHINE-VERSION-ARN: <workflow.versionArn in OUT/hadoop-034d2af.json>
APPROVED-DEPLOYMENT-RECEIPT-SHA256: <shasum -a 256 of OUT/hadoop-034d2af.json>
APPROVED-RUN-LIMIT-USD: 0.70
```

- `APPROVED-RUN-LIMIT-USD` 0.70: `approved_run` needs estimate (0.70) at or under the limit
  at or under `BUDGET-REMAINING-USD` (24.89); the run is inside the S2 estimate.
- `p14-hadoop-1` is unused: the machine has never run an execution.
- deploy-engineer, S3 run:

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/run-bounded-pipeline.sh --environment course --account 762197749394 \
  --profile scholarchain-project --human-gate docs/agent-runs/phase-14/human-gate.md \
  --state-machine-arn arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline \
  --run-id p14-hadoop-1 \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-hadoop-034d2af.tfplan \
  --deployment-receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-034d2af.json \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-run-034d2af.json \
  --wait-seconds 3900
```

- 3900 is the most this binding allows (`executionSeconds` 3420 plus 480 readback).
- Stop if: not `SUCCEEDED` with the verified readback (264 J09 rows, 0 rejected, 107 pairs)
  and `clusterTermination.state` `TERMINATED`.
  A poll timeout is resumed with `--resume` and a new receipt path
  (`OUT/hadoop-run-034d2af-resume-1.json`); it never starts a second run.
  An EMR denial parks EMR; NAT then bills about $0.05 an hour until a NAT-off plan.
- After S3 the NAT gateway, its address and the EMR EBS key keep billing until S4 or a
  NAT-off sitting; the T3 S4 lines start from this state.

## 8. S3 EMR evidence download (read-only, after the S3 run receipt exists)

Small files for committing as evidence: EMR cluster and step descriptions, the Hadoop
counters, run manifests, stage receipts, driver result, publication index and seal, and the
EMR step logs.
It reads the cluster ID from the run receipt; cost is a few dozen GET and LIST requests and
well under 1 MB of transfer, under $0.001.
EMR copies the step logs to S3 at termination; if `steps` comes back empty, wait five
minutes and rerun only that `aws s3 sync` line (sync is idempotent).

```sh
set -euo pipefail
ev=/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/p14-hadoop-1-evidence
mkdir "$ev"
cid="$(python3 -I -c 'import json,sys; r=json.load(open(sys.argv[1]))
assert r["runId"] == "p14-hadoop-1" and r["status"] == "SUCCEEDED", r["status"]
print(r["output"]["clusterId"])' \
  /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/hadoop-run-034d2af.json)"
[[ "$cid" =~ ^j-[A-Z0-9]+$ ]]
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
  "$ev/emr-logs/steps/" --region us-east-2 --profile scholarchain-project --no-cli-pager
python3 -I -c 'import hashlib,pathlib,sys; root=pathlib.Path(sys.argv[1])
files=sorted(p for p in root.rglob("*") if p.is_file() and p.name != "SHA256SUMS")
lines=[hashlib.sha256(p.read_bytes()).hexdigest()+"  "+str(p.relative_to(root)) for p in files]
(root/"SHA256SUMS").write_text("\n".join(lines)+"\n"); print(len(files),"files")' "$ev"
grep -c '_counters.json' "$ev/SHA256SUMS"
tail -2 "$ev/emr-log-listing.txt"
```

- Expected: 4 `_counters.json` files (one per job: J01, J07, J08, J09) and the step logs
  (`controller.gz`, `stderr.gz`, `stdout.gz`, `syslog.gz` per step); the Hadoop client
  prints each job's counters into the step `syslog.gz`.
- The listing's `Total Size` shows the whole EMR log prefix; the YARN container logs under
  `containers/` are left in S3 unless the human asks for them (they are larger and repeat
  the counters).
- No secret value reaches EMR (the workflow passes no secret ARN or value to the cluster);
  still, review the files before committing.
- Committing: documentation-engineer copies `p14-hadoop-1-evidence/` unchanged into the
  phase 14 folder at the milestone; no other agent writes a phase folder.
