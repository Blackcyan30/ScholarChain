HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: BLOCKED-ON
OWNER: infra-engineer
WORK ORDER: P14-NEPTUNE-PRIVATE-TASK
FILES CREATED:
- infra/terraform/environments/course/neptune_loader.tf
- scripts/tests/test_neptune_loader_binding.py
- 20261125T005105Z-infra-engineer-P14-NEPTUNE-PRIVATE-TASK-interface.md
FILES MODIFIED:
- infra/terraform/environments/course/data.tf
- infra/terraform/environments/course/security_groups.tf
COMMANDS RUN: Provider-free Terraform renders and formatting.
TEST RESULTS:
- `python3 -B -m unittest scripts.tests.test_neptune_loader_binding
  scripts.tests.test_runtime_dashboards` with pinned `SC_TERRAFORM` - 18 passed.
VALIDATION RESULTS:
- `terraform fmt -check -recursive infra/terraform` - passed.
- Scoped `git diff --check` for tracked Terraform - passed.
- No planned stateful replacement evaluated or saved plan generated.
ASSUMPTIONS: The launcher verifies authentic receipts, time, cost and task readback.
RISKS: Provider validation, live launcher and teardown reconciliation remain open.
The dedicated HTTPS rule retires with the existing NAT egress address family.
The shared Scala end check was pending when the optional documentation edit stopped.
Interface step 2 means apply the signed change, then verify landed freeze and task.
MANUAL ACTION REQUIRED: Sign the exact future plans and launch before any cloud use.
BLOCKED-ON OWNER: orchestrator
BLOCKED-ON EVIDENCE:

```text
Command blocked by PreToolUse hook: Blocked by guard-ownership hook: docs/agent-runs/inbox/20261125T005105Z-infra-engineer-P14-NEPTUNE-PRIVATE-TASK-interface.md is append-only for infra-engineer: write a new file, never edit or delete an existing one.. Command: *** Begin Patch
```

NEXT GATE: Preserve the interface and review the frozen source and report.
