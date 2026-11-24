HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: C24-STEP9-R1
FILES CREATED: This report.
FILES MODIFIED: Course `course.tfvars.example`, `data.tf`, `data_access.tf`,
  `emr.tf`, `network.tf`, `workflow.tf`, `workflow_access.tf` and the Step 9
  publisher, launcher, operator runner and corresponding tests under `scripts/`.
COMMANDS RUN: Python unittest, Terraform 1.17.2, Bash syntax and Git diff checks.
TEST RESULTS: `python3 -B -m unittest discover -s scripts/tests` passed 78/78
  with `SC_TERRAFORM` set, including six provider-free ASL and policy tests.
VALIDATION RESULTS: `terraform fmt -check -recursive`, `init -backend=false`
  with a read-only lockfile, `validate`, `bash -n` and `git diff --check` passed.
  Offline AWS 6.73.0 schema confirmed `publish` and `state_machine_version_arn`.
ASSUMPTIONS: Four single-part staged objects carry native full SHA-256 checksums.
  The operator uses scoped DescribeStateMachine, DescribeExecution, StartExecution,
  EMR DescribeCluster and S3 read access. NAT-off adds IAM GetRolePolicy and
  read-only ListExecutions and ListClusters. This change grants no operator IAM.
RISKS: Live service behavior, access, cost and plan remain unverified.
  Bounds are 960 seconds per Hadoop step, 1,440 for termination, 3,420 per workflow,
  and 3,900 for the operator. Aborted cloud runs still require reconciliation.
MANUAL ACTION REQUIRED: Sign the setup plan, then the run gate's
  `APPROVED-PLAN-SHA256`, `APPROVED-DEPLOYMENT-RECEIPT-SHA256` and
  `APPROVED-STATE-MACHINE-VERSION-ARN`. Pass `--plan` and `--deployment-receipt`.
  Use `--resume` with a fresh receipt path after an unresolved submission.
  Separately sign the disable plan and the NAT-only plan with
  `APPROVED-OPERATION: nat-off`. Dispatch via `deploy.sh --nat-off` after drain.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Fresh C22 review, then price the setup, staging, run and NAT shutdown.
  The draft is unstaged. Legacy work is versioned and its J01 output path is preserved.
