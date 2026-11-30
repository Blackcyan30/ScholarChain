# Phase 14 human gate

## S2 step A' of three: pipeline starts off at bd2e574, EMR service role trust and launch tag

The S3 run p14-hadoop-1 failed at EMR validation with 0 instance hours. Step A' disables
new starts, widens the EMR service role trust to the documented scope and adds the
for-use-with-amazon-emr-managed-policies launch tag; then staging writes the bd2e574 release
objects. Step B' moves the revision under the fence; step C' enables starts.

APPROVED-COMMIT: bd2e574e5354e8332bb244e5ffde41ab59510bb6
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: acca4e4bc3a62961c3b297f6772d6c4cad999d8bb255e9ba2bf05490ad404ba8
COST-ESTIMATE-USD: 0.05
BUDGET-REMAINING-USD: 24.70
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: bd2e574e5354e8332bb244e5ffde41ab59510bb6
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: b2ec9eefbd7a29579e2b14791a64edb15c7e616728ae4729a274ef3e6acc7e88
APPROVED-STAGING-ATTEMPT-ID: p14-stage-6
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.65
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
