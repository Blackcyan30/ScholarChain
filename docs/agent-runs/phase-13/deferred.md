# Phase 13 findings deferred

Format: ID, severity, file:line, one sentence, review path.
"n/a" means the review gives no line.
Sources: the P13-WINDOW-TEARDOWN rounds R4 to R6 and the C14-FACTORY-HOOKS rounds R0 to
R3-minimal, saved as `review-NN-*.md` in this folder.

## Window teardown (owner infra-engineer)

- P13-D1 | MINOR | `scripts/lib/window_teardown.py:n/a` (`_STAMP`) | `_STAMP` rejects
  fractional seconds and the launcher contract does not say so. [Review][r2]
  Outcome: closed as stale, the corrected contract states whole-second UTC stamps.
  [sweep report](../phase-11/20261129T120332Z-infra-engineer-P11-P13-DEFERRED-SWEEP.md),
  approved in [review](../phase-11/review-04-P11-P13-DEFERRED-SWEEP.md).
- P13-D2 | MINOR | `scripts/lib/window_teardown.py:n/a` | The launch deadline is the EMR
  launch cutoff, so the launcher must write its intent before the capture end.
  [Review][r2]
  Outcome: closed as stale, the corrected contract says the launcher writes before the
  capture end.
  [sweep report](../phase-11/20261129T120332Z-infra-engineer-P11-P13-DEFERRED-SWEEP.md),
  approved in [review](../phase-11/review-04-P11-P13-DEFERRED-SWEEP.md).
- P13-D3 | MINOR | `scripts/lib/window_teardown.py:n/a` | ECS lists stopped tasks for
  about 1 hour, so a hostile launcher that drops an earlier attempt late could get past
  the stopped-task check. [Review][r3]
  Outcome: limitation, a hostile launcher is beyond the threat model.
  [sweep report](../phase-11/20261129T120332Z-infra-engineer-P11-P13-DEFERRED-SWEEP.md),
  approved in [review](../phase-11/review-04-P11-P13-DEFERRED-SWEEP.md).
- P13-D4 | MINOR | `scripts/lib/window_teardown.py:n/a` | A (pending, refused) outcome
  is retried until the watch ends instead of being held at once; it ends held, so it is
  safe. [Review][r3]
  Outcome: limitation, it retries until the watch ends, then holds; safe.
  [sweep report](../phase-11/20261129T120332Z-infra-engineer-P11-P13-DEFERRED-SWEEP.md),
  approved in [review](../phase-11/review-04-P11-P13-DEFERRED-SWEEP.md).
- P13-D5 | MAJOR (contract text only) | `...-R6-launcher-contract.md` step 6 | R6 found
  the clause "Never start an attempt after the launch deadline" contradicts the deadline
  section; the code needs no change.
  The human accepted shutdown at round 3 (Shutdown: A) with a contract text fix to
  follow; a corrected contract is filed as
  `20261129T105918Z-infra-engineer-P13-WINDOW-TEARDOWN-R6-launcher-contract-corrected.md`,
  and no re-review of it is saved.
  Status for the deferred sweep: unverified. [Review][r3]
  Outcome: closed as stale, the corrected contract drops the clause.
  [sweep report](../phase-11/20261129T120332Z-infra-engineer-P11-P13-DEFERRED-SWEEP.md),
  approved in [review](../phase-11/review-04-P11-P13-DEFERRED-SWEEP.md).

## Factory hooks (owner factory-engineer), review R3-minimal, verdict APPROVE

- P13-D6 | MINOR | `.claude/hooks/guard-ownership.sh:n/a` (territory hunk) | A symlink
  under `target/spark-engineer/` lets a write land in `docs/spec`:
  `ln -s ../../docs/spec target/spark-engineer/s` then a redirect through it.
  HEAD already passes the same thing through `/tmp`, so it is not a regression.
  [Review][r7]
  Outcome: untouched constitutional limitation.
- P13-D7 | MINOR | `docs/agents.md:n/a` (section 1) | Section 1 says "one writer per
  artifact class", but the new target row reads "that role (and the orchestrator)", and
  `env -u CLAUDECODE` defeats the marker check the cleanup lines rely on. [Review][r7]
  Outcome: untouched constitutional limitation.
- P13-D8 | MINOR | `.claude/hooks/verify-tests-ran.sh:n/a` | The stop hook ignores
  `SCHOLARCHAIN_ROLE`, so it fails closed; the test is still a gate. [Review][r7]
  Outcome: untouched constitutional limitation.
- P13-D9 | MINOR | `.claude/settings.json:n/a` | Kickoff step 4 asked that
  `$JAVA_HOME/bin` and the toolchain Terraform be allowed command words.
  The R3-minimal report states it has no JAVA_HOME or settings.json rules and no
  cleanup-dispatcher clause, so those parts were not delivered.
  Earlier review findings against those dropped hunks (R0 to R2: the cleanup regex
  gaps, the `$JAVA_HOME` allow rules blocked by guard-ownership) went with them.
  [R3-minimal report][rep]
  Outcome: untouched constitutional limitation.
- Not done, optional: the Codex Stop payload may lack `agent_type`; the review did not
  check it. [Review][r7]

[r2]: review-02-P13-WINDOW-TEARDOWN-R5.md
[r3]: review-03-P13-WINDOW-TEARDOWN-R6.md
[r7]: review-07-C14-FACTORY-HOOKS-R3-minimal.md
[rep]: 20261129T112138Z-factory-engineer-C14-FACTORY-HOOKS-R3-minimal.md
