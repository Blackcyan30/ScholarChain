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

## Release at Z3: runtime 8aa7b9e over the X pipeline, loader window re-opened to 22:00Z, starts off

Z2 applied but stayed APPLIED (pipeline binding at X), its query label did not match the metrics
rows and the loader submit timed out, so Neptune did not load; Z3 fixes all three.

### Earlier: release at Z2

Z2 = Z plus the dropped Cloud Map health check block (it forced a replacement on every plan).
The Z release (plan 15881536, image a58dd0e1) failed mid-apply when the AWS login expired
(receipt APPLY_UNKNOWN); the human pushed the errored state, untainted aws_lb.runtime[0]
(the ALB is live and active) and merged Z2. The Z image is unused.

APPROVED-COMMIT: 8aa7b9e9c6c8fc7b1c893b5961eb7958c3ed3f1a
APPROVED-ENVIRONMENT: course
APPROVED-IMAGE-CONFIG-DIGEST: sha256:55cc6629d40fe6674c17467be4b1b45c4c5dfdbaff1b27e0674b5c41bc0e5e30
IMAGE-PUSH-COST-ESTIMATE-USD: 0.01
APPROVED-PLAN-SHA256: 5f34085270919750d426311a8bf85c85bb1c6687c0d53be63776e198bd15cf65
COST-ESTIMATE-USD: 1.35
BUDGET-REMAINING-USD: 15.22
APPROVED-WINDOW-ACCOUNT: 762197749394
APPROVED-WINDOW-PROFILE: scholarchain-project
APPROVED-WINDOW-RUN-ID: p15-spark-100k-2
APPROVED-WINDOW-LAUNCH-BY: 2026-11-30T22:00:00Z
APPROVED-WINDOW-BACKEND-SHA256: 6efcc2acb50c431de6159c26d08fecc7e8770d7212e9712fd953136e3385f25b
APPROVED-WINDOW-LOADER-SAMPLE: dblp-integrated-100k
APPROVED-WINDOW-LOADER-TASK-DEFINITION-ARN: arn:aws:ecs:us-east-2:762197749394:task-definition/scholarchain-course-neptune-loader:3
APPROVED-WINDOW-LOADER-CLUSTER-ARN: arn:aws:ecs:us-east-2:762197749394:cluster/scholarchain-course-runtime
APPROVED-WINDOW-LOADER-NEPTUNE-RESOURCE-ID: cluster-6U7NUCR4HNG6LV22LBQAUYJ3EY
APPROVED-WINDOW-LOADER-PUBLICATION-RUN-ID: run:c328ffc9a8715ef1457d82ae4bd7c4fb
APPROVED-LOADER-MAX-ATTEMPTS: 4
LOADER-COST-ESTIMATE-USD: 0.03
APPROVED-EXPERIMENT-MANIFEST-SHA256: 540a5a8e48be0972094ad67383f060ff137d7088a9056db0ce5232859fb999a1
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
