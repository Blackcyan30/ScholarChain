# Phase 15 vector ingestion entry point

P08-B1 and P08-B2 remain pending in `EmbeddingRetrievalContractSuite`.
To reproduce the current offline preflight and explicit execution refusal from the
repository root, run the committed script tests.
They create a temporary synthetic candidate and exercise both command modes.

```sh
bash -n scripts/run-experiment.sh
python3 -B scripts/tests/test_run_experiment.py
```

For the Phase 15 gate, commit a run-specific manifest following the
[experiment instructions](../../experiments/phase15-vector-ingestion/README.md).
Set `SCHOLARCHAIN_EXPERIMENT_MANIFEST` to that file's path.

```sh
scripts/run-experiment.sh --manifest "$SCHOLARCHAIN_EXPERIMENT_MANIFEST" --validate-only
scripts/run-experiment.sh --manifest "$SCHOLARCHAIN_EXPERIMENT_MANIFEST" --execute
```

With a locally valid candidate, `--validate-only` exits zero and prints the manifest
SHA-256.
`--execute` currently exits nonzero with the `P08-B1/P08-B2` prerequisite message.
Both checks run offline and require no credentials.

Live execution requires a reviewed runner, a real versioned Bedrock adapter, a
named authorized AWS profile in `us-east-2`, a verified deployed revision and
dataset snapshot, confirmed AWS service limits, and human sign-off for the cost.
Use an approved cap of at least 10,000 meaningful units or obtain instructor approval
for the smaller corpus and record it in the manifest.
The approved run must enforce its unit, retry, elapsed-time, and cost bounds and
archive the raw ingestion and retrieval evidence in its run-specific directory.
