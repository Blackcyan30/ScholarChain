# P14-T6 final S1 sheet, release commit 0f32377 (infra-engineer, 2026-11-29)

Report: `20261129T212054Z-infra-engineer-P14-T6.md`.
This replaces the T5 S1 sheet (`20261129T204445Z-infra-engineer-P14-T5-s1-sheet.md`) for
commit `0f323772d18261eefa75730dbc4d7c4b36f706d1`.
Every other sitting stands as written in the T3 runbook and the T4 addendum, with
`0f323772d18261eefa75730dbc4d7c4b36f706d1` for `<NEW>`; section 8 adds two S7 lines.
Nothing here is approved, and nothing here has written to AWS.
The foundation plan is NOT made yet (the AWS session is expired); its SHA-256 is the one
open value below.

## Conventions

- `REL` is `/Users/talha/dev/ScholarChain-release`; `IN` is
  `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`; `OUT` is
  `/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14`.
- `TOOLS` is `PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH`.
- `GATE` is `docs/agent-runs/phase-14/human-gate.md`, read from `refs/heads/main`.
- Staging dry run at 0f32377 (done): `IN/hadoop-stage-manifest-0f32377.json`, SHA-256
  `aaf23ac4e512a9c986eeecc266b940c81f7801f42202271b8f83d79ea4f20264`, schema 3,
  five objects, commit 0f32377.
  All five object digests equal the 82f3dd5 manifest; only the commit and keys moved.
- `IN/course-foundation.tfvars` SHA-256
  `f5390a55427409fcdf8f8b5a84e8cf77f586ce39a222cdf390dad39357e984ec` (unchanged).
- The image push is not in S1 (Docker stays closed); it moves to its own lines before S6.

## 1. Human, before anything (no spend)

```sh
aws login --profile scholarchain-project
aws sts get-caller-identity --profile scholarchain-project --query Account --output text
git -C /Users/talha/dev/ScholarChain-release fetch --quiet \
  /Users/talha/dev/ScholarChain-t1 track-1
git -C /Users/talha/dev/ScholarChain-release switch --detach \
  0f323772d18261eefa75730dbc4d7c4b36f706d1
git -C /Users/talha/dev/ScholarChain-release rev-parse HEAD
git -C /Users/talha/dev/ScholarChain-release status --porcelain --untracked-files=all
```

- The `fetch` is a no-op when `REL` is a worktree of the same repository.
- Stop if: the account is not `762197749394`, `rev-parse` is not
  `0f323772d18261eefa75730dbc4d7c4b36f706d1`, or `status` prints anything.

## 2. infra-engineer, foundation plan in REL (S3 lockfile only, $0.00)

Run in `REL`, not in the track worktree: the track worktree is dirty with this report, and
`plan.sh` refuses a dirty tree and binds the receipt to `HEAD`.

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/plan.sh --environment course --account 762197749394 \
  --profile scholarchain-project --operation foundation \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-foundation.tfvars \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-foundation-0f32377.tfplan \
  --cost-usd 0.15
```

- Receipt: `IN/course-foundation-0f32377.tfplan.receipt.json`; `planSha256` in it is the
  gate value.
- Stop if: any delete or replace line; any `aws_nat_`, `aws_neptune_`, `aws_lb`,
  `aws_ecs_service` or `aws_sfn_state_machine` line; any `aws_kms_` line other than the
  two creates `aws_kms_key.evidence_archive` and `aws_kms_alias.evidence_archive`
  (in particular `aws_kms_key.emr_ebs[0]`, which belongs to S2); the planned key policy
  names a principal other than `arn:aws:iam::762197749394:root` or an `aws:PrincipalArn`
  other than `arn:aws:iam::762197749394:role/managed/AccountFullAccessRole`.

## 3. Human: the exact S1 gate content

Fill the three `<...>` values, then check that no `<` is left.
Every field must appear exactly once in the file (the parser refuses duplicates).

```text
# Phase 14 human gate

## S1: foundation apply, staging upload, archive key preflight

APPROVED-COMMIT: 0f323772d18261eefa75730dbc4d7c4b36f706d1
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: <planSha256 in IN/course-foundation-0f32377.tfplan.receipt.json>
COST-ESTIMATE-USD: 0.15
BUDGET-REMAINING-USD: <remaining budget, at least 0.16; 25.00 by the human's statement>
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: 0f323772d18261eefa75730dbc4d7c4b36f706d1
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: aaf23ac4e512a9c986eeecc266b940c81f7801f42202271b8f83d79ea4f20264
APPROVED-STAGING-ATTEMPT-ID: p14-stage-1
APPROVED-STAGING-PUT-OBJECTS: sample,hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.85
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/0f323772d18261eefa75730dbc4d7c4b36f706d1/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: <YYYY-MM-DD, the first day the archive is no longer needed for grading>
```

- `STAGING-BUDGET-REMAINING-USD` is `BUDGET-REMAINING-USD` minus 0.15; write the
  difference if the budget line is not 25.00.
- S1 total: $0.16 (foundation and retention $0.05, archive key to Dec 2 $0.10,
  staging $0.01, preflight under $0.0001).
- `ARCHIVE-KEY-RETIREMENT-DATE` is a record, not parsed by any script.
  The key bills $1.00 per month until then.
  Retiring it needs a reviewed infra change first (`prevent_destroy`, no
  `ScheduleKeyDeletion` in the policy), then a 30-day deletion window; once deletion is
  scheduled the archive objects can no longer be read, so the date must be after grading.

## 4. Human: commit the gate on main

```sh
cd /Users/talha/dev/ScholarChain
git switch main
git status --porcelain --untracked-files=all
mkdir -p docs/agent-runs/phase-14
"${EDITOR:-vi}" docs/agent-runs/phase-14/human-gate.md
grep -n '<' docs/agent-runs/phase-14/human-gate.md
grep -c '^APPROVED-PLAN-SHA256: [0-9a-f]\{64\}$' docs/agent-runs/phase-14/human-gate.md
git add -- docs/agent-runs/phase-14/human-gate.md
git commit -m 'docs(phase-14): sign the S1 gate' \
  -m 'phase 14, human gate S1: foundation apply, staging upload, archive key preflight'
git show refs/heads/main:docs/agent-runs/phase-14/human-gate.md | head -5
```

- Stop if: `status` prints anything before the edit, the first `grep` prints a line, or
  the second does not print `1`.

## 5. deploy-engineer, S1 (in REL, each in a fresh shell, in this order)

```sh
mkdir -p /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/deploy.sh --environment course --account 762197749394 \
  --profile scholarchain-project \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-foundation-0f32377.tfplan \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/foundation.json
```

- Stop if: exit is not 0 or the receipt `status` is not `APPLIED`.

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/run-bounded-pipeline.sh --stage --upload --environment course \
  --account 762197749394 --profile scholarchain-project \
  --manifest /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/hadoop-stage-manifest-0f32377.json \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/stage.json
```

- Stop if: exit is not 0 or the receipt `status` is not `VERIFIED`.
  A missing PUT needs a new attempt ID in the gate (a human edit and commit);
  `--resume` with a new receipt path is read-only and is the only retry without one.

```sh
aws kms describe-key --key-id alias/scholarchain-course-evidence-archive \
  --region us-east-2 --profile scholarchain-project \
  --query '[KeyMetadata.Arn,KeyMetadata.KeyState,KeyMetadata.KeySpec]' --output text
```

- Stop if: not `arn:aws:kms:us-east-2:762197749394:key/<uuid>`, `Enabled`,
  `SYMMETRIC_DEFAULT`.
  This ARN is S7's `APPROVED-WINDOW-ARCHIVE-KMS-ARN`.

## 6. Archive key preflight (post-S1)

- Runs: deploy-engineer, right after section 5, under the signed
  `APPROVED-ARCHIVE-PREFLIGHT-KEY` line, as the operator role (`scholarchain-project`
  resolves to `managed/AccountFullAccessRole`, the only principal the key policy lets use
  the key).
- Proves before S4 what S7's watcher depends on: the bucket's create-only policy, the key
  policy's S3, role and object-ARN conditions, and the checksum readback.
- Cost: 1 PUT, 1 HEAD, 1 GET and 2 KMS requests (free tier), about 60 bytes stored;
  under $0.0001.
- The object stays: `windows/*` denies `DeleteObject` and `DeleteObjectVersion` to every
  principal, so it is kept with the archive until `scripts/cleanup.sh`.
- Its key, `windows/preflight/...`, cannot collide with the watcher's
  `windows/<commit>/<run-id>/...` keys.

```sh
set -euo pipefail
out=/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14
bucket=scholarchain-course-762197749394-us-east-2-report
key=windows/preflight/0f323772d18261eefa75730dbc4d7c4b36f706d1/s1-archive-key-probe.txt
aws_c=(aws --profile scholarchain-project --region us-east-2 \
  --cli-connect-timeout 5 --cli-read-timeout 15 --no-cli-pager)
key_arn="$("${aws_c[@]}" kms describe-key \
  --key-id alias/scholarchain-course-evidence-archive \
  --query KeyMetadata.Arn --output text)"
printf 'scholarchain p14 S1 archive key preflight 0f32377\n' > "$out/archive-preflight.txt"
sum="$(openssl dgst -sha256 -binary "$out/archive-preflight.txt" | base64)"
"${aws_c[@]}" s3api put-object --bucket "$bucket" --expected-bucket-owner 762197749394 \
  --key "$key" --body "$out/archive-preflight.txt" --if-none-match '*' \
  --server-side-encryption aws:kms --ssekms-key-id "$key_arn" \
  --checksum-algorithm SHA256 --checksum-sha256 "$sum" > "$out/archive-preflight-put.json"
"${aws_c[@]}" s3api head-object --bucket "$bucket" --expected-bucket-owner 762197749394 \
  --key "$key" --checksum-mode ENABLED > "$out/archive-preflight-head.json"
"${aws_c[@]}" s3api get-object --bucket "$bucket" --expected-bucket-owner 762197749394 \
  --key "$key" --checksum-mode ENABLED "$out/archive-preflight-readback.txt" \
  > "$out/archive-preflight-get.json"
cmp "$out/archive-preflight.txt" "$out/archive-preflight-readback.txt"
python3 -I -c 'import json,sys; h=json.load(open(sys.argv[1]))
assert h["ServerSideEncryption"] == "aws:kms", h
assert h["SSEKMSKeyId"] == sys.argv[2], h
assert h["ChecksumSHA256"] == sys.argv[3], h
assert not h.get("BucketKeyEnabled"), h
print("==> archive key preflight VERIFIED")' \
  "$out/archive-preflight-head.json" "$key_arn" "$sum"
```

- Stop if: any command fails or the last line is not `==> archive key preflight VERIFIED`.
  An `AccessDenied` or `KMS.AccessDeniedException` on the PUT or GET means S7 cannot
  archive: park S4 to S7 and route the key policy to infra-engineer.
  A `PreconditionFailed` (412) means the object already exists: read it with the HEAD and
  GET only, never a second PUT.

## 7. Stop conditions for S1, in one place

- Section 1: wrong account, `REL` not at 0f32377 in full, or a dirty `REL`.
- Section 2: any line named in its stop list, or no `planSha256` in the receipt.
- Section 4: a `<` left in the gate, a duplicate field, or the plan line count not `1`.
- Section 5: foundation receipt not `APPLIED`; staging receipt not `VERIFIED`; the key
  not `Enabled` `SYMMETRIC_DEFAULT` in account 762197749394.
- Section 6: no `==> archive key preflight VERIFIED` line.
- Any spend beyond $0.16, any write outside the plan, or an expired session mid-step:
  stop, keep every receipt, and report; never re-sign or rerun an upload by hand.

## 8. S7 runbook lines added from the sweep review

These two lines extend the T3 runbook S7 "Loader exit codes" list; nothing else changes.

Item 2, launcher exit 1 on a resume run:
- If any `OUT/loader.task-N.json` exists next to `OUT/loader.json` (a RunTask is
  recorded), exit 1 ("refused") means rerun the same launcher command, never a second
  launch: a fault in the pre-launch checks of a resume run reports exit 1, the launcher
  resumes the recorded task and never sends a second RunTask.
  Check with `ls /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/loader.task-*.json`.

Item 3, a loader task aged out of DescribeTasks without a receipt:
- Sign: the launcher exits 4 with `==> loader launch held: loader task <arn> aged out of
  DescribeTasks ... Operator stop: settle the window by hand from the loader log ...`.
  Every rerun gives the same answer, and the watcher would hold in `DRAIN_RETRY` until
  `WATCH-SECONDS` (7200) ends, while Neptune and NAT bill.
- deploy-engineer: stop the S7 sequence there (no query smoke, no `--teardown-window`
  start; if the watcher is already running, leave it, it writes nothing while it waits),
  run the read-only commands below, save their output in `OUT`, and report to the human.
- The human settles the window from that output and retires by the human-only path
  (`plan.sh --cleanup`, then `scripts/cleanup.sh`), without waiting for the watch.
  Neptune keeps its final snapshot and deletion-protection gates through that path.
- The Neptune load status is the `loadStatus` in the loader's one outcome document
  (`LOAD_COMPLETED` is terminal success; `LOAD_NOT_STARTED`, `LOAD_IN_QUEUE`,
  `LOAD_IN_PROGRESS` mean still running).
  The loader endpoint is private, so the Mac cannot query it, and a second loader launch
  is never the way to read it.
  If the status is still running, the human waits at most until `LAUNCH-BY` plus 3 hours
  and rereads the log; a load with no terminal status is recorded as unresolved.

```sh
set -euo pipefail
out=/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14
task_id=<the task ID: the last path part of the task ARN in the held message>
aws_c=(aws --profile scholarchain-project --region us-east-2 \
  --cli-connect-timeout 5 --cli-read-timeout 15 --no-cli-pager)
"${aws_c[@]}" ecs list-tasks --cluster scholarchain-course-runtime \
  --family scholarchain-course-neptune-loader --desired-status RUNNING \
  > "$out/aged-out-running.json"
"${aws_c[@]}" logs get-log-events \
  --log-group-name /scholarchain/course/ecs/neptune-loader \
  --log-stream-name "loader/neptune-loader/$task_id" --start-from-head --limit 1000 \
  > "$out/aged-out-loader-log.json"
"${aws_c[@]}" neptune describe-db-clusters --db-cluster-identifier scholarchain-course-graph \
  --query 'DBClusters[0].[DbClusterResourceId,Status,DeletionProtection]' --output text \
  > "$out/aged-out-neptune.txt"
python3 -I -c 'import json,sys
events=json.load(open(sys.argv[1]))["events"]
docs=[]
for e in events:
    try: v=json.loads(e["message"])
    except ValueError: continue
    if isinstance(v,dict) and "schemaVersion" in v and "outcome" in v: docs.append(v)
print("==> outcome documents", len(docs))
for d in docs: print("==> outcome", d.get("outcome"), d.get("loadId"), d.get("loadStatus"))' \
  "$out/aged-out-loader-log.json"
```

- Settled when: `aged-out-running.json` lists no task, there is exactly one outcome
  document, and the Neptune resource ID is the signed
  `APPROVED-WINDOW-LOADER-NEPTUNE-RESOURCE-ID`.
- Zero or more than one outcome document, or a running task: the load is unresolved;
  the human still retires (cost first) and records the window as not loaded.
- Who reads: deploy-engineer.
  Who settles and retires: the human only (`cleanup.sh` is never an agent's).
