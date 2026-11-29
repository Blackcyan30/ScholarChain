HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), effort default

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P15-INFRA-MINORS (R1, R2, L1, F9 comment)
FILES CREATED: none
FILES MODIFIED: infra/terraform/environments/course/{runtime.tf,runtime_access.tf,runtime_variables.tf,workflow.tf,tests/runtime_scaling.tftest.hcl,tests/runtime_answer_provider.tftest.hcl}; scripts/tests/{test_runtime_dashboards.py,test_bounded_workflow_render.py}
COMMANDS RUN: terraform fmt -check -recursive, init -backend=false, validate, test; unittest discover; unittest test_runtime_dashboards (red then green)
TEST RESULTS:
- SC_TERRAFORM=... SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests - OK (417, skipped=3)
VALIDATION RESULTS: no stateful replacement; no AWS plan run (offline).
- terraform fmt -check -recursive - pass
- terraform validate - Success
- terraform test - 19 passed, 0 failed
- Fixes: R1 wake policy is ChangeInCapacity +1, so it can never scale in. R2 cluster precondition: an active worker with min 0 needs enable_course_alarms. L1 mantle IAM count also needs the model ID, and a validation on runtime_answer_model_id fails at plan for the mantle provider with no model. F9 comments only.
ASSUMPTIONS: ChangeInCapacity +1 chosen over 2-of-2 datapoints (never scales in); the 60 s cooldown and max capacity bound repeated adds.
RISKS: none
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: live plan
