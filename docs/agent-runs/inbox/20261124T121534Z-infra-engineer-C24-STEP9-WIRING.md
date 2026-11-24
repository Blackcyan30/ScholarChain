HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: C24-STEP9-WIRING
FILES CREATED:
- `scripts/lib/bounded_hadoop_publication.py`
- `scripts/lib/run_bounded_hadoop_step.sh`
- `scripts/tests/fixtures/bounded_hadoop_command.py`
- `scripts/tests/test_bounded_hadoop_publication.py`
- `scripts/tests/test_bounded_hadoop_step.py`
- `scripts/tests/test_bounded_workflow_render.py`
- This report.
FILES MODIFIED:
- `infra/terraform/environments/course/course.tfvars.example`
- `infra/terraform/environments/course/data.tf`
- `infra/terraform/environments/course/data_access.tf`
- `infra/terraform/environments/course/emr.tf`
- `infra/terraform/environments/course/workflow.tf`
- `infra/terraform/environments/course/workflow_access.tf`
- `scripts/lib/phase12_ops.py`
- `scripts/tests/test_phase12_ops.py`
COMMANDS RUN: Terraform 1.17.2, Python unittest, Bash syntax, shasum and Git diff.
TEST RESULTS: `python3 -B -m unittest discover -s scripts/tests` passed 66/66
  with `SC_TERRAFORM` set, including four provider-free ASL render tests.
VALIDATION RESULTS: `terraform fmt -check -recursive`, `init -backend=false`
  with a read-only lockfile, `validate`, `bash -n` and `git diff --check` passed.
  Hadoop-only capacity is two fixed on-demand m5.xlarge nodes, one primary plus
  one core. Legacy scaling still permits three core/task nodes plus one primary.
ASSUMPTIONS: A separately approved writer stages the tracked XML and three immutable
  assets under `releases/<R>/jobs/` using conditional PUT and checksum readback.
  The assets are the Hadoop assembly and two Python files.
  The primary needs AWS CLI v2 conditional PUT support.
  The operator needs EMR DescribeCluster and scoped read-only S3 verification access.
RISKS: AWS execution, account permissions and the priced plan remain unverified.
  The 45-minute workflow allows 24 minutes for termination and a 300-second idle
  fallback. The operator defaults to 55 minutes including readback.
  Aborted workflows can leave EMR running until idle termination. [AWS][emr]
MANUAL ACTION REQUIRED: Sign the exact setup plan SHA-256, priced staging and run.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Review the unstaged draft and price the four approved uploads and two nodes.
  Failed, aborted and timed-out runs exit 1 with an execution ARN, expected cluster
  name and workflow tag. Reconcile that execution and cluster before any retry.

[emr]: https://docs.aws.amazon.com/step-functions/latest/dg/connect-emr.html
