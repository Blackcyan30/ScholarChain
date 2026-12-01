HARNESS: claude-code
MODEL: claude-opus-5-5 (standard-tier role, as spawned)

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T2-SWEEP (six minors of review-P15-T2-R1)
FILES CREATED: none
FILES MODIFIED: load-tests/phase15-query-load/{loadgen.py, derive.py, README.md, tests/test_loadgen.py, tests/test_derive.py}; experiments/phase15-course/{integrated, d-query-load, e-retrieval-modes}.json, validate_drafts.py, test_validate_drafts.py
COMMANDS RUN: the checks below; a scratchpad rehearsal of the real D and E manifests against the fake server. New tests were red first (the load-test run was killed by the then-unhandled SIGTERM, exit 143; the validator tests failed 3 and errored 3).
TEST RESULTS:
- `python3 -B -m unittest discover -s load-tests/phase15-query-load/tests` - Ran 61 tests, OK
- `python3 -B -m unittest discover -s experiments/phase15-course` - Ran 24 tests, OK
VALIDATION RESULTS:
- `validate_drafts.py` - Validated 7 DRAFT manifests; $5.20 expected, $9.65 limit
- Rehearsal: D wrote 300 rows (fake server saw 286; 14 connect timeouts at 100 clients); E wrote 90 POST rows and 270 reads. Both tables are marked REHEARSAL, the two derive runs are identical, and the token appears nowhere.
ASSUMPTIONS: the integrated limit stays $4.55; Neptune and the ALB are priced for 5 h, worst case $4.46
RISKS:
- Fixes and test names:
  1. Bodies deeper than 64 levels are `TooDeep`; a row that cannot be encoded is written without its response; an aborted E run gives `not_started` rows. Tests: `test_deeply_nested_ok_body_is_invalid_and_keeps_its_row`, `test_row_that_cannot_be_serialized_is_kept_without_its_response`, `test_an_aborted_e_run_still_writes_rows_for_unreached_cells`.
  2. A 200 or 202 with a body that is not an object is `NotAnObject`. Test: `test_non_object_200_or_202_body_is_invalid_not_ok`.
  3. New `--cacert` help text. Tests: `test_cacert_help_requires_it_for_live_runs`, `test_live_plan_without_curl_ca_bundle_is_refused_before_any_send`, `test_live_plan_with_an_unreadable_curl_ca_bundle_is_refused_before_any_send`.
  4. The plan needs `workload.derivationSha256`, and derive refuses a live run without it. Tests: `test_runner_plan_records_and_requires_the_derivation_pin`, `test_live_raw_without_a_derivation_pin_is_refused`.
  5. SIGTERM seals the files and exits 3; runner-mode D ends 10 s early. Tests: `test_sigterm_stops_d_and_still_seals`, `test_sigterm_stops_e_and_unsent_cells_get_rows`.
  6. `priced_neptune_alb_seconds` is now 18,000. Test: `test_integrated_window_covers_the_backlog_with_margin`.
- No test needed a CA bundle file, so nothing is parked under P15-B3.
- For infra-engineer: add `derivationSha256` to both workloads, along with questionsDocument, benchmarkDocument and questionsPath; allow at least 25 s between SIGTERM and kill.
MANUAL ACTION REQUIRED: the run sheet gives the CA bundle path to the runner, which sets `CURL_CA_BUNDLE` for D and E (this replaces the `--cacert` line in the R1 addendum)
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: adversarial re-review of this sweep
