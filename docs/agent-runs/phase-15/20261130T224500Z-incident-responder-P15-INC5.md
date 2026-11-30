HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier, per work order)

STATUS: BLOCKED-ON
OWNER: incident-responder
WORK ORDER: P15-INC5 (why the 20:15Z submit came back Unknown)
FILES CREATED: none besides this report
FILES MODIFIED: none
COMMANDS RUN:
- aws neptune: describe-db-clusters, describe-db-instances, describe-db-subnet-groups.
- aws ec2: describe-security-groups, describe-vpc-endpoints, describe-route-tables.
- aws iam: list-role-policies, list-attached-role-policies.
- aws cloudtrail lookup-events; aws cloudwatch get-metric-statistics (AWS/Neptune).
- aws ecs: describe-services, describe-task-definition.
- git show 8aa7b9e.
TEST RESULTS: none
VALIDATION RESULTS:
- (1) Code (Neptune.scala:264-282 at 8aa7b9e):
  - After reserve, every failure maps to `Unknown`: any exception (4xx, connection refused, TLS or host error, timeout) and any 200 whose `loadId` is missing or invalid.
  - The exception text is thrown away, so the log line says only `held-unknown`.
  - Only failures before the SDK call, in the source `confirmCurrent`, release the claim and give `failed`, exit 1. No path gives Failed or Refused after the POST.
- (2) AWS:
  - In the 20:15Z five-minute bucket, LoaderRequestsPerSec shows exactly one request, the only nonzero point from 18:00Z to 20:50Z. So the submit reached Neptune.
  - TotalClientErrorsPerSec equals TotalRequestsPerSec in every bucket from 20:05Z to 20:25Z, so every Neptune request was a 4xx. That includes the graph:3 readiness probes; graph keeps being replaced.
  - So the submit got a fast 4xx: a client error, not a network fault.
  - Ruled out:
    - Network: loader SG to Neptune SG on 8182 both ways; Neptune SG egress 443 to the S3 prefix list; S3 gateway endpoint on the Neptune route tables, open policy.
    - Bulk role: attached and ACTIVE; IAM auth is on; engine 1.4.7.1.
    - Terraform grants StartLoaderJob on the cluster/* (neptune_loader.tf:195-199). No PassRole is needed.
  - CloudTrail has no neptune-db data events.
- (3) No load is running:
  - LoaderRequestsPerSec and TotalRequestsPerSec were 0 at 18:45-19:00Z, so the 18:55Z submit never reached Neptune. It failed in the client.
  - The human is right.
ASSUMPTIONS: none
RISKS: I could not read the 4xx code or text: logs:GetLogEvents and iam:GetRolePolicy were denied, and the code drops the message. Graph and the loader both get 4xx, which suggests a shared IAM 403. A 400 on parameters (userProvidedEdgeIds with csv) or on the bulk role's exact s3:prefix list cannot be ruled out.
MANUAL ACTION REQUIRED:
- Human or deploy-engineer reads graph:3's error lines: a 403 there points to IAM.
- No Terraform-only fix can be named with evidence today.
BLOCKED-ON OWNER: service-engineer (log the Neptune error code and message at Neptune.scala:279-282, no secrets)
BLOCKED-ON EVIDENCE: "not authorized to perform: iam:GetRolePolicy on resource: role scholarchain-course-neptune-loader"
NEXT GATE: the graph log or the logged 4xx, then the fix.
