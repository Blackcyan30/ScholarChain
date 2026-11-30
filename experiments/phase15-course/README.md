# Phase 15 experiment manifests

**Human decision of 2026-11-30: experiments B and F are CUT.**
No run, window slot or sign-off waits on them; their drafts stay only as the record of
Plan A, and the validator still reads them.
The signed ingestion cap is 10,500 chunks (`maxChunks`, floor `minChunks` 10,000), worker
backlog target 1, and 2 workers x 27 requests a minute.

These seven DRAFT manifests cover the integrated run and experiments A through F, sized
to Plan A of the [Phase 15 cut list][cuts] (human decision).
The live execution fields, archive receipts, and results remain empty.
Every manifest states its expected cost, its cost limit, its timeout and the spec lines
it serves; the validator checks each quoted line against `docs/spec/assignment.md`.
Validate the planning files from the repository root using Python's standard library.

```sh
python3 -B experiments/phase15-course/validate_drafts.py
python3 -B -m unittest discover -s experiments/phase15-course
python3 -B -m unittest discover -s load-tests/phase15-query-load/tests
```

| Draft | Plan A workload | Timeout | Expected | Limit |
| --- | --- | ---: | ---: | ---: |
| [Integrated](integrated.json) | Up to 102,000 works (floor 100,000) and 10,000 to 10,500 distinct chunks | 6 h | $2.40 | $4.59 |
| [A](a-baseline.json) | Reuses the integrated Hadoop and Spark trace at fixed 1 + 1 capacity | 4 h (reused) | $0.00 | $0.00 |
| [B](b-burst.json) (CUT) | Up to 255,000 works (floor 250,000), target 1 million coauthor edges | 5 h | $1.80 | $3.75 |
| [C](c-embedding-backlog.json) | The integrated 10,000 to 10,500 chunks as 16 shard messages, target 1 per task | 4 h (reused) | $0.00 | $0.00 |
| [D](d-query-load.json) | 40, 60, 100 and 100 fused POSTs at 1, 10, 50 and 100 clients | 30 min | $0.40 | $0.75 |
| [E](e-retrieval-modes.json) | 30 cases in three modes, 90 POSTs, <=900 evidence reads | 30 min | $0.30 | $0.30 |
| [F](f-recovery.json) (CUT) | One failed message and <=2 valid publishes | 30 min | $0.30 | $0.30 |

The manifests total $5.20 expected and $9.69 at their limits.
The integrated timeout is 6 h: EMR 1.5 h and the loader 0.4 h, then up to 4 h of
ingestion.
Its limit is the cut list's $3.69 worst case plus 2 more NAT hours at $0.050 and 2 more
hours of Neptune (2 NCU), ALB and ECS at $0.40: $3.69 + $0.10 + $0.80 = $4.59.
`validate_drafts.py` recomputes that figure from `cost_limit_basis` in `integrated.json`.
D, E and F run back to back in one shared 1.5 h window after the integrated ingestion
drains; the window adds $0.55 expected and $1.36 at its limit.
Plan A's other rows (corpus fetch $0.05 to $0.15, retained resources $1.20 to $2.70) have
no manifest here; with them Plan A is $7.00 expected and $13.90 worst case.
All figures are estimates before prior spend, taxes, and credits.
A and C add no run: A is derived from the integrated trace when every baseline control
holds (otherwise its $1.50 fallback needs its own sign-off), and C is observed during the
integrated vector ingestion.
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
- C is bound to the integrated publication run and its ordered chunk IDs (`minChunks` 10,000, `maxChunks` 10,500).
  Preserve ordered chunk IDs, per-chunk text SHA-256, and both model pins.
  Titan Text Embeddings V2 is the priced model; at 54 requests a minute (2 workers x 27)
  the up to 10,500 embeds take at least 11,667 s, inside C's 4 h timeout.
  One SQS message is one Spark `S3_VECTORS` shard line of at most 1,024 chunks, and the
  integrated profile has 16 partitions, so 10,000 to 10,500 chunks make 16 messages of about 625 to 656
  (P15-T1 findings, `infra/terraform/execution.md`).
  The applied plan must set `runtime_worker_backlog_target = 1` and
  `runtime_worker_backlog_counts_in_flight = true`: 16 messages exceed 1 x 2 workers, so
  the worker goes 0 to 1 on wake, 1 to 2 on backlog, and back in only once its shards
  are done.
  Count C's backlog as queue messages and distinct chunks, and measure throughput using
  confirmed first vector writes.
  Report idempotent skips separately from the expected first writes (the Spark readback record count).
  Measure desired and running workers, backlog per task, retries, and drain time.
- F keeps a new publication run ID; bind it before enqueue and verify its output and
  publication ledger are empty.
  Isolate one malformed message and retain its dead-letter evidence.
  Verify that the corrected delivery writes exactly one vector.
  Replay the same corrected publication and job identity and verify zero extra writes.
- D and E run through the bounded generator in
  [`load-tests/phase15-query-load`](../../load-tests/phase15-query-load/README.md); both
  manifests pin its bytes and the derivation script.
  Capture D's actual request overlap and completion outcomes per level.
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
[cuts]: ../../docs/agent-runs/inbox/20261130T022224Z-experiment-engineer-P15-T0-CUTS-list.md
