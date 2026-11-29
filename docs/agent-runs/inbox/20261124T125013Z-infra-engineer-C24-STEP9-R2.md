HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: C24-STEP9-R2
FILES CREATED: This report.
FILES MODIFIED: `scripts/lib/phase12_ops.py`, `scripts/tests/test_phase12_ops.py`.
COMMANDS RUN: Python unittest, Terraform 1.17.2, Bash syntax and Git diff checks.
TEST RESULTS: Focused operator tests passed 41/41.
  `python3 -B -m unittest discover -s scripts/tests` passed 82/82
  with `SC_TERRAFORM` set.
VALIDATION RESULTS: `terraform fmt -check -recursive`, `init -backend=false`
  with a read-only lockfile, `validate`, `bash -n` and `git diff --check` passed.
  Deployment rejects a changed effective definition, even under the same commit.
  It verifies both the base and version against the approved saved plan.
  Foundation bootstrap without a stage configuration still passes.
ASSUMPTIONS: Enabled stages need a fully known saved workflow definition.
  AWS DescribeExecution can temporarily miss an existing execution.
  The runner retries only that lookup within its existing deadline.
  NAT-off requires the same disabled revision and simulated explicit deny twice,
  with independent execution and cluster inventories at least 120 seconds apart.
RISKS: Live AWS and pricing remain unverified.
  The 120-second interval and IAM simulation do not establish propagation timing.
  Busy or inconsistent drain returns `DRAIN_RETRY` or `DRAIN_UNKNOWN` before apply.
  [AWS IAM policy simulation][iam]
MANUAL ACTION REQUIRED: Keep the R1 signed inputs.
  NAT-off additionally needs operator `iam:SimulatePrincipalPolicy` access.
  Rehash `phase12_ops.py` before staging the final reviewed release.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Fresh C22 re-review of the unstaged R2 repair.

[iam]: https://docs.aws.amazon.com/IAM/latest/APIReference/API_SimulatePrincipalPolicy.html
