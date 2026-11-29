HARNESS: codex  
MODEL: gpt-6.2-sol high

STATUS: COMPLETE  
OWNER: infra-engineer  
WORK ORDER: P11-CLEANUP-CORE

FILES CREATED:
- `scripts/lib/course_cleanup.py`
- `scripts/tests/test_course_cleanup.py`
- This report and `20261124T215837Z-infra-engineer-P11-CLEANUP-CORE-api.md`

FILES MODIFIED: none

COMMANDS RUN: Targeted Python unittest and whitespace checks.
Read pinned Terraform JSON and provider reference source.

TEST RESULTS: `python3 -B -m unittest scripts.tests.test_course_cleanup -v` passed
13 tests after the missing-module red and targeted fixture reds.

VALIDATION RESULTS: `git diff --check` exited zero.
Fixture plan rejects non-course targets, protected storage and key changes, additions,
updates, replacements, ignored-resource changes and unresolved infrastructure drift.
The full check is scheduled by the orchestrator through the shared queue.

ASSUMPTIONS: The operator path supplies independently observed managed-resource and
protected identities plus verified archive bytes and a trusted human approval.

RISKS: The cleanup core is disconnected from execution.
Before-and-after observation, locked-plan handoff, and the live deletion remain open.
Neptune cleanup retains the configured final snapshot, which remains billable.

MANUAL ACTION REQUIRED: Separate human approval and invocation for live cleanup.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE: Independent review and offline dispatcher integration.
