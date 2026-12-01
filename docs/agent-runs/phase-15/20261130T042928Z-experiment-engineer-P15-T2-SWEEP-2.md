HARNESS: claude-code
MODEL: claude-opus-5-5 (standard-tier role, as spawned)

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T2-SWEEP-2 (three minors of the SWEEP re-review)
FILES CREATED: none
FILES MODIFIED: load-tests/phase15-query-load/{loadgen.py, tests/test_loadgen.py}; experiments/phase15-course/{integrated, d-query-load, e-retrieval-modes}.json, validate_drafts.py, test_validate_drafts.py, README.md
COMMANDS RUN: the checks below
TEST RESULTS:
- `python3 -B -m unittest discover -s load-tests/phase15-query-load/tests` - Ran 64 tests, OK
- the two SIGTERM tests, run in both orders - Ran 2 tests, OK (each order)
- `python3 -B -m unittest discover -s experiments/phase15-course` - Ran 25 tests, OK
VALIDATION RESULTS: `python3 -B experiments/phase15-course/validate_drafts.py` - Validated 7 DRAFT manifests; Plan A $5.20 expected, $9.69 limit
ASSUMPTIONS: ECS costs $0.0379/h: the $0.45/h 2 NCU window rate (offline-handoff lines 320-323) less Neptune, ALB and NAT
RISKS:
- Finding 1 fix: `STOP` is now a lock-free `StopFlag` polled in 50 ms sleeps. Before, the handler called `Event.set()`, which can deadlock against `Event.wait()` in the main thread.
  - `test_the_sigterm_handler_takes_no_lock` was red before the fix (the handler blocked).
  - `test_sigterm_during_the_level_pause_ends_within_seconds` (under 3 s with a 30 s pause) passed even before the fix, because the hang window is narrow.
- Finding 2 fix: `main` clears `STOP` before the run and after it; test setUp and cleanup clear it too.
  - Test: `test_stop_flag_is_reset_when_main_returns`, red first.
  - `test_sigterm_stops_d_and_still_seals` and `test_sigterm_stops_e_and_unsent_cells_get_rows` pass in both orders.
- Finding 3 fix: `cost_limit_basis` is now structured. The cut list's $3.69 priced NAT for 4 h and the service window for 3 h; the manifest prices 6 h and 5 h.
  - Worst case: 3.69 + 2 h x 0.050 + 2 h x (0.3216 + 0.0405 + 0.0379) = 3.69 + 0.10 + 0.80 = 4.59.
  - The integrated limit goes from $4.55 to $4.59, and Plan A's worst case to $13.90.
  - `validate_drafts.integrated_cost_limit` recomputes the limit and checks the arithmetic text.
  - Test: `test_integrated_cost_limit_is_recomputed_from_cut_list_prices`, red first.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: adversarial re-review of this sweep
