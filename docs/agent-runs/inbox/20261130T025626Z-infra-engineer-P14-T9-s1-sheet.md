# P14-T9 S1 resit sheet, release commit 4341029 (infra-engineer, 2026-11-30)

Report: `20261130T025626Z-infra-engineer-P14-T9.md`.
This replaces the T6 S1 sheet (`20261129T212054Z-infra-engineer-P14-T6-s1-sheet.md`) for
commit `43410296af148b364a8bb6b25bc6bef1de355f4f`.
The S1 gate on main (`ac8469d`) is for 0f32377 and is stale; this sheet's section 3 is its
full replacement.
The T6 sheet's section 8 (S7 runbook lines) stands unchanged.
Nothing here is approved, and nothing here has written to AWS.

## Conventions

- `REL` is `/Users/talha/dev/ScholarChain-release`; `IN` is
  `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`; `OUT` is
  `/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14`.
- `TOOLS` is `PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH`.
- `GATE` is `docs/agent-runs/phase-14/human-gate.md`, read from `refs/heads/main`.
- Live state: 153 of 154 foundation resources exist since the failed 0f32377 apply.
  The failed receipt `OUT/foundation.json` (`APPLY_UNKNOWN`) and its two logs stay as
  evidence; no command below writes to those paths.
- Staging dry run at 4341029 (done): `IN/hadoop-stage-manifest-4341029.json`, SHA-256
  `77f29a079692c9cd2d553774e6e5a923f69a5e2a0ffef799a1da429acc2a762a`, schema 3,
  five objects, commit 4341029, checkout ID unchanged.
  All five object digests equal the 0f32377 manifest; only the commit and keys moved.
- Foundation plan at 4341029 (done): `IN/course-foundation-4341029.tfplan`, planSha256
  `9f8684122fdb9c06f183fe5548975048bd878e4a026ac6af9cf1231e11f32cab`,
  1 to add, 0 to change, 0 to destroy, receipt cost `0.00`.
- `IN/course-foundation.tfvars` SHA-256
  `f5390a55427409fcdf8f8b5a84e8cf77f586ce39a222cdf390dad39357e984ec` (unchanged).
- The image push is not in S1 (Docker stays closed); it has its own lines before S6.

## 1. Human, before anything (no spend)

```sh
aws login --profile scholarchain-project
aws sts get-caller-identity --profile scholarchain-project --query Account --output text
git -C /Users/talha/dev/ScholarChain-release rev-parse HEAD
git -C /Users/talha/dev/ScholarChain-release status --porcelain --untracked-files=all
```

- Stop if: the account is not `762197749394`, `rev-parse` is not
  `43410296af148b364a8bb6b25bc6bef1de355f4f`, or `status` prints anything.

## 2. infra-engineer, foundation plan in REL (S3 lockfile only, $0.00), done in T9

Kept for the record and for any later resit (a new plan path each time).

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/plan.sh --environment course --account 762197749394 \
  --profile scholarchain-project --operation foundation \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --var-file /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-foundation.tfvars \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-foundation-4341029.tfplan \
  --cost-usd 0.00
```

- Receipt: `IN/course-foundation-4341029.tfplan.receipt.json`; `planSha256` in it is the
  gate value.
- Expected: exactly one action, the create of
  `aws_cloudwatch_dashboard.course["service-health"]`; 0 change, 0 destroy.
- Stop if (foundation plans from now on): any action other than that one create; any
  update, delete or replace line; any `aws_nat_`, `aws_neptune_`, `aws_lb` or
  `aws_ecs_service` line; any `aws_kms_` line (key and alias exist since the 0f32377
  apply); any `aws_sfn_state_machine` line at all.
  The idle `aws_sfn_state_machine.bounded` (`scholarchain-course-bounded-pipeline`)
  already exists, so a foundation plan must leave it no-op; only the S2 enable plan may
  update it, in place, and never replace or delete it.
- Cost `0.00`, why: the one create is the third CloudWatch dashboard; the account has two
  (`scholarchain-course-elasticity`, `scholarchain-course-pipeline`), and the free tier
  covers 3 dashboards of up to 50 metrics each (service-health has 31 metric rows).
  PutDashboard calls are free.
  The 153 live resources (mainly the archive KMS key, $1.00 a month) already bill since
  the failed apply, whether or not this plan applies; the T6 estimate of $0.15 through
  Dec 2 covers them and is not counted again.

## 3. Human: the exact S1 gate content (replaces the whole file)

No `<...>` values are left; paste as is.
Every field appears exactly once (the parser refuses duplicates).

```text
# Phase 14 human gate

## S1: foundation apply, staging upload, archive key preflight

Re-signed for 4341029 after the failed 0f32377 apply (OUT/foundation.json, APPLY_UNKNOWN).

APPROVED-COMMIT: 43410296af148b364a8bb6b25bc6bef1de355f4f
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: 9f8684122fdb9c06f183fe5548975048bd878e4a026ac6af9cf1231e11f32cab
COST-ESTIMATE-USD: 0.00
BUDGET-REMAINING-USD: 25.00
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: 43410296af148b364a8bb6b25bc6bef1de355f4f
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: 77f29a079692c9cd2d553774e6e5a923f69a5e2a0ffef799a1da429acc2a762a
APPROVED-STAGING-ATTEMPT-ID: p14-stage-2
APPROVED-STAGING-PUT-OBJECTS: sample,hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 25.00
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
```

- `BUDGET-REMAINING-USD` 25.00: no spend is known yet (billing has not shown any), so it
  is 25.00 minus 0.00.
  The live foundation accrues about $0.03 a day (the KMS key) since 2026-11-30 02:29Z;
  the human may write a lower figure, and the scripts only need each cost at or under it.
- `STAGING-BUDGET-REMAINING-USD` is `BUDGET-REMAINING-USD` minus `COST-ESTIMATE-USD`
  (25.00 minus 0.00); if the human lowers the budget line, write the same difference.
- `APPROVED-STAGING-ATTEMPT-ID` `p14-stage-2`: `p14-stage-1` was never used (no
  `attempt-p14-stage-1.json` claim in the local staging state, no PUT on AWS), so it
  would work, but a new ID ties every staging claim and receipt to this gate only and
  can never be read as the stale 0f32377 approval.
- `ARCHIVE-KEY-RETIREMENT-DATE` 2026-12-28 is the human's signed value, carried over.
- S1 resit total: $0.01 new (foundation $0.00, staging $0.01, preflight under $0.0001),
  plus the running accrual of the live foundation above.

## 4. Human: commit the gate on main

```sh
cd /Users/talha/dev/ScholarChain
git switch main
git status --porcelain --untracked-files=all
"${EDITOR:-vi}" docs/agent-runs/phase-14/human-gate.md
grep -n '<' docs/agent-runs/phase-14/human-gate.md
grep -c '^APPROVED-PLAN-SHA256: [0-9a-f]\{64\}$' docs/agent-runs/phase-14/human-gate.md
grep -c '43410296af148b364a8bb6b25bc6bef1de355f4f' docs/agent-runs/phase-14/human-gate.md
grep -c '0f323772d18261eefa75730dbc4d7c4b36f706d1' docs/agent-runs/phase-14/human-gate.md
git add -- docs/agent-runs/phase-14/human-gate.md
git commit -m 'docs(phase-14): re-sign the S1 gate for 4341029' \
  -m 'phase 14, human gate S1 resit: foundation apply, staging upload, archive key preflight'
git show refs/heads/main:docs/agent-runs/phase-14/human-gate.md | head -8
```

- Stop if: `status` prints anything before the edit, the first `grep` prints a line, the
  second does not print `1`, the third does not print `3`, or the fourth does not print
  `0`.

## 5. deploy-engineer, S1 (in REL, each in a fresh shell, in this order)

New receipt paths only: `deploy.sh` and the staging upload refuse an existing receipt
path, and `OUT/foundation.json` stays as the failed-apply evidence.

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/deploy.sh --environment course --account 762197749394 \
  --profile scholarchain-project \
  --backend-config /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/backend.hcl \
  --plan /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/course-foundation-4341029.tfplan \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/foundation-4341029.json
```

- Logs, if kept: `OUT/foundation-4341029.log` and `OUT/foundation-4341029.nocolor.log`,
  never the 0f32377 names.
- Stop if: exit is not 0 or the receipt `status` is not `APPLIED`.
  Terraform refuses the saved plan as stale if the state changed after T9's plan; that is
  a stop and needs a new plan and gate, never a raw apply.

```sh
cd /Users/talha/dev/ScholarChain-release && \
PATH=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools:$PATH \
bash scripts/run-bounded-pipeline.sh --stage --upload --environment course \
  --account 762197749394 --profile scholarchain-project \
  --manifest /Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14/hadoop-stage-manifest-4341029.json \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/stage-4341029.json
```

- Stop if: exit is not 0 or the receipt `status` is not `VERIFIED`.
  A missing PUT needs a new attempt ID in the gate (a human edit and commit);
  `--resume` with a new receipt path (for example `OUT/stage-4341029-resume-1.json`) is
  read-only and is the only retry without one.

```sh
aws kms describe-key --key-id alias/scholarchain-course-evidence-archive \
  --region us-east-2 --profile scholarchain-project \
  --query '[KeyMetadata.Arn,KeyMetadata.KeyState,KeyMetadata.KeySpec]' --output text
```

- Stop if: not
  `arn:aws:kms:us-east-2:762197749394:key/35048336-a90f-4ef0-beaf-0f1e492ae0f5`,
  `Enabled`, `SYMMETRIC_DEFAULT` (the key ID is the one the failed apply log names).
  This ARN is S7's `APPROVED-WINDOW-ARCHIVE-KMS-ARN`.

## 6. Archive key preflight (post-S1)

Who, why and cost as in the T6 sheet section 6; only the commit and the file names move.

```sh
set -euo pipefail
out=/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14
bucket=scholarchain-course-762197749394-us-east-2-report
key=windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
p="$out/archive-preflight-4341029"
for f in "$p.txt" "$p-put.json" "$p-head.json" "$p-readback.txt" "$p-get.json"; do
  test ! -e "$f"
done
aws_c=(aws --profile scholarchain-project --region us-east-2 \
  --cli-connect-timeout 5 --cli-read-timeout 15 --no-cli-pager)
key_arn="$("${aws_c[@]}" kms describe-key \
  --key-id alias/scholarchain-course-evidence-archive \
  --query KeyMetadata.Arn --output text)"
printf 'scholarchain p14 S1 archive key preflight 4341029\n' > "$p.txt"
sum="$(openssl dgst -sha256 -binary "$p.txt" | base64)"
"${aws_c[@]}" s3api put-object --bucket "$bucket" --expected-bucket-owner 762197749394 \
  --key "$key" --body "$p.txt" --if-none-match '*' \
  --server-side-encryption aws:kms --ssekms-key-id "$key_arn" \
  --checksum-algorithm SHA256 --checksum-sha256 "$sum" > "$p-put.json"
"${aws_c[@]}" s3api head-object --bucket "$bucket" --expected-bucket-owner 762197749394 \
  --key "$key" --checksum-mode ENABLED > "$p-head.json"
"${aws_c[@]}" s3api get-object --bucket "$bucket" --expected-bucket-owner 762197749394 \
  --key "$key" --checksum-mode ENABLED "$p-readback.txt" > "$p-get.json"
cmp "$p.txt" "$p-readback.txt"
python3 -I -c 'import json,sys; h=json.load(open(sys.argv[1]))
assert h["ServerSideEncryption"] == "aws:kms", h
assert h["SSEKMSKeyId"] == sys.argv[2], h
assert h["ChecksumSHA256"] == sys.argv[3], h
assert not h.get("BucketKeyEnabled"), h
print("==> archive key preflight VERIFIED")' \
  "$p-head.json" "$key_arn" "$sum"
```

- Stop if: any command fails or the last line is not `==> archive key preflight VERIFIED`.
  An `AccessDenied` or `KMS.AccessDeniedException` on the PUT or GET means S7 cannot
  archive: park S4 to S7 and route the key policy to infra-engineer.
  A `PreconditionFailed` (412) means the object already exists: read it with the HEAD and
  GET only, never a second PUT.

## 7. deploy.sh accepts this plan over the partial state (from the code at 4341029)

Nothing in the deploy path reads `OUT/foundation.json` or any earlier deploy receipt, so
the `APPLY_UNKNOWN` receipt neither blocks nor feeds this apply.

- `scripts/deploy.sh:9` execs `scripts/lib/phase12_ops.py deploy`.
- `phase12_ops.py:668` `output = new_receipt(args.receipt)`; `new_receipt` at `:158-162`
  only requires that the new path does not exist in a writable directory.
  The old receipt path cannot be reused, which is why section 5 names
  `foundation-4341029.json`.
- `APPLY_UNKNOWN` occurs once in `phase12_ops.py`, at `:696`, where `deploy` writes it as
  the initial status of its own new receipt; no code reads it back.
- `:594-607` `candidate`: `clean_commit` (`:123-124`, clean tree, HEAD) and the plan's own
  sidecar receipt bind account, region, environment, commit, planSha256 and backend SHA;
  `approvals` (`:250-262`) binds gate commit, plan SHA, `COST-ESTIMATE-USD` equal to the
  receipt's `0.00`, and cost at or under `BUDGET-REMAINING-USD`.
- `:686-688` re-reads the saved plan with `inspect_plan` and requires the same summary
  (`create 1, update 0, delete 0`).
  In `change_summary`, `:363` skips the 153 `no-op` entries, and `:385-387` refuses any
  delete or replace (none planned).
  `:538` requires zero active runtime tasks (none planned).
- `:549-552`: `bounded_pipeline` is null in the foundation tfvars, so no workflow capture
  runs, and `:718` sets `APPLIED` after the apply at `:717`; `:737-738` writes the
  receipt in all cases.
- Terraform itself applies a saved plan only against the state serial it was planned on,
  so the 153 live resources are the planned baseline.

## 8. Stop conditions for the S1 resit, in one place

- Section 1: wrong account, `REL` not at 4341029 in full, or a dirty `REL`.
- Section 2 (later resits): any line named in its stop list, or no `planSha256`.
- Section 4: a `<` left in the gate, a duplicate field, a line count other than stated.
- Section 5: foundation receipt not `APPLIED`; staging receipt not `VERIFIED`; the key not
  the named ARN, `Enabled`, `SYMMETRIC_DEFAULT`.
- Section 6: no `==> archive key preflight VERIFIED` line.
- Any new spend beyond $0.01, any write outside the plan, or an expired session mid-step:
  stop, keep every receipt, and report; never re-sign or rerun an upload by hand.
