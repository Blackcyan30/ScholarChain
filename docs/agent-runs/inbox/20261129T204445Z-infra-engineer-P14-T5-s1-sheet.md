# P14-T5 final S1 sheet, release commit 82f3dd5 (infra-engineer, 2026-11-29)

Report: `20261129T204445Z-infra-engineer-P14-T5.md`.
This replaces the S1 section of the T3 runbook and the T4 addendum; every other sitting
stands as written there, with `82f3dd5b0f8103d5e868dd48b11e53772e15cf62` for `<NEW>`.
Nothing here is approved, and nothing here has written to AWS.
The foundation plan is NOT made yet: the AWS session expired (P14-T5 step 2, BLOCKED-ON).
Its SHA-256 is the one open value below.

## Conventions

- `REL` is `/Users/talha/dev/ScholarChain-release`; `IN` is
  `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`; `OUT` is
  `/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14`.
- `TOOLS` is `PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH`.
- `GATE` is `docs/agent-runs/phase-14/human-gate.md`, read from `refs/heads/main`.
- Staging dry run at 82f3dd5 (done): `IN/hadoop-stage-manifest-82f3dd5.json`, SHA-256
  `b563474d8b98ca72ae923c5cab4c242cb45e1f73f70be0647662469c197b7234`, schema 3,
  five objects, commit 82f3dd5.
- `IN/course-foundation.tfvars` SHA-256
  `f5390a55427409fcdf8f8b5a84e8cf77f586ce39a222cdf390dad39357e984ec` (unchanged since T4).
- The image push is not in S1 (Docker stays closed); it moves to its own lines before S6.

## 1. Human, before anything (no spend)

```sh
aws login --profile scholarchain-project
aws sts get-caller-identity --profile scholarchain-project --query Account --output text
git -C /Users/talha/dev/ScholarChain-release switch --detach \
  82f3dd5b0f8103d5e868dd48b11e53772e15cf62
git -C /Users/talha/dev/ScholarChain-release rev-parse HEAD
git -C /Users/talha/dev/ScholarChain-release status --porcelain --untracked-files=all
```

- Stop if: the account is not `762197749394`, `rev-parse` is not `82f3dd5b0f81...4cee62`
  in full (`82f3dd5b0f8103d5e868dd48b11e53772e15cf62`), or `status` prints anything.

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
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-foundation-82f3dd5.tfplan \
  --cost-usd 0.15
```

- Receipt: `IN/course-foundation-82f3dd5.tfplan.receipt.json`; `planSha256` in it is the
  gate value.
- Stop if: any delete or replace line; any `aws_nat_`, `aws_neptune_`, `aws_lb` or
  `aws_ecs_service` line; any `aws_kms_` line other than the two creates
  `aws_kms_key.evidence_archive` and `aws_kms_alias.evidence_archive`
  (in particular `aws_kms_key.emr_ebs[0]`, which belongs to S2); the planned key policy
  names a principal other than `arn:aws:iam::762197749394:root` or an `aws:PrincipalArn`
  other than `arn:aws:iam::762197749394:role/managed/AccountFullAccessRole`.

## 3. Human: the exact S1 gate content

Fill the three `<...>` values, then check that no `<` is left.
Every field must appear exactly once in the file (the parser refuses duplicates).

```text
# Phase 14 human gate

## S1: foundation apply, staging upload, archive key preflight

APPROVED-COMMIT: 82f3dd5b0f8103d5e868dd48b11e53772e15cf62
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: <planSha256 in IN/course-foundation-82f3dd5.tfplan.receipt.json>
COST-ESTIMATE-USD: 0.15
BUDGET-REMAINING-USD: <remaining budget, at least 0.16; 25.00 by the human's statement>
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: 82f3dd5b0f8103d5e868dd48b11e53772e15cf62
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: b563474d8b98ca72ae923c5cab4c242cb45e1f73f70be0647662469c197b7234
APPROVED-STAGING-ATTEMPT-ID: p14-stage-1
APPROVED-STAGING-PUT-OBJECTS: sample,hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.85
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/82f3dd5b0f8103d5e868dd48b11e53772e15cf62/s1-archive-key-probe.txt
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
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-foundation-82f3dd5.tfplan \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/foundation.json
```

- Stop if: exit is not 0 or the receipt `status` is not `APPLIED`.

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/run-bounded-pipeline.sh --stage --upload --environment course \
  --account 762197749394 --profile scholarchain-project \
  --manifest /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/hadoop-stage-manifest-82f3dd5.json \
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

## 6. Archive key preflight (reviewer item 1)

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
key=windows/preflight/82f3dd5b0f8103d5e868dd48b11e53772e15cf62/s1-archive-key-probe.txt
aws_c=(aws --profile scholarchain-project --region us-east-2 \
  --cli-connect-timeout 5 --cli-read-timeout 15 --no-cli-pager)
key_arn="$("${aws_c[@]}" kms describe-key \
  --key-id alias/scholarchain-course-evidence-archive \
  --query KeyMetadata.Arn --output text)"
printf 'scholarchain p14 S1 archive key preflight 82f3dd5\n' > "$out/archive-preflight.txt"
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

## 7. After S1

- S2's plan follows the T3 runbook with `82f3dd5...` for the commit, made in `REL`.
- `BUDGET-REMAINING-USD` for S2 is the S1 line minus 0.16 (24.84 from 25.00).
