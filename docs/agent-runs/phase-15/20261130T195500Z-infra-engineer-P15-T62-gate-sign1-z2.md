# P15-T62 gate, sign 1 at Z2 (image), the whole phase 15 file

Base: main dc5fe52. Replace `<CONFIG-DIGEST-Z2>` with `image.configDigest` from
`/Users/talha/dev/ScholarChain-imageZ2/scripts/target/release/950e631187adae2b9b2a369b26df3611572fdc7b/package.json`.
Nothing here is approved. Budget 20.77 = 20.78 - 0.01 (the Z push).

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

APPROVED-COMMIT: 950e631187adae2b9b2a369b26df3611572fdc7b
APPROVED-ENVIRONMENT: course
APPROVED-IMAGE-CONFIG-DIGEST: <CONFIG-DIGEST-Z2>
IMAGE-PUSH-COST-ESTIMATE-USD: 0.01
BUDGET-REMAINING-USD: 20.77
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

Push (deploy-engineer): `cd /Users/talha/dev/ScholarChain-imageZ2 && source toolchain/env.sh && bash scripts/push-image.sh --environment course --account 762197749394 --profile scholarchain-project --human-gate docs/agent-runs/phase-15/human-gate.md --receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/image-950e631.json`
