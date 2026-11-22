# Phase 15 vector ingestion preparation

`manifest.template.json` is a preparation template for P08-B1.
It records no run, result, approval, or measured cost.
Its `PREPARATION_ONLY` state and null fields make it invalid for approved preflight
and execution.
Before execution, create and commit a run-specific manifest with every required value.
Record the tested commit SHA, immutable dataset snapshot and manifest checksum,
configuration, region, run ID, start and end times, and enforced resource bounds.
Bind the dataset count to distinct, meaningful, permitted semantic units.
Use at least 10,000 units unless the selected subset has fewer meaningful units and
the instructor explicitly approves the smaller corpus.
Record that approval and the permitted count in the run manifest when applicable.

The operator must provide an authorized AWS profile in `us-east-2`, a real live
embedding adapter and its explicit model version, the dataset snapshot, configured
maximum units, attempts and duration, and a cost estimate plus the human's sign-off.
The approved amount must fit the remaining project budget.
Resolve P07-B5 service-limit documentation before setting service-specific bounds.
The live profile must fail closed if it selects a test fake.

The future live runner must validate these fields before making any AWS call.
It must enforce the approved count, attempts, elapsed time, cost and region bounds,
and stop safely on errors or exhausted bounds.
It must preserve failed attempts and append immutable raw evidence under the
run-specific raw directory named by the template.
Capture ingestion throughput, rejected records, duplicate handling, query latency
samples, index counts, metadata schema, model version, object counts, and actual cost.
Keep exact graph metrics grounded in their deterministic stores.
Derive any summaries from retained raw evidence with reproducible scripts.

## Execution dependency

`scripts/run-experiment.sh` provides an offline manifest preflight.
After human review, set `state` to `APPROVED` in the run-specific manifest and select
`aws-bedrock` for `execution.live_embedding_adapter`.
Set the Phase 15 human-gate reference and the raw directory for the actual run ID.
Keep the start and end timestamps null before the run.
Run the executable offline check with the path to that completed candidate.

```sh
scripts/run-experiment.sh --manifest "$SCHOLARCHAIN_EXPERIMENT_MANIFEST" --validate-only
```

The check reports the manifest SHA-256 and verifies local fields only.
Phase 15 must separately verify the committed manifest, deployed revision, dataset,
profile access, live adapter, service limits, and human authorization.

The following explicit execution mode currently exits nonzero after preflight.

```sh
scripts/run-experiment.sh --manifest "$SCHOLARCHAIN_EXPERIMENT_MANIFEST" --execute
```

A reviewed live ingestion runner and Bedrock adapter are still required.
The infra-engineer owns the operational runner and the storage-engineer owns the
live adapter.
The test-engineer can prepare the Phase 15 integration entry point in P08-T4.
P08-B1 and P08-B2 remain parked until those prerequisites and authorization exist.
