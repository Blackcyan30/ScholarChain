HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier, per work order)

STATUS: BLOCKED-ON
OWNER: incident-responder
WORK ORDER: P15-INC6 (worker embeds at one Region's rate)
FILES CREATED: none besides this report
FILES MODIFIED: none
COMMANDS RUN: aws ecs describe-task-definition (worker:3), describe-services; aws cloudwatch get-metric-statistics AWS/Bedrock in us-east-2 and us-east-1; grep on modules/services and modules/storage and infra/terraform.
TEST RESULTS: none
VALIDATION RESULTS:
- (1) The worker:3 settings are right: 3 Regions (us-east-2, us-east-1, us-west-2), 13 rpm per worker, Titan v2 model, 4 of 4 workers running.
- (2) Only us-east-2 receives calls:
  - us-east-2: 260 calls per 5 min from 20:30Z to 21:00Z, about 52 a minute, which is 4 workers x 13 rpm. No throttles.
  - us-east-1: no calls and no client errors at all.
  - us-west-2: I could not read its metrics. The org's service control policy denied it explicitly: "with an explicit deny in a service control policy: arn:aws:organizations::712814647962:policy/o-0b6wshy6dk/service_control_policy/p-tyoh0mzn".
- (3) The code path is the multi-Region one (ProductionRuntime.scala:354-363).
  - A denied call in a non-primary Region marks that Region unhealthy for the rest of the process. It logs `embedding region marked unhealthy` and counts the denial under `deniedPerRegion` (BedrockTitanEmbedder.scala:230-240, 134-144).
  - A denial that IAM or the org policy blocks never reaches the model, so Bedrock does not count it as an invocation or an error. That matches the zeros.
- Cause:
  - us-west-2 is denied by the org's service control policy.
  - us-east-1 is very likely denied as well, either by the same policy or because Titan v2 model access is not enabled there.
  - Both are dropped after their first call, so each worker embeds only in us-east-2.
- (4) I could not read the worker log line (logs:GetLogEvents denied).
ASSUMPTIONS: The policy denies Bedrock in us-west-2, not only CloudWatch. For us-east-1, the policy versus model access is unresolved.
RISKS: No config or Terraform change fixes a denial set by the org policy. Raising the per-worker rate in us-east-2 is limited by the Titan quota of about 60 a minute there. I made no changes.
MANUAL ACTION REQUIRED: The human reads one worker log for `unhealthy region=` lines and the `deniedPerRegion` counts. For us-east-1, the human checks Bedrock model access for Titan v2 there. The human accepts about 52 embeds a minute for this run.
BLOCKED-ON OWNER: human (org policy and Bedrock model access are outside Terraform)
BLOCKED-ON EVIDENCE: "explicit deny in a service control policy: arn:aws:organizations::712814647962:policy/o-0b6wshy6dk/service_control_policy/p-tyoh0mzn"
NEXT GATE: The human decides whether to keep the single-Region rate; no tfvars release at Z3 can help.
