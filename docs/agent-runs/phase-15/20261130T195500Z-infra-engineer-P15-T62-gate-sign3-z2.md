# P15-T62 gate, sign 3 at Z2 (loader, window and ingestion), the whole phase 15 file, DRAFT

Replaces `20261130T193000Z-infra-engineer-P15-T57-gate-sign3.md` (that was at Z).
Fill: `<CONFIG-DIGEST-Z2>` (as signed at sign 1), `<Z2-PLAN>` (as signed at sign 2), `<TASKDEF>`
(Terraform output `neptune_loader_launch.taskDefinitionArn` after the release), `<INGEST-MANIFEST>`
(`shasum -a 256 docs/agent-runs/phase-15/approved/p15-ingest-100k-1.json` on main), and the two
"landed" notes. The ingestion manifest commit is Z2 = 950e631187adae2b9b2a369b26df3611572fdc7b.
Nothing here is approved.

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

## Release at Z2: runtime 950e631 over the X pipeline, loader and three-Region ingestion window

Z2 = Z plus the dropped Cloud Map health check block (it forced a replacement on every plan).
The Z release (plan 15881536, image a58dd0e1) failed mid-apply when the AWS login expired
(receipt APPLY_UNKNOWN); the human pushed the errored state, untainted aws_lb.runtime[0]
(the ALB is live and active) and merged Z2. The Z image is unused.

Z2 image pushed and VERIFIED: <imageDigest short>. Release landed: <the deploy-engineer READY line
and receipt SHA-256>. Sign 3 approves the loader of window p15-spark-100k-2 and the
three-Region ingestion p15-ingest-100k-1.

APPROVED-COMMIT: 950e631187adae2b9b2a369b26df3611572fdc7b
APPROVED-ENVIRONMENT: course
APPROVED-IMAGE-CONFIG-DIGEST: <CONFIG-DIGEST-Z2>
IMAGE-PUSH-COST-ESTIMATE-USD: 0.01
APPROVED-PLAN-SHA256: <Z2-PLAN>
COST-ESTIMATE-USD: 2.20
BUDGET-REMAINING-USD: 18.56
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

- Budget: 20.77 at sign 1; 20.76 after the Z2 push (sign 2); 18.56 after the release (sign 3);
  16.58 after the loader (0.03) and ingestion (1.95); 16.48 after S7 (0.10).
