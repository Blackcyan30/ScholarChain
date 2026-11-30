# Phase 14 report (DRAFT)

Draft written 2026-11-30 before the Phase 14 boundary.
Finalized by documentation-engineer right after the Phase 14 query smoke passes and the
ingestion is launched.
Nothing is torn down at that boundary.
Every line starting with TODO waits for an event; its source is named on the line.

## Outcome

Phase 14 took the bounded course release from offline preparation to live AWS.
Release folder `~/dev/ScholarChain-release` is staged at the signed commits below.
The integrated Hadoop run `p15-hadoop-100k-2` on the 100k DBLP subset SUCCEEDED on EMR.
Its raw evidence is committed in this repository.
TODO after the Phase 14 query smoke: result (pass or fail), receipt path.
TODO after the ingestion launch: run ID, launch time, receipt path.

## Delivered: signed sittings and applies

All sittings ran in the release folder through `scripts/deploy.sh` after the human gate.
Each item links its deploy-engineer report in the inbox until the final filing.

- S1: foundation apply, staging upload, archive key preflight.
  Result: first apply FAILED at 153 of 154; R2 completed 154.
  The archive preflight PUT was not sent, so S7 archive access stayed unproven.
  Reports:
  [S1](../inbox/20261130T022940Z-deploy-engineer-P14-S1.md),
  [S1-R2](../inbox/20261130T030831Z-deploy-engineer-P14-S1-R2.md),
  [addendum](../inbox/20261130T030951Z-deploy-engineer-P14-S1-R2-addendum.md).
- S2: first try, plan A.
  Result: FAILED, NAT billing from 04:00Z.
  Report: [S2](../inbox/20261130T040402Z-deploy-engineer-P14-S2.md)
- S2 A: apply A.
  Result: COMPLETE.
  Report: [S2A](../inbox/20261130T045305Z-deploy-engineer-P14-S2A.md)
- S2 B: apply B.
  Result: COMPLETE.
  Report: [S2B](../inbox/20261130T060817Z-deploy-engineer-P14-S2B.md)
- S2 C: apply C with the corpus fetch.
  Result: COMPLETE.
  Report: [S2C](../inbox/20261130T065644Z-deploy-engineer-P14-S2C.md)
- S3: bounded run p14-hadoop-1 on the S3 sample.
  Result: FAILED at EMR validation, 0 instance hours.
  Report: [S3](../inbox/20261130T070415Z-deploy-engineer-P14-S3.md)
- S2 A': apply A' at bd2e574.
  Result: COMPLETE.
  Report: [A'](../inbox/20261130T075740Z-deploy-engineer-P14-S2A-PRIME.md)
- S2 B': apply B' at afba930.
  Result: BLOCKED-ON, live IAM read denied, then signed.
  Report: [B'](../inbox/20261130T083304Z-deploy-engineer-P14-S2B-PRIME.md)
- S2 C': apply C' at afba930, starts on.
  Result: COMPLETE.
  Report: [C'](../inbox/20261130T083944Z-deploy-engineer-P14-S2C-PRIME.md)
- S2 A'': apply A'' at 33b5690 (worker 2 x 27 rpm), staging p14-stage-8.
  Result: COMPLETE, 0 added 2 changed.
  Report: [A''](../inbox/20261130T101848Z-deploy-engineer-P15-A2.md)

- TODO after the Phase 14 query smoke: B'' apply report path (human sends the B'' move).
- TODO after the ingestion launch: remaining sittings from `STATUS.md` (S4 Neptune, S6,
  and S7 which is not run at the boundary) with their report paths and results.
- Other Phase 14 work: the offline release preparation (P14-T0 to T6) and its reviews
  are filed in this folder.
  The post-gate fixes P14-T21 to T28 are in the inbox.

## Failures and fixes

1. EMR service role trust (S3).
   Cluster `j-00956921DRGBBL6MPZHJ` ended `VALIDATION_ERROR`: the EMR service role
   `scholarchain-course-emr-service` is invalid, at 0 instance hours.
   Fix 30365aa widened the trust to the documented scope and added a launch tag.
   The cause was inferred from the docs and not proved by CloudTrail
   ([T23](../inbox/20261130T071228Z-infra-engineer-P14-T23.md)).
2. Source sha sentinel.
   The bounded input has no upstream checksum; fix afba930 accepts the unverified
   marker for bounded inputs.
   A read-only `head-object` on the raw sample was refused by the sandbox and not
   retried another way ([T24](../inbox/20261130T074545Z-infra-engineer-P14-T24.md),
   [T25](../inbox/20261130T080316Z-infra-engineer-P14-T25.md),
   [T26](../inbox/20261130T081029Z-infra-engineer-P14-T26.md)).
3. Launcher setup slips.
   The first launch of `p15-hadoop-100k-1` failed before any cloud call:
   `==> experiment failed: dirty working tree`.
   The experiment-engineer had run `python3` without `-B` in the release folder, which
   wrote `scripts/lib/__pycache__/`
   ([RUN-H](../inbox/20261130T112000Z-experiment-engineer-P15-RUN-H.md)).
   A shell without the toolchain also could not start terraform.
   Both are now the five-step release checkout preamble in the factory diff (gate packet).
   The run was relaunched under a new run ID, `p15-hadoop-100k-2`.
4. Titan pacing.
   The production Titan V2 quota is 60 rpm and not adjustable, the client made one
   attempt and the worker had no pacing
   ([T10](../inbox/20261130T092519Z-infra-engineer-P15-T10.md)).
   Fixes: Titan retries and batch pacing (storage, P15-T12 with R1 and R2),
   worker pacing (services, P15-T15 with R1 and R2) and a fail-closed fleet check
   at 55 rpm total
   ([T16](../inbox/20261130T100915Z-infra-engineer-P15-T16.md)),
   signed as 2 x 27 rpm in A''.
   TODO after the Phase 14 query smoke: measured embedding rate and any throttling seen.
5. Other: the first S1 apply stopped at 153 of 154 resources; the first S2 try left the
   NAT billing; the Docker image build was BLOCKED-ON the human opening Docker
   ([IMG](../inbox/20261130T065450Z-build-engineer-P14-IMG.md)).
   TODO after the ingestion launch: confirm the image build result and digest.

## Spend so far

- Human statement at kickoff: $0.00 of $25.
- A'' staging estimate: budget remaining 24.30
  ([A''](../inbox/20261130T101848Z-deploy-engineer-P15-A2.md)).
- NAT gateway: about $0.045 an hour from 04:00Z, still running at A''.
- KMS archive key: about $1.00 a month.
- Neptune: estimate about $1.49 for the 09:10 to 14:15 window the human set at 03:45;
  the 05:00 timeline replaces the window (decisions section 13).
- EMR p15-hadoop-100k-2: about $0.10 to $0.20, an estimate from the timeline, not
  billing data (16 normalized instance hours, up 936 s).
- TODO after the Phase 14 query smoke: actual spend from the AWS billing read, the
  remaining budget, and the estimate to the teardown.

## Evidence paths

- Integrated Hadoop run `p15-hadoop-100k-2`, SUCCEEDED, version `:5`, cluster
  `j-0476320106TQFZCU2QHB` (1 primary and 1 core m6g.xlarge, emr-7.14.0):
  report [RUN-H2](../inbox/20261130T123000Z-experiment-engineer-P15-RUN-H2.md).
- Committed EMR raw evidence: `experiments/p15-hadoop-100k-2/raw/`, 189 files, committed
  in 33b5690 (counters, receipts, manifests, step and container logs, cluster summary).
  The `.gz` data parts stay in S3 only.
- Counters (J01 to J09): works 101,999; mentions 301,597; teams 90,105; coauthor pairs
  609,304; J01 rejects 30,632 (unsupported record types and 1 missing field);
  J07 and J08 rejects 0; J09 input and accepted 1,404,602, rejects 0.
- Manifest SHA-256 `e97022ce5b03823077e2eafe35dc10f7943558c8a01cfc36f79720974b6a856b`.
- Output prefix
  `s3://scholarchain-course-762197749394-us-east-2-curated/`
  `pipeline-work/p15-hadoop-100k-2/hadoop/`.
- Failed attempts kept as evidence: `p14-hadoop-1` receipt SHA-256
  `81ef78491c3c231387e2a8aaab91ae01f13e401e4073b512ec4929e89410baea`;
  `p15-hadoop-100k-1` refused before any cloud call.
- TODO after the Phase 14 query smoke: smoke receipt path.
- TODO after the ingestion launch: ingestion receipt and execution ARN.
- TODO at the teardown: EMR counters and logs of later runs, committed as evidence.

## Deviations

- The S3 sample run `p14-hadoop-1` failed at EMR validation, at 0 instance hours and
  about $0 cost; its run ID is used up.
- Path b: after the failure, B' was bound straight to the 100k fetch and the integrated
  run became the first EMR launch ("go with path b, A' signed", decisions section 12).
- Rule 9 slip in P15-T10: an infra-engineer re-ran a hook-denied read-only check in t1
  with literal words.
  The human noted it and asked to keep it in the final report (decisions section 13).
- The sandbox refused several read-only calls (B' live IAM read, `head-object`); each
  was parked, none retried another way.

## Parked items (as of this draft)

- P14-B2: service-engineer report write denied; orchestrator copy in
  [digest-P14-SWEEP-SVC-orchestrator-copy.md](digest-P14-SWEEP-SVC-orchestrator-copy.md).
- P14-B3: `bash -n` check of the sheet shell blocks denied by a hook.
- F9: Spot task group at count 0 unproven ([P15-D1](../phase-15/deferred.md)).
- Open deferred items: [deferred.md](deferred.md) and [Phase 15](../phase-15/deferred.md).
- P15-B5 flaky test fix skipped by the human's decision.
- TODO at the boundary: re-read `STATUS.md` Parked and mark each item open or resolved
  with its evidence; P14-B1 (AWS session) was resolved by the human's login.

## Reports

TODO at the boundary: the full index of every report in step order after the inbox is
filed here (agent, STATUS, file link), per `docs/agent-runs/README.md`.
Reviews are already filed as `review-01` to `review-08`.
