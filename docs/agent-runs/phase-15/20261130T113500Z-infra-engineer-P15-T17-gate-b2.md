# P15-T17 gate B'' at 67ea8b9 (infra-engineer)

Report: `20261130T113500Z-infra-engineer-P15-T17.md`.
Nothing here is approved, and nothing here has written to AWS.
`IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`.
Times are CST (UTC-6) on 2026-11-30 unless they end in `Z`.

## 1. Staging p14-stage-9 (dry run at 67ea8b9, exit 0)

- Manifest `IN/hadoop-stage-manifest-67ea8b9.json`, SHA-256
  `64b3f67ccce8099164a9a9d49a45ab38ff4ccd0e61a9de31387d325c3fdaa02e`; shasum agrees.
- Prefix `releases/67ea8b9bc19ab8f1ca789006742d01b510a99aec/jobs/`.
- sparkJar `checksumSHA256` `eWEPwal6XF9sveTkUhFZGaH4zbtUmE7Ms9TERHJucrE=` equals the tfvars.

## 2. The two B'' plans (identical except `max_vector_documents`)

| Cap | Plan file | planSha256 (receipt = shasum) | Plan time |
|---|---|---|---|
| 11000 | `IN/course-p15-67ea8b9-b2-11000.tfplan` | `e5109da3c624b529578fc46dcf50ec880332f9177f5b19e06eeb3819de2fbeaa` | 2026-11-30T11:51:37Z |
| 10500 | `IN/course-p15-67ea8b9-b2-10500.tfplan` | `ba4f7b593ea219eab3a7c54dd98dfef79408794e846c6d78bbecfa145ea4f7f9` | 2026-11-30T11:52:00Z |

- Tfvars SHA-256: 11000 `170065d5...f692c0`, 10500 `656d23dc...faa89c` (receipt
  `variablesSha256`); `diff` shows only the cap line and its header comment.
- Both: `Plan: 8 to add, 2 to change, 0 to destroy.`; `show -json` 8 creates, 2 updates,
  184 no-ops, no delete, no replace.
- The resource changes of the two plans are equal; only the `pipeline_run_binding`
  output differs (`maxVectorDocuments` 11000 or 10500).
- Creates: Neptune cluster, instance, parameter group and subnet group; `data_graph_loader[0]`,
  `neptune_bulk_read[0]` role and policy; `ssm_parameter.pipeline_window_version[0]`.
- Updates: `aws_iam_policy.data_emr` and `aws_iam_role_policy.pipeline_emr[0]` (policy only).
- Stateful: Neptune cluster and instance are created, nothing is replaced.
  `deletion_protection` false (the signed window waiver), final snapshot on, backups 1 day,
  encrypted, `db.serverless` 1 to 2.5 NCU, not public.
- Receipt: `emrDataFence` true; starts stay off; the workflow is a no-op (stays `:6`).
- Drift: `aws_iam_role.pipeline` only, as at A''. The archive key is a no-op.

## 3. Gate content (replaces the whole phase 15 file); sign ONE variant

Variant 10500 (recommended: about 20 min or more of ingestion margin, above 10,000):

```text
# Phase 15 human gate

## B'': Spark window, Neptune, admission p15-spark-100k-1, fenced at 67ea8b9, staging p14-stage-9

A'' landed: starts off on version :6 and staging p14-stage-8 is VERIFIED. Step B'' stages
p14-stage-9, then moves the pipeline to spark-j09 at 67ea8b9 bound to p15-hadoop-100k-2,
creates Neptune and the window with starts still off (EMR data fence). Step C'' enables.

APPROVED-COMMIT: 67ea8b9bc19ab8f1ca789006742d01b510a99aec
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: ba4f7b593ea219eab3a7c54dd98dfef79408794e846c6d78bbecfa145ea4f7f9
COST-ESTIMATE-USD: 0.55
BUDGET-REMAINING-USD: 24.29
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: 67ea8b9bc19ab8f1ca789006742d01b510a99aec
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: 64b3f67ccce8099164a9a9d49a45ab38ff4ccd0e61a9de31387d325c3fdaa02e
APPROVED-STAGING-ATTEMPT-ID: p14-stage-9
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 23.74
APPROVED-IMAGE-CONFIG-DIGEST: sha256:1a13be604516a80420063e6890fc4a767175d71c79f0e94c5389c5d5e54d6667
IMAGE-PUSH-COST-ESTIMATE-USD: 0.01
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
```

Variant 11000: the same block with these two changes only.

```text
APPROVED-PLAN-SHA256: e5109da3c624b529578fc46dcf50ec880332f9177f5b19e06eeb3819de2fbeaa
```

- The section heading stays; no other line changes.

Cost and budget:
- 0.55: Neptune at 1 NCU ($0.1608/h) from the B'' apply (about 06:20) to the release
  apply (about 08:45), 3.0 h worst = 0.48, plus NAT past the A'' estimate (A'' covered
  1.9 h, to about 06:10; C'' covers NAT from the Spark start) about 0.05.
  The IAM, SSM and subnet or parameter groups are free.
- 24.29 = 24.40 - 0.10 (A'') - 0.01 (p14-stage-8); the receipts show only estimates,
  nothing better.
- Staging balance 23.74 = 24.29 - 0.55 (the A'' pattern). After B'', staging and the image
  push the C'' block starts from 23.72.
- Image digest: read from `REL/scripts/target/release/67ea8b9.../package.json`
  (`image.configDigest`) while build-engineer was still packaging; sign only if its report
  shows the same digest, otherwise its value.

Order after the human commits the gate on main:
1. deploy-engineer: `run-bounded-pipeline.sh --stage --upload`, manifest
   `IN/hadoop-stage-manifest-67ea8b9.json`, the phase 15 gate, a new receipt.
2. deploy-engineer: `scripts/deploy.sh` with the signed plan (the fence observation is
   automatic); the image push can follow during B'' and the Spark run.
3. Every later file (C'', release, retire, ingestion manifest `maxChunks`) carries the
   same cap as the signed variant.

Stop if: the staging receipt is not `VERIFIED ... p14-stage-9 64b3f67c...`, or the apply
is not `8 added, 2 changed, 0 destroyed`, or it shows any replace or delete.

## 4. Window values for today

| Value | UTC | CST | Rule |
|---|---|---|---|
| `launch_by` (in both B'' plans) | 2026-11-30T20:00:00Z | 14:00 | before recording done (14:20), so the teardown is not held |
| `runtime_stop_at` (release) | 2026-11-30T21:30:00Z | 15:30 | at most release plan + 8 h, at least `launch_by` + 15 min |
| B'' capture start `<B2-TIME>` | 11:52:00Z (10500) or 11:51:37Z (11000) | 05:52 | `<B2-TIME> < L <= STOP`, at most 24 h |
| Hard stop | 2026-12-01T00:00:00Z | 18:00 | human |

- C'' plan: after 06:00 (L - 8 h) and before 14:00; in practice right after the B'' apply.
- Release plan: at or after 07:30 (STOP - 8 h) and before 14:00.
  If it is made between 06:35 and 07:30, set STOP = release plan time + 7 h 55 min.
  The loader lease end 20:15Z needs the release plan at or after 06:15.
- Ingestion: launch at most 10:40 (STOP - 4 h 50 min, `course_window.py:255-258`);
  08:50 gives 1 h 50 min of slack. D (45 min) launches by 13:55, E (30 min) by 14:10.
- Loader: at least 3 min before L, so by 13:57; planned about 08:45.
- Every non-retire plan (C'', release, any repair or extension) is made before 14:00;
  after L the workflow precondition (`workflow.tf:632-636`) refuses them.
- Retire plan: after the last apply and strictly before 20:00:00Z.
  Latest: start `plan.sh --window-retirement` by 13:55 (19:55Z); 13:59:59 is the hard
  limit (`plantimestamp()` must be before L).
  Best: make it as soon as the last apply is done (after the release and loader, about
  09:00), and remake it only if a later apply happens.
- Teardown: the watcher acts after 20:00:30Z and after `RECORDING-DONE-UTC` (about 14:20),
  so S7 runs about 14:20 to 15:15; tag at about 16:00; 2 h 45 min to the hard stop.

## 5. Experiment B (Spark-only burst on the 100k Hadoop output)

Not during the ingestion under this window, even though it uses EMR only and no Titan:
- The admission admits one execution: `runId` and execution name `p15-spark-100k-1`,
  started before L (`workflow.tf:23-27`), and IAM denies `RunJobFlow` unless the request
  tag `ScholarChainRun` is that run (`workflow_access.tf:140-146`).
  Execution names are unique per state machine, so a second run cannot reuse it.
- Admitting another run needs a new plan and apply mid-window: with the loader in state
  the view run must equal the admission run (`neptune_loader.tf:62-66`), and that apply
  would void the release smoke binding and the retire plan.
- `run_size` (integrated versus burst, the Spot task group) is a plan setting, and the
  Spot service-linked role `AWSServiceRoleForEC2Spot` is absent (`NoSuchEntity`, read
  today); creating it is a human IAM step.

So it runs before the release. Two ways:
- Cheapest: the admitted Spark run is the burst. Re-plan B'' with `run_size = "burst"`
  (Spark limit 10800 s, an empty Spot task group, managed scaling up to 2 Spot nodes);
  the Spark binding has no works floor, so the 100k output is accepted.
  Gate lines: the re-planned B'' block above (new SHA), and C'' with
  `APPROVED-RUN-ID: p15-spark-100k-1`, `APPROVED-RUN-LIMIT-USD: 1.95`, cost 1.95, plus
  the experiment manifest SHA that experiment-engineer writes for A and B together.
  Cost: worst 1.95 (3 h x (0.386 pair + 0.16 Spot) = 1.64, EBS 0.05, NAT 0.15, other
  0.03), so 0.90 over the integrated 1.05; expected 0.15 to 0.30 more.
  Time: about +0 to +1 h on the Spark step; no extra sitting.
- Separate run before B'' (no admission yet): two fenced plans (burst starts off, then
  starts on), run `p15-b-burst-1`, then B'' re-planned.
  Gate lines: two plan blocks, `APPROVED-RUN-ID`, `APPROVED-AWS-ACCOUNT`,
  `APPROVED-AWS-PROFILE`, `APPROVED-STATE-MACHINE-ARN`, `APPROVED-RUN-LIMIT-USD`, then
  `APPROVED-STATE-MACHINE-VERSION-ARN`, `APPROVED-DEPLOYMENT-RECEIPT-SHA256` and
  `APPROVED-EXPERIMENT-MANIFEST-SHA256`.
  Cost: worst 2.83, expected 1.20 (P15-T0 cuts list, rank 7).
  Time: about 2.5 h and 2 sittings; the ingestion slips to about 11:20 (past the 10:40
  launch limit for STOP 15:30), so it does not fit today with margin.
- Either way, 100k works may give no scale-out (a small job), and the edges stay under
  1,000,000; the written explanation of P15-T0 still applies.

## 6. One line

Yes: B'' through the S7 teardown fits today (teardown about 14:20 to 15:15, 2 h 45 min
before 18:00); the largest risk is the ingestion not draining inside its 240 min cap,
because no second ingestion can launch after 10:40, so sign the 10,500 variant.
