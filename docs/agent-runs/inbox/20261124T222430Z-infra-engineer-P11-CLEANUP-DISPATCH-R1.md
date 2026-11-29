HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P11-CLEANUP-DISPATCH-R1

FILES CREATED: This report and the adjacent `-api.md` contract update.

FILES MODIFIED:
- `scripts/cleanup.sh`
- `scripts/lib/course_cleanup_cli.py`
- `scripts/tests/test_course_cleanup_cli.py`

COMMANDS RUN: Focused Python unittest, Bash syntax and Git diff whitespace checks.

TEST RESULTS: `python3 -B -m unittest scripts.tests.test_course_cleanup
scripts.tests.test_course_cleanup_cli` passed all 32 offline tests.

VALIDATION RESULTS: `bash -n scripts/cleanup.sh` and `git diff --check` exited zero.
The four C22 cases cover ECS evidence role drain, every accepted artifact, retained
DynamoDB table identity and reservation of three evidence outputs before connection.
The repository check is routed through the orchestrator's shared queue.

ASSUMPTIONS: Release evidence uses the sealed archive manifest and full-object
SHA-256 metadata on each KMS-encrypted S3 object.

RISKS: The reviewer parked one optional probe with the reported denial
`Blocked by guard-dangerous hook: the command touches a secret file ('manifest.key').`
No repeat or alternate access was attempted.
The wrapper was syntax-checked only.

MANUAL ACTION REQUIRED: Separate human approval for a live plan and invocation.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE: Independent re-review and coordinated landing after the release tools.
