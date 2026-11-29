HARNESS: claude-code
MODEL: Sonnet 5.5 (standard tier)

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P15-B1B3-INFRA-R2 (F9 carried major, R1 minor)
FILES CREATED: none
FILES MODIFIED: infra/terraform/environments/course/workflow.tf, infra/terraform/environments/course/emr.tf, scripts/lib/course_experiment.py, scripts/tests/test_bounded_workflow_render.py, scripts/tests/test_course_experiment.py
COMMANDS RUN: unittest discover (scripts/tests); terraform fmt -check, init -backend=false, validate, test
TEST RESULTS:
- SC_TERRAFORM=... SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests - pass, 412 tests, 3 skipped
VALIDATION RESULTS:
- terraform fmt -check - pass; validate - pass; test - 12 passed, 0 failed
- Stateful replacements: none (no plan run). Cost table unchanged: the task group starts at 0 nodes and the worst-case cost test still passes.
- F9: burst Spark now renders a third group `SpotTask` (TASK, SPOT, count 0, same instance type). EBS and KMS come from the cluster security configuration, so no EbsConfiguration is added. The workflow.tf comment is corrected. course_experiment accepts exactly that group for B only; A and the other profiles are refused with a task group. New negative tests cover a missing group and wrong market, count (including `False`), type and name.
- R1: the emr.tf comment now says the floors mirror accepted_floors. A new render test parses the manifest and cross-checks 100000 and 250000.
- Docs: RunJobFlow InstanceGroupConfig https://docs.aws.amazon.com/emr/latest/APIReference/API_InstanceGroupConfig.html; allocation https://docs.aws.amazon.com/emr/latest/ManagementGuide/managed-scaling-allocation-strategy.html
ASSUMPTIONS: RunJobFlow accepts InstanceCount 0 for a task group. The docs list no minimum, but I could not confirm it. Only a real createCluster proves it.
RISKS: not exercised against AWS. The floors are mirrored and cross-checked by test, not read by Terraform.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: re-review
