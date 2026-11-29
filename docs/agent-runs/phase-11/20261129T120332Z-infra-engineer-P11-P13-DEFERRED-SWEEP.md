HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), per the work order

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P11-P13-DEFERRED-SWEEP
FILES CREATED: none
FILES MODIFIED: scripts/lib/course_cleanup_plan.py, scripts/lib/course_cleanup_cli.py, scripts/tests/test_course_cleanup_plan.py
COMMANDS RUN: unittest discover (scripts/tests); bash -n scripts/plan.sh; plan.sh --cleanup --help
TEST RESULTS: `SC_TERRAFORM=...t2/target/phase-12-tools/terraform SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests` - pass, 420 tests, 3 skipped
VALIDATION RESULTS: `bash -n scripts/plan.sh` - pass (the cleanup dispatcher is unchanged, so it was not syntax-checked). No Terraform change, no plan, no AWS call.
ASSUMPTIONS: tfvars retirement detection matches `name = true` lines with an optional trailing comment.
RISKS: none

| Item | Outcome | Reason |
|---|---|---|
| P11-D1 | stale | `_inventory_drafts` already requires the `.tfplan` suffix (course_cleanup_cli.py:510). |
| P11-D2 | fixed | Failed plan or show, or an unknown action such as `forget` (was a KeyError), now removes the plan, sidecar and overrides; two new tests. |
| P11-D3 | limitation | No Neptune preparation script. The exact manual commands are now in `plan.sh --cleanup --help` and cleanup.sh's help text. |
| P11-D4 | fixed | The receipt `retirements` now includes those the tfvars file sets true. The overrides stay flag-only, so plan behavior is unchanged. |
| P13-D1 | stale | The corrected contract states whole-second UTC stamps. |
| P13-D2 | stale | The corrected contract states that the launcher writes before the capture end. |
| P13-D3 | limitation | A hostile launcher dropping an attempt after ECS forgets stopped tasks (about 1 hour) is beyond the threat model. |
| P13-D4 | limitation | A (pending, refused) outcome retries until the watch ends, then holds; safe. |
| P13-D5 | stale | The corrected contract drops the clause, and the code never enforced it. |
| P13-D6 to P13-D9 | untouched | Constitutional files; they stay limitations. |

MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer re-check of the plan-cleanup diff, then the human gate. No commit made.
