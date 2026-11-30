# Phase 15 human gate

## B'' re-plan: Spark window, Neptune, admission p15-spark-100k-1, fenced at 6cc9fcf, staging p14-stage-10

The 67ea8b9 B'' apply failed on the Neptune parameter group (APPLY_UNKNOWN; its free
resources landed). 6cc9fcf applies neptune_query_timeout at reboot. Step B'' stages
p14-stage-10, then finishes the window with starts still off. Step C'' enables.

APPROVED-COMMIT: 6cc9fcffc7877470bdcf3d5173767db91bdbf3c7
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: 12adb9e444330c7af04f2fdc865d8002533007dd197bffb80323de645cf8b0d9
COST-ESTIMATE-USD: 0.55
BUDGET-REMAINING-USD: 24.28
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
POST-APPLY-CHECK: aws neptune describe-db-clusters --db-cluster-identifier scholarchain-course-graph shows DBClusterParameterGroupStatus in-sync on every member
