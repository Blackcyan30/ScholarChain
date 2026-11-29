# Phase 15 experiment manifests

These seven DRAFT manifests cover the integrated run and experiments A through F.
The live execution fields, archive receipts, and results remain empty.
Validate the planning files from the repository root using Python's standard library.

```sh
python3 -B experiments/phase15-course/validate_drafts.py
python3 -B -m unittest discover -s experiments/phase15-course
```

| Draft | Planned workload | Elapsed bound | Line estimate |
| --- | --- | ---: | ---: |
| [Integrated](integrated.json) | Up to 102,000 works (floor 100,000) and 10,000 distinct chunks | 5 h | $3.69 |
| [A](a-baseline.json) | The same subset (up to 102,000 works, floor 100,000) at minimum EMR capacity | 3 h | $1.50 |
| [B](b-burst.json) | Up to 255,000 works (floor 250,000), target 1 million coauthor edges | 5 h | $3.34 |
| [C](c-embedding-backlog.json) | 1,000 chunks in 20 queued shards of 50 | 1 h | $0.45 |
| [D](d-query-load.json) | 600 POSTs at 1, 10, 50, and 100 clients | 45 min | $0.75 |
| [E](e-retrieval-modes.json) | 30 cases in three modes, <=900 reads | 30 min | $0.30 |
| [F](f-recovery.json) | One failed message and <=2 valid publishes | 30 min | $0.30 |

The $10.33 subtotal excludes $1.23 for the Phase 14 smoke, $1.36 for shared C-F
runtime, and $2.70 for first-month retention.
The $15.62 total is an estimate before prior spend, taxes, and credits.
Recheck all timing, regional availability, and cost bounds before approving a run.
The integrated estimate assumes ingestion fits within the priced service and NAT
window, or enough work overlaps with EMR.
See the [reviewed offline handoff][handoff] for terms, cost estimates, and gaps.

## How to bind and measure a run

- Bind the exact release commit, submitted run ID, deployed digest, service configuration
  digest, ordered dataset manifest digest, S3 object versions and sizes, and approval.
  Record the pinned source snapshot and exact counts and bytes per selected dataset.
  Prepare the bounded corpus cloud-side after approval.
- Run the 100,000-floor subset before B's larger cohort.
  B uses at most two additional Spot task nodes and four Spot node-hours total.
  Bind its reviewed scaling mode and record both capacity changes in `capacity.jsonl`.
  If B misses the edge threshold, keep the outcome and reconcile the next run's bound.
  A may reuse the integrated trace only if it has matching inputs, fixed capacity,
  and every required baseline observation.
- Reuse the pinned source cohort for C and F and preserve its source provenance.
  For C, preserve ordered chunk IDs, per-chunk text SHA-256, and both model pins.
  Titan Text Embeddings V2 is the priced model for C.
  Build valid manifests and job rows with a new publication run ID for each experiment.
  Bind the ID before enqueue and verify its output and publication ledger are empty.
  Count C's backlog as queue messages and distinct chunks, and measure throughput using
  confirmed first vector writes.
  Report idempotent skips separately from the 1,000 expected first writes.
  Measure desired and running workers, backlog per task, retries, and drain time.
  For F, isolate one malformed message and retain its dead-letter evidence.
  Verify that the corrected delivery writes exactly one vector.
  Replay the same corrected publication and job identity and verify zero extra writes.
- Capture D's actual request overlap and completion outcomes per level.
  Record synchronous HTTP 202 responses as pending and retain errors in the denominator.
  Report a load level that fell short of its actual concurrency as incomplete.
  Synchronize UTC clocks across clients and collectors and measure elapsed time
  on a monotonic clock.
- Use E's pinned benchmark and same case window per mode.
  Two fixtures and a linked sample underpin the judgments.
  If a deployed case lacks its labeled view, record that case as unscorable with a reason.
  Record evidence and retrieval scores only from the applicable reviewed labels.
  The bounded three modes are `graph-only`, `vector-only`, and `fused`.

Each run has a new `raw/<run-id>/` directory and an approved archive prefix recorded
in its receipt.
Keep requests, counters, metric time series, scale events, costs, and failed runs intact.
Place reproducible tables and plots under `derived/<run-id>/` separately.
Save all three CloudWatch dashboard definitions and images and the corresponding metric
data before the approved retirement sequence runs.
Keep proof of EMR termination, NAT removal, ECS scale-to-zero, Neptune deletion, and
any charged retained resources in the grading archive.

## Proposed execution contract for the operations runner

An approved run needs an immutable committed manifest and a human approval that work
together to bind its exact bytes, execution details, and budget.
Use a separate immutable approval record so the execution commit does not need to
contain its own SHA.
The approved record binds the manifest SHA-256, release commit, image digest,
account ID, Region, environment, run ID, typed operation, and candidate plan digest.
It also binds the input and configuration pins, maximum estimated cost, and current
course budget remaining.
Commit and verify the exact candidate manifest plus approval in the normal gate path.
The runner rechecks the manifest digest, target and release bindings and verifies that
required adapters, allowlisted destinations, and instrumentation are present.
Dispatch only the `operation` values enumerated by these drafts through fixed reviewed
handlers with typed settings.
Resolve API origin and AWS identifiers from the approved deployment receipt.
Reject arbitrary URLs, shell commands, unrecognized operations, and unapproved drafts
before service access.
Apply per-stage, request, resource and time bounds and preserve a terminal outcome
receipt even when a bound is reached, subject to safe reconciliation of unknown states.
Use `run.json` to bind UTC start and end times, resource limits, Region, raw metric
locations, and the disposition to the approved run.
Submit the protected raw evidence digest and verify archive readback before teardown.

The existing `scripts/run-experiment.sh` separately validates a vector-ingestion
manifest and stops before execution.
Operations still needs reviewed dispatch for this suite and result receipt integration
with the evidence archive.
The current EMR stage limits and load-driven ECS policies do not cover these windows.
The larger Hadoop producer, Spark handoff bounds, and serving views also need review.

[handoff]: ../../docs/agent-runs/phase-14/offline-handoff.md#ohio-cost-estimates
