HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), effort per work order

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P15-B1B3-INFRA-R1 (F1-F7, F9-F12, part B); F8 stays with the orchestrator
FILES CREATED: infra/terraform/environments/course/tests/emr_larger_run.tftest.hcl; inbox: 20261129T110030Z-...-P15-B1B3-INFRA-R1-contract.md, 20261129T110000Z-...-R1-costs.md, 20261129T105918Z-...-P13-WINDOW-TEARDOWN-R6-launcher-contract-corrected.md
FILES MODIFIED: course/{emr.tf,workflow.tf,data.tf,course.tfvars.example}; scripts/lib/{bounded_hadoop_publication.py,phase12_ops.py,course_experiment.py,run_bounded_hadoop_step.sh}; scripts/tests/{test_bounded_hadoop_publication,test_bounded_hadoop_step,test_bounded_workflow_render,test_phase12_ops,test_course_experiment}.py
COMMANDS RUN: unittest, terraform fmt/init -backend=false/validate/test, bash -n; no AWS, no plan, no commit
TEST RESULTS: `SC_TERRAFORM=... SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests` - pass, 402 tests, 3 skipped
VALIDATION RESULTS:
- Stateful replacements: none (no plan run). IAM: one new `aws_kms_grant.emr_spot` (burst Spark only).
- `terraform fmt -check -recursive infra/terraform` - pass; `validate` - pass; `terraform test` - 10 passed, 0 failed; `bash -n` launcher - pass.
- Worst case per profile (Spot at On-Demand), EMR + NAT: baseline $1.37, integrated $1.83, burst $3.51 (was $6.51 and $8.14 EMR alone); all runs $16.03 against the $20 limit. Table in the R1-costs file; a test recomputes it.
ASSUMPTIONS: burst floor is 250,000 (bound_margin; accepted_gate names only 100,000); only the burst Spark stage gets Spot (one reducer cannot use it); experiment B now runs, but only with the exact scaling bounds.
RISKS: found and fixed: the old `pipeline_run_binding` unified to map(string), so Spark years would have been strings. `data_access.tf:54` is a read grant for the legacy route, left unchanged; the raw-prefix policy is covered by the tftest plus a textual test (a rendered test was blocked by the guard-dangerous hook on the token `each.key`). The grant is an `aws_kms_` type that course_cleanup_plan treats as protected (not mine).
MANUAL ACTION REQUIRED: human creates the Spot service-linked role before a burst apply: `aws iam get-role --role-name AWSServiceRoleForEC2Spot || aws iam create-service-linked-role --aws-service-name spot.amazonaws.com`. No plan SHA yet.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: dataset-engineer single conditional PutObject with --checksum-sha256; re-review; saved plan with the human's SHA and cost sign-off
