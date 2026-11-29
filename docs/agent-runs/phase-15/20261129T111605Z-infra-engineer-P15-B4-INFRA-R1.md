HARNESS: claude-code
MODEL: Sonnet 5.5 (claude-sonnet-5-5), default effort

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P15-B4-INFRA-R1 plus P14-FALLBACK-INFRA (offline; no AWS, no plan, no commit)
FILES CREATED: infra/terraform/environments/course/tests/runtime_answer_provider.tftest.hcl
FILES MODIFIED: infra/terraform/environments/course/{runtime.tf,runtime_variables.tf,runtime_access.tf,observability.tf,tests/runtime_scaling.tftest.hcl}; scripts/lib/{course_cleanup.py,course_cleanup_cli.py}; scripts/tests/{test_course_cleanup.py,test_course_cleanup_cli.py,test_course_cleanup_plan.py,test_runtime_dashboards.py}
COMMANDS RUN: unittest (targeted, then full discover); terraform fmt, init -backend=false, validate, test; aws-docs and terraform-doc lookups
TEST RESULTS:
- SC_TERRAFORM=... SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests - OK, 415 run, 3 skipped
VALIDATION RESULTS:
- Stateful replacements: none. No plan was made, so no SHA-256 or add/change/destroy counts.
- terraform fmt -check -recursive infra/terraform - pass
- course init -backend=false, validate - pass; course test - 18 passed, 0 failed
- IAM: one new query-role statement, only when provider is bedrock-mantle: bedrock-mantle:CreateInference, Resource "*", StringEquals bedrock-mantle:Model = openai.gpt-5.6-luna (https://docs.aws.amazon.com/service-authorization/latest/reference/list_bedrock-mantle.html lists CreateInference with the Model key). Nova release adds no IAM.
- Fix 1: cleanup allowlist and identities now cover aws_appautoscaling_policy runtime_cpu (query, graph), runtime_backlog and runtime_wake (worker), and aws_cloudwatch_metric_alarm.runtime_wake["worker"], each with an exact-name check and an absence verifier. aws_kms_grant.emr_spot is the only new type in emr.tf and workflow.tf; it stays protected (aws_kms_ prefix). A cleanup plan keeps the grant as a no-op, because it reuses the reviewed tfvars. Tests prove the grant, key, alias, archive, state backend and other alarms are still refused.
- Fix 2: wake is ExactCapacity 1 with the 60 s cooldown. Policy and alarm exist only with enable_course_alarms and a configured worker max above 0.
- Fix 3: query-errors is Sum; names and Environment dimension match MetricSink.scala.
- Fix 4: Nova stays default and adds no env. Mantle adds SCHOLARCHAIN_ANSWER_PROVIDER, SCHOLARCHAIN_MANTLE_AUTH=sigv4 and optional token parameter and reasoning effort. Luna ID is accepted only with the mantle provider and never in the InvokeModel list or statement.
ASSUMPTIONS: provider ID of a scaling policy is its name; the wake gate reads configured bounds, so a window opening or retiring never creates or deletes the alarm (window_teardown.py stays untouched).
RISKS:
- Untested live: the exact Model condition value, and whether Resource "*" matches the default Mantle project. Both fail closed. The first approved smoke must prove the call.
- Not done: execution.md and course.tfvars.example carry no Luna example (other work edits them). Egress reuses the NAT 443 rule; no mantle VPC endpoint added.
- A hook blocked one command that used a shell variable for the terraform path; I reran it with the literal path.
MANUAL ACTION REQUIRED: none yet. Luna costs $0.22 per 1M input and $1.32 per 1M output tokens; count it against the $25 cap in any later gate.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer re-review of R0 findings 1 and 3, then a live plan after human approval.
