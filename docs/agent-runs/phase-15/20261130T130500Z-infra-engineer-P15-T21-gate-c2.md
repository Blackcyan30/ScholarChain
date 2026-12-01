# P15-T21 gate C'' at 6cc9fcf: starts on, then the integrated Spark run (infra-engineer)

Report: `20261130T130500Z-infra-engineer-P15-T21.md`.
Nothing here is approved, and nothing here has written to AWS.
`IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`.
`OUT` is `/Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14`.
Times are CST (UTC-6) on 2026-11-30 unless they end in `Z`.

## 1. Plan C''

- Plan `IN/course-p15-6cc9fcf-c2.tfplan`, planSha256
  `332b8289a9b90074a1fb0c995b78fe95a2aa9ed7a773a9af42cd585fe7a0f0d2`; receipt and shasum
  agree; plan time 2026-11-30T13:06:50Z.
- Tfvars `IN/course-p15-6cc9fcf-c2.tfvars`, SHA-256
  `c0d9dfb31eacace89095746ee06ce16f4675ec6088ca7000f9dfd560e52ec0be`: the applied B'' file
  with `pipeline_accepts_new_runs = false` removed, nothing else (cap 10500, admission
  `p15-spark-100k-1`, `launch_by` 2026-11-30T20:00:00Z).
- `Plan: 0 to add, 3 to change, 0 to destroy.`; `show -json` 3 updates, 191 no-ops.
  No replace, no delete; `stateful` and `high_cost` empty.

| Address | Action |
|---|---|
| `aws_sfn_state_machine.bounded` | update: `StartAt` `ValidateRequest`, the window states, cap 10500 and `launch_by` in the definition, `TimeoutSeconds` 7200, publish |
| `aws_iam_role_policy.pipeline_emr[0]` | update: the historical deny becomes `DenyExpiredWindowClusterStarts` (from 20:00:00Z) plus `DenyUnapprovedWindowClusterStarts` (tag not `p15-spark-100k-1`); adds describe of that one execution and read of the window-version parameter |
| `aws_ssm_parameter.pipeline_window_version[0]` | update: value set to the new version (known after apply) |

- Receipt: `pipelineVersioned` with definitionSha256
  `fb537a4dacfc516873c26e92af06fda391fd1de77a705ae14841bbc52e427f56`; no `emrDataFence`.
- Expected new version `:7` (B'' published none; live latest is `:6`); sign what the
  receipt shows.
- Drift is refresh only: the B'' Neptune cluster, instance and `data_graph_loader[0]`, and
  `aws_iam_role.pipeline`.
- The window check holds: 20:00:00Z is after the plan time and within plan + 8 h (21:06:50Z).

## 2. Gate content (replaces the whole phase 15 file)

Sign with the C'' plan:

```text
# Phase 15 human gate

## C'': starts on at 6cc9fcf, then the integrated Spark run p15-spark-100k-1

B'' landed: Neptune cluster-6U7NUCR4HNG6LV22LBQAUYJ3EY is available with its parameter
group in-sync, starts are off on :6, staging p14-stage-10 is VERIFIED and the image is
pushed. Step C'' enables starts for the one admitted run, before 14:00 CST.

APPROVED-COMMIT: 6cc9fcffc7877470bdcf3d5173767db91bdbf3c7
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: 332b8289a9b90074a1fb0c995b78fe95a2aa9ed7a773a9af42cd585fe7a0f0d2
COST-ESTIMATE-USD: 1.05
BUDGET-REMAINING-USD: 23.71
APPROVED-RUN-ID: p15-spark-100k-1
APPROVED-AWS-ACCOUNT: 762197749394
APPROVED-AWS-PROFILE: scholarchain-project
APPROVED-STATE-MACHINE-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline
APPROVED-RUN-LIMIT-USD: 1.05
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: 6cc9fcffc7877470bdcf3d5173767db91bdbf3c7
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: 68a83a81778c9c89263ec02bd5756311aef56235231d91740bcfc1963c2e311d
APPROVED-STAGING-ATTEMPT-ID: p14-stage-10
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 23.73
APPROVED-IMAGE-CONFIG-DIGEST: sha256:18959562facb318f06536eae037b45ea7369442f00740dd6a13fdaba0161fabf
IMAGE-PUSH-COST-ESTIMATE-USD: 0.01
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
```

- The staging, image and archive lines are carried unchanged as signed for B''.
  The image config digest is the `configDigest` in `OUT/image-6cc9fcf.json` (VERIFIED push).
  The B'' `POST-APPLY-CHECK` line is dropped: the read showed `in-sync`.

Added after the C'' apply, before the run (one line each, appended to the block):

```text
APPROVED-STATE-MACHINE-VERSION-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline:<N>
APPROVED-DEPLOYMENT-RECEIPT-SHA256: <C2-RECEIPT>
APPROVED-EXPERIMENT-MANIFEST-SHA256: <SPARK-MANIFEST>
```

- `<N>`: `workflow.versionArn` in the C'' deploy receipt in `OUT` (expected `7`).
- `<C2-RECEIPT>`: `shasum -a 256` of that deploy receipt.
- `<SPARK-MANIFEST>`: `shasum -a 256 docs/agent-runs/phase-15/approved/p15-spark-100k-1.json`
  on main, the manifest experiment-engineer writes from the C'' receipt (it pins the C''
  plan and receipt SHAs). Its `maxCostUsd` must be at least `APPROVED-RUN-LIMIT-USD` 1.05.

Cost and budget:
- 1.05 (unchanged model): EMR 2 x m6g.xlarge $0.386/h for the 7200 s execution plus
  termination, 2.17 h = 0.84; EBS 0.05; NAT and EIP 0.11; other 0.03 = 1.03 worst;
  expected about 0.44. Neptune during the run is in B''. The three updates are free.
- 23.71 = 24.28 - 0.55 (B'') - 0.01 (p14-stage-10) - 0.01 (image push).
  The receipts carry estimates only, no billed figure.
- `COST-ESTIMATE-USD <= APPROVED-RUN-LIMIT-USD <= BUDGET-REMAINING-USD` holds (1.05, 1.05,
  23.71). After C'' the release starts from 22.66.

Order after the human commits the gate on main:
1. deploy-engineer applies C'' with `scripts/deploy.sh`; the receipt must show the version.
2. experiment-engineer writes and the human commits the Spark manifest; the human adds the
   three lines above.
3. The run starts before 14:00 CST (the workflow and IAM refuse later starts); it can end
   by about 09:40 if it starts at 07:40.

Stop if: the apply is not `0 added, 3 changed, 0 destroyed`, the receipt has no new
version, or the run is started under any name other than `p15-spark-100k-1`.

## 3. Release plan readiness

`IN/p15-draft-release.tfvars` is filled except the Spark readback fields (`run_id`,
`manifest_sha256`, the loader `publication_index_sha256`), the metric label, and the
operator IPv4 recheck.
Make the release plan at or after 07:30 CST (13:30Z) so `runtime_stop_at` 21:30Z fits.
If it is earlier, the stop time is the plan time plus 7 h 55 min.
