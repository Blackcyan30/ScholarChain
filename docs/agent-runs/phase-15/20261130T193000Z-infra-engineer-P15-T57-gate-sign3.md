# P15-T57 gate, sign 3 (loader, window and ingestion), the whole phase 15 file, DRAFT

Base: the phase 15 gate on main at 481a418 (sign 2 signed). Nothing here is approved.
Fill `<TASKDEF>` = Terraform output `neptune_loader_launch.taskDefinitionArn` after the release
(form `arn:aws:ecs:us-east-2:762197749394:task-definition/<loader family>:<n>`), and
`<INGEST-MANIFEST>` = `shasum -a 256 docs/agent-runs/phase-15/approved/p15-ingest-100k-1.json` on
main once experiment-engineer's manifest is committed. Replace the "Release landed" line with
deploy-engineer's READY line.

```text
# Phase 15 human gate

## A at X: starts off at 76b58b1, staging p14-stage-11

p15-spark-100k-1 FAILED on the 4200 s Spark step. X adds the integrated Spark sizing and
window. Step A disables starts with the revision still 6cc9fcf (no fence); staging
p14-stage-11 writes the X release objects; B moves the revision to X under the fence with
a new admission; C enables starts.

A landed: "Apply complete! Resources: 0 added, 3 changed, 0 destroyed.", PipelineDisabled
live on :8, staging p14-stage-11 VERIFIED 844ff3e0.

## B at X: revision 76b58b1 under the EMR data fence, admission p15-spark-100k-2, starts off

B moves the EMR grants to the X release objects and admits the one new Spark run
p15-spark-100k-2 before launch_by 2026-11-30T20:00:00Z. Starts stay off; C enables them.

B landed: "Apply complete! Resources: 0 added, 3 changed, 0 destroyed.", fence observation
passed (revisionId 7aa3140a-d26b-4b03-b393-3a937a884640), starts off on :8.

## C at X: starts on, then the integrated Spark run p15-spark-100k-2

C enables starts for the one admitted run, which must start before 14:00 CST.

C landed: "Apply complete! Resources: 0 added, 3 changed, 0 destroyed.", version :9,
receipt fd6e625a; run p15-spark-100k-2 approved at b44f7c2 (manifest 3be1e4f0) and started.
p15-spark-100k-2 SUCCEEDED on EMR and published its sealed export; the runner's local readback
refused the 34.4 MB index (old 4 MiB cap). The Y image (b1b0af22) was pushed and is unused.

## Release at Z: runtime c964343 over the X pipeline, loader and three-Region ingestion window

Z = Y plus the readback, loader and replay caps, the query task at 2 vCPU and 16 GiB with a
600 s grace, and the 900 s deploy readiness wait.

Z image pushed and VERIFIED: imageDigest sha256:a58dd0e1 (config 45a8007c). The release plan
creates the runtime, ALB, loader task and alarms (65 add, 6 change, 0 destroy); the pipeline,
data fence grants and Neptune are no-ops.

Release landed: <the deploy-engineer READY line and receipt SHA-256>. Sign 3 approves the
loader of window p15-spark-100k-2 and the three-Region ingestion p15-ingest-100k-1.

APPROVED-COMMIT: c96434326a799c638c019ce27231ca2659604d6e
APPROVED-ENVIRONMENT: course
APPROVED-IMAGE-CONFIG-DIGEST: sha256:45a8007c1596253edf817b34a9edc152816f1c13d0db656cbdbf096b55ccc61b
IMAGE-PUSH-COST-ESTIMATE-USD: 0.01
APPROVED-PLAN-SHA256: 15881536adc27e31168606f49db4068bc4df90141c4d11e9ef989363908223a2
COST-ESTIMATE-USD: 2.20
BUDGET-REMAINING-USD: 18.58
APPROVED-WINDOW-ACCOUNT: 762197749394
APPROVED-WINDOW-PROFILE: scholarchain-project
APPROVED-WINDOW-RUN-ID: p15-spark-100k-2
APPROVED-WINDOW-LAUNCH-BY: 2026-11-30T20:00:00Z
APPROVED-WINDOW-BACKEND-SHA256: 6efcc2acb50c431de6159c26d08fecc7e8770d7212e9712fd953136e3385f25b
APPROVED-WINDOW-LOADER-SAMPLE: dblp-integrated-100k
APPROVED-WINDOW-LOADER-TASK-DEFINITION-ARN: <TASKDEF>
APPROVED-WINDOW-LOADER-CLUSTER-ARN: arn:aws:ecs:us-east-2:762197749394:cluster/scholarchain-course-runtime
APPROVED-WINDOW-LOADER-NEPTUNE-RESOURCE-ID: cluster-6U7NUCR4HNG6LV22LBQAUYJ3EY
APPROVED-WINDOW-LOADER-PUBLICATION-RUN-ID: run:c328ffc9a8715ef1457d82ae4bd7c4fb
APPROVED-LOADER-MAX-ATTEMPTS: 4
LOADER-COST-ESTIMATE-USD: 0.03
APPROVED-EXPERIMENT-MANIFEST-SHA256: <INGEST-MANIFEST>
APPROVED-EXPERIMENT-COST-LIMIT-USD: 1.95
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: 76b58b1b28c023c5977c839fc46875507b5d1e41
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: 844ff3e0a741d8c5017fdddca360c9b150a0975e136aeb84a58cbe2f33d0e89a
APPROVED-STAGING-ATTEMPT-ID: p14-stage-11
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 22.66
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
```

- Budget 18.58 = 20.78 - 2.20 (release). Then 18.55 after the loader, 16.60 after the
  ingestion, and 16.50 after S7 (0.10).
- The loader launcher reads the window and loader lines, the commit, environment and budget
  (`neptune_loader_launch.py:87-105`). The ingestion reads the experiment lines; the release
  plan and cost lines stay as signed.
- The backend SHA-256 was re-read today (`IN/backend.hcl`).
