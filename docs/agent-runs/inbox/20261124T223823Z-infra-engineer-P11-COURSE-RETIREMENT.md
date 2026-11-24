HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: BLOCKED-ON
OWNER: infra-engineer
WORK ORDER: P11-COURSE-RETIREMENT

FILES CREATED:
- `infra/terraform/environments/course/tests/course_retirement.tftest.hcl`
- This report and the adjacent `-api.md` lease and retirement contract.

FILES MODIFIED:
- Course Terraform `data.tf`, `foundation_variables.tf`, `network.tf`,
  `security_groups.tf`, `workflow.tf` and `workflow_access.tf`.
- `scripts/tests/test_bounded_workflow_render.py`

COMMANDS RUN: Terraform format, validate and mock test, Python unittest and Git diff.

TEST RESULTS: Course `terraform test -filter=tests/course_retirement.tftest.hcl`
passed seven mock tests.
The focused workflow `unittest` passed four tests.
Rendered JSONata passed five local deadline and run-identity cases.

VALIDATION RESULTS: Pinned `terraform fmt -check` and `validate -no-color` passed.
No stateful replacements.
Both untargeted mock retirements showed zero adds, one IAM update and ten deletes.
The Neptune cluster and writer are the two stateful deletions.
They retain an encrypted final snapshot.
No live plan or AWS cost was incurred.

ASSUMPTIONS: Each window uses a separately approved run ID, lease and retirement plan.

RISKS: A final snapshot continues to incur storage charges after cluster deletion.

MANUAL ACTION REQUIRED: Separate approval for any saved live plan and its cost.

BLOCKED-ON OWNER: infra-engineer, runtime data access work order.

BLOCKED-ON EVIDENCE: Mock manual plan: `('aws_iam_policy.data_graph_loader[0]',
['update'])` prevents authorization by the deletion-only dispatcher.

NEXT GATE: Independent review of the Terraform scope and loader-policy rerun.
