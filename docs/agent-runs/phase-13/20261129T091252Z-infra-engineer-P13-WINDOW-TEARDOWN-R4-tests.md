HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), per the work order

# P13-WINDOW-TEARDOWN R4 - new tests

All in `scripts/tests/test_window_teardown.py`.
Fixtures: `LoaderCloud` (read-only ECS stand-in), `Clock` (fake monotonic and sleep),
`CloudStandIn.pointer_error` (SSM lookup failure).
Window tests went from 50 to 81.
With the old pointer check restored, 11 of the pointer tests fail (red proof).

## WatcherRetryTest (`_await_archive`)

- `test_valid_but_unsigned_pointer_or_failed_lookup_is_retried_and_the_drain_reverified`
  Seven cases (`:8`, unqualified, AccessDenied, rejected qualifier, admission failure,
  ParameterNotFound) retry once, repair mid-watch, re-read EMR twice and pass.
- `test_pointer_wrong_until_the_deadline_is_a_bounded_held_outcome`
  Never-repaired pointer or lookup ends in `WindowHeld` after 5 attempts, no capture.
- `test_drain_retry_remains_bounded_without_a_pointer_fault` an active cluster is held.
- `test_other_operation_errors_still_stop_immediately` an unfenced launch is not retried.
- `test_running_loader_and_late_evidence_are_retried_until_terminal`
- `test_loader_running_at_the_deadline_is_held`

## WindowDispatcherTest (`retire`)

- `test_wrong_pointer_repaired_inside_the_watch_reverifies_then_retires`
  Not-started and failed runs apply once, receipt VERIFIED.
- `test_wrong_pointer_at_the_deadline_holds_with_receipt_and_current_inventory`
  HELD receipt with reason, plan SHA-256 and `.before.json`; no publish, claim or apply.
- `test_loader_hold_stops_before_archive_attempt_or_apply_and_keeps_evidence`
- `test_running_loader_is_retried_inside_the_same_bounded_watch_then_held`
- `test_unavailable_inventory_still_records_the_held_receipt`
- `test_reconciliation_also_requires_the_loader_proof`
- `test_each_outcome_reads_back_the_archive_and_loader_before_deleting_exactly_the_plan`
  Success, failure and no-launch: archive readback and loader proof precede the attempt
  claim and apply; receipt records the loader; deletions and `afterSha256` equal the
  before inventory minus exactly the plan.
- `test_extra_resource_missing_after_apply_is_not_verified` APPLIED_UNVERIFIED.

## LoaderReconciliationTest (`verify_loader`)

- success with LOAD_COMPLETED recorded with task ARN, load ID and evidence digest
- terminal load failure recorded as failure and not blocking
- all ten documented failure statuses are failures
- task failed before any load: verified absence recorded as failure
- no-launch proven by live absence of running and stopped loader tasks
- stopped task contradicts a no-launch receipt (held)
- running task, or not yet STOPPED, is retryable and never accepted
- NOT_STARTED, IN_QUEUE, IN_PROGRESS, unknown or empty load status holds
- release, account, run, sample, task definition, cluster and Neptune ID must match
- inconsistent exit, status, load ID, cluster-foreign task ARN or outcome holds
- malformed, duplicate-key, extended evidence holds and keeps its digest
- missing evidence retries instead of meaning never started
- live task must be STOPPED, the pinned definition, cluster and recorded exit
- task aged out of ECS history accepted only when nothing runs
- throttled ECS is retryable; truncated listing is held

## SignedWindowTest

- `test_signed_gate_pins_the_loader_task_cluster_sample_and_neptune_resource`
- `test_malformed_loader_pins_are_refused`
