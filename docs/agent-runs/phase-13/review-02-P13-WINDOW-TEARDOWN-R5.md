HARNESS: claude-code
MODEL: opus (claude-opus-5-5), high tier

I'm asking for changes. Two problems remain in the loader repair: F1 is still open, and the repair added one new problem (R1).

**Findings**
- **F1 OPEN (MAJOR), launcher contract steps 1 and 4.** The code is right: pending is retried (`window_teardown.py:584-586`), and a failure status or `LOAD_COMPLETED` with counters is recorded as failed (`:587-592`). The contract contradicts itself, though. Step 1 says to create the intent once per window, and if that fails, to stop and never call RunTask. Step 4 says a pending load is re-run. One 35-second advance usually returns pending, so a launcher that follows the contract can never get past pending to success. The result is held, not unsafe. Owner: infra-engineer.
- **F2 CLOSED.** `failed`, `timed-out` and `held-*` now hold, and only `invalid-config` maps to absent.
- **F3 CLOSED.** A never-ran task needs `startedAt` null, exit code null and a start failure, and the live task must agree.
- **F4 CLOSED.** Seal first, then look again. That order is race-free on one POSIX filesystem, and a launcher that sees the seal never calls RunTask.
- **F5 CLOSED.** `retire` refuses a mismatch before any watch, and a missing `cluster_resource_id` also fails.

**Regression R1 (MAJOR), `:619-625` and `:637-653`, caused by the repair**
- Absence is proven for the last task only.
- Failure input:
  - Task A returns pending, `LOAD_IN_PROGRESS`, load ID X.
  - The launcher re-runs, and task B stops with `TaskFailedToStart`/`ResourceInitializationError`.
  - The receipt is replaced, so the verdict is failed with `loadStatus` ABSENT.
- Impact: Neptune is deleted while load X runs, and the receipt wrongly records ABSENT. The launched path never checks other stopped loader tasks or earlier load IDs.
- Repair: keep every attempt in the receipt, or refuse absence once any load ID has been recorded. Owner: infra-engineer.

**Other checks**
- Pointer retry (part A): not regressed. The pointer tests pass, and a loader retry repeats the whole drain.
- Success path: it can be reached with the real `ujson` document shape. Most dispatcher tests and all the loader tests call the real `verify_loader`.

**Deferred NEW**
- `_STAMP` rejects fractional seconds, and the contract does not say so.
- The launch deadline is the EMR launch cutoff, so the launcher must write its intent before the capture end.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P13-WINDOW-TEARDOWN-R5 re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git diff (window_teardown.py and its test); the work-order unittest
TEST RESULTS: `python3 -B -m unittest discover -s scripts/tests -p 'test_window_teardown.py'` - Ran 103, OK
VALIDATION RESULTS: REQUEST_CHANGES - F1 OPEN (MAJOR), R1 MAJOR; F2-F5 CLOSED
ASSUMPTIONS: none
RISKS: live AWS paths, the CLI wiring and the cleanup and plan files were not reviewed
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: infra-engineer repair, then an adversarial re-review
