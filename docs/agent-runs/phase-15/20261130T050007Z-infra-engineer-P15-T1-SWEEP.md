HARNESS: claude-code
MODEL: opus (claude-opus-5-5), high tier

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P15-T1-SWEEP (the three MINORs of review-P15-T1-R1)
FILES CREATED: none
FILES MODIFIED: scripts/lib/course_window.py, scripts/tests/test_course_window.py, scripts/tests/test_recording_gate.py, infra/terraform/execution.md
COMMANDS RUN: unittest (targeted and discover); terraform fmt -check, validate, test; bash -n scripts/*.sh; a mutation run of test_recording_gate in a scratch copy
TEST RESULTS:
- Before the fix:
  - test_course_window: 2 failures and 1 error (relative CA path, generator plan check,
    rows on an AWS error).
  - The two new read_request CLI tests pass on the current code.
  - With the gate line removed from window_teardown.py in a scratch copy, they fail:
    "mutant exit 1 FAILED (failures=1)".
- After the fix, test_recording_gate plus test_course_window: Ran 27 tests, OK.
- unittest discover -s scripts/tests (SC_TERRAFORM set): 1 error,
  test_bounded_hadoop_publication, a 45 s subprocess timeout at load average 9.
  That file is untouched; rerun alone, it gives "Ran 15 tests in 71.056s, OK".
- terraform test - Success! 42 passed, 0 failed.
VALIDATION RESULTS: no stateful change, no plan, no IAM change.
- terraform validate: Success! The configuration is valid.
- fmt -check passed; bash -n passed.
ASSUMPTIONS: none
RISKS:
- Fix 1:
  - `CURL_CA_BUNDLE` is made absolute (resolved).
  - `prepare_generator` runs the signed generator with `--plan-only` on the exact plan
    before the evidence folder exists.
  - A refusal is reported as "the signed generator refused the plan".
- Fix 2: a describe-services error breaks the loop; the group is stopped, the rows are
  counted and the bound is checked, then the run is FAILED with the error recorded.
  The execution.md claim now holds.
- Fix 3: the tests drive `teardown-window.sh retire` (`main`) through `read_request`.
- I did not rerun the whole suite after the timeout.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: re-review of P15-T1-SWEEP.
