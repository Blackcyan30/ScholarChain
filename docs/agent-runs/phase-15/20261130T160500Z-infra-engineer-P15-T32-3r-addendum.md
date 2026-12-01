HARNESS: claude-code
MODEL: claude-opus-5-5, effort per work order

Addendum to `20261130T160000Z-infra-engineer-P15-T32-3r.md` (its unittest line was still open).

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P15-T32 (3 regions), test results
FILES CREATED: none
FILES MODIFIED: infra/terraform/environments/course/runtime.tf (error message wording only)
COMMANDS RUN: python3 -B -m unittest discover (twice) and scripts.tests.test_runtime_dashboards;
terraform fmt -check, validate, test -filter (regions and rpm); bash -n
TEST RESULTS:
- unittest discover scripts/tests, first run - FAILED (failures=2): both
  `test_an_open_worker_window_keeps_its_titan_share_under_55_rpm` subtests. The refusal fired,
  but my new message no longer held the pinned phrase "must be at most 55 rpm of the 60 rpm
  Titan quota".
- Fix: the message keeps that phrase and adds "in var.region and at most 60 in any other Region".
- unittest scripts.tests.test_runtime_dashboards - Ran 27 tests, OK
- unittest discover scripts/tests - Ran 553 tests, OK (skipped=3)
- terraform test -filter regions and rpm - Success! 24 passed, 0 failed
VALIDATION RESULTS:
- fmt -check - FMT-PASS; validate - Success! The configuration is valid.
- bash -n on 17 scripts - pass
- The X files (workflow.tf, emr.tf, data_access.tf, workflow_access.tf) have no diff; X is
  committed as 60a0984.
- Release draft SHA-256 `d49cb6b61abdf31c0df5ded980951d1bc7b8c958923990646045241ea68fb6e4`.
ASSUMPTIONS: none
RISKS: The last full run partly overlapped the message fix. The dashboard module passed alone
after the fix, and the full run ended OK.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: The env var name from storage P15-T31, then review.
