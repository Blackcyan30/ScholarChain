HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: C24-STEP9-R3
FILES CREATED: This report.
FILES MODIFIED:
- `scripts/lib/phase12_ops.py`
- `scripts/tests/test_phase12_ops.py`
- `scripts/tests/test_bounded_workflow_render.py`
- `infra/terraform/environments/course/course.tfvars.example`
- `infra/terraform/environments/course/workflow.tf`
COMMANDS RUN: Python unittest, Terraform 1.17.2, Bash syntax and Git diff checks.
TEST RESULTS: Focused operator tests passed 42/42.
  `python3 -B -m unittest discover -s scripts/tests` passed 83/83 with `SC_TERRAFORM`.
VALIDATION RESULTS: Terraform fmt, backend-disabled init with read-only lockfile,
  validate, `bash -n` and `git diff --check` passed.
  Enabled plans still require a known definition.
  Verified staged bootstrap, pinned assets, and subsequent known enable plan.
  NAT-off requires exact terminal history and matching EMR termination or
  a concrete `InvalidInput` or `InvalidRequest` before `CreateCluster`.
ASSUMPTIONS: One approved run and reviewed launch-role fence.
RISKS: AWS integration and cost remain unverified.
  An absent or expired execution or unresolved cluster creation blocks NAT-off.
  Use read-only `--resume` with the original approvals and a fresh receipt.
  Continued ambiguity requires human reconciliation of execution and cluster evidence.
  [AWS execution history][history]
MANUAL ACTION REQUIRED: Sign the inert foundation, stage immutable assets,
  then sign the known enable plan.
  For NAT-off, supply `--drain-receipt` and sign `APPROVED-DRAIN-RECEIPT-SHA256`,
  `APPROVED-RUN-ID` and `APPROVED-STATE-MACHINE-VERSION-ARN`.
  The operator additionally needs `states:GetExecutionHistory` on the exact run.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Fresh C22 review of the unstaged R3 changes.

[history]:
 https://docs.aws.amazon.com/cli/latest/reference/stepfunctions/get-execution-history.html
