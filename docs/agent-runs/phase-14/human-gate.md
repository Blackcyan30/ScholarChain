# Phase 14 human gate

## S2 step C of three: pipeline starts on at bcafbc8, with the Phase 15 corpus fetch job

Steps A and B landed (the launch deny, the IMDS security configuration, the fenced EMR data
grants and staging at bcafbc8). Step C enables and publishes the pipeline and creates the
corpus fetch job. The S3 run lines below wait for their two receipt lines.

APPROVED-COMMIT: bcafbc85a4f7fab10bf097dd268b4425a64b0c6f
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: 45d9de24fadd4cfc14053e7e8c594a432be894e2d8c466ff169767ce3f82f3dd
COST-ESTIMATE-USD: 0.70
BUDGET-REMAINING-USD: 24.71
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: bcafbc85a4f7fab10bf097dd268b4425a64b0c6f
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: 1852d60ca65f13d72a9d510443728f44712c46744ee1f1598d77593ee1f2b96c
APPROVED-STAGING-ATTEMPT-ID: p14-stage-5
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.72
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
APPROVED-RUN-ID: p14-hadoop-1
APPROVED-AWS-ACCOUNT: 762197749394
APPROVED-AWS-PROFILE: scholarchain-project
APPROVED-STATE-MACHINE-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline
APPROVED-RUN-LIMIT-USD: 0.70
APPROVED-STATE-MACHINE-VERSION-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline:2
APPROVED-DEPLOYMENT-RECEIPT-SHA256: 7c608b3b3e7b1b1c4b35488ed2c608e89580eedfaad787c5d5571cb7fb65a77d
