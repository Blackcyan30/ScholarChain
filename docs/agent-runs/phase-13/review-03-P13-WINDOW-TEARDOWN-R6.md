HARNESS: claude-code
MODEL: opus (claude-opus-5-5), high tier

I'm asking for changes. The code is correct and R1 is closed, but the R6 contract adds a new contradiction about when an attempt may start.

**Open findings**
- **R1 CLOSED.** I ran the exact R5 failure input (A pending with load X, B `TaskFailedToStart`) against the real `verify_loader`. It returns HELD, "no later attempt shows it terminal", and never ABSENT. It also holds when A has aged out of ECS (MISSING). An R5-style replaced receipt `[B]` is retried when 2 attempt records exist, and held when none exist.
- **F1: the original contradiction is CLOSED** (intent once versus re-run).
- **REGRESSION R2 (MAJOR), new text in `...-R6-launcher-contract.md`, step 6.**
  - The contract contradicts itself. Step 6 says "Never start an attempt after the launch deadline". The deadline section says the first intent and attempt record only have to come before the capture end, and the cutoff can be earlier than that.
  - `launch_by` only blocks EMR cluster starts (`window_teardown.py:280-283`), not ECS RunTask. The loader loads this run's export, which only exists after an EMR run that started before `launch_by`.
  - Failure input: attempt 1 returns pending after `launch_by`. A launcher that follows the contract never re-runs, so the load is held and success can't be reached.
  - The code needs no change: once an intent exists, `_launch_proof` never seals.
  - Fix: delete that clause. The bounded watch already limits re-runs.
  - Owner: infra-engineer.

**Other checks (all hold)**
- The pointer retry and F2 to F5 have not regressed.
- The success path works: (pending, verified) gives succeeded, and the no-launch path gives not-launched.
- No load ID recorded by any attempt ever ended ABSENT. I tried 16 inputs with refused, never-ran, invalid-config and stray stopped tasks in every order.

**Deferred NEW**
- ECS lists stopped tasks for about 1 hour, so a hostile launcher that drops an earlier attempt late could get past the stopped-task check.
- (pending, refused) is retried until the watch ends instead of being held at once. It ends held, so it is safe.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P13-WINDOW-TEARDOWN-R6 re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: work-order unittest; probe of the real `verify_loader` (scratchpad)
TEST RESULTS: work-order unittest - Ran 117, OK
VALIDATION RESULTS: REQUEST_CHANGES - R2 MAJOR (contract only); R1 CLOSED; F1 original CLOSED
ASSUMPTIONS: none
RISKS: I did not review the live AWS paths, the CLI wiring or the R4 diff
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: infra-engineer edits the contract, then a re-review
