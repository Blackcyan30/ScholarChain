HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P12-T3 third drain repair
FILES CREATED: this report
FILES MODIFIED:
- `infra/terraform/environments/course/workflow.tf`
- `infra/terraform/execution.md`
COMMANDS RUN: Scoped `sed`/`rg`, `git status`, structural fixture and checks below.
TEST RESULTS:
- Inline `python3 -B -` drain and six-mode fixture: red, old sequence retains 0 of
  3 EMR role/policy resources, and retaining configuration leaves new starts open.
- Same fixture after repair: 2 tests passed. Configured drain disables admission
  and retains all 3 resources, including the policy with `TerminateJobFlows`.
VALIDATION RESULTS:
- Course-root `terraform fmt -check -diff -recursive`: exit 0 with pinned CLI.
- Course-root `terraform validate -no-color`: `Success! The configuration is valid.`
- `git diff --check -- infra/terraform`: exit 0.
- No plan counts or SHA-256 under C19. The switch leaves IAM counts and bucket-policy
  dependencies intact. The runbook requires distinct approvals for drain and cleanup.
ASSUMPTIONS: Approved inputs and protected object lanes stay in place through drain.
RISKS: Propagation and drain are unverified live. AWS spend was $0.
MANUAL ACTION REQUIRED: Review this diff before any separately approved live plan.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent re-review of 1779, 1837–1838 and 1866–1871.
