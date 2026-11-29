HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P11-CLEANUP-DISPATCH, offline dispatcher implementation

FILES CREATED:
- `scripts/lib/course_cleanup_cli.py`
- `scripts/tests/test_course_cleanup_cli.py`
- This report and `20261124T221515Z-infra-engineer-P11-CLEANUP-DISPATCH-api.md`

FILES MODIFIED:
- `scripts/lib/course_cleanup.py`
- `scripts/tests/test_course_cleanup.py`

COMMANDS RUN: Focused Python unittest, AST parse and Git diff whitespace check.

TEST RESULTS: `python3 -B -m unittest scripts.tests.test_course_cleanup
scripts.tests.test_course_cleanup_cli` passed 28 tests using local fixtures.

VALIDATION RESULTS: `git diff --check` exited zero.
The dispatcher refused mismatched backend, plan, target, approval and inventory fixtures.
Exact ECS revision and AWS readback fixtures passed.
The orchestrator owns the shared `sbt check` queue.

ASSUMPTIONS: Review uses the default workspace, the pinned Terraform provider and
single-part archive objects with published SHA-256 checksums.

RISKS: The public cleanup wrapper remains parked pending independent review and
launcher handoff.
The current Terraform course cleanup toggle needs the separately routed prep and
retirement controls for a viable deletion-only plan.
The Neptune final snapshot continues to incur storage charges.

MANUAL ACTION REQUIRED: Approve the exact plan, archive, backend and inventory before
any future human invocation.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE: Review this candidate, then route wrapper and Terraform controls.
