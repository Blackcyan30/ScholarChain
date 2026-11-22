# Phase 15 vector ingestion command

Fill a run-specific JSON manifest from
`experiments/phase15-vector-ingestion/manifest.template.json`.
Set `state` to `APPROVED` only after human review.
Use `execution.live_embedding_adapter` set to `aws-bedrock`.
Set `bounds.cost_signoff_reference` to
`docs/agent-runs/phase-15/human-gate.md` or an anchor in that file.
Substitute the actual run ID in `evidence.raw_directory`.
Leave the observed start and end timestamps null before execution.

Run the offline preflight once the candidate fields are filled.

```sh
scripts/run-experiment.sh --manifest "$SCHOLARCHAIN_EXPERIMENT_MANIFEST" --validate-only
```

The exit code is zero for valid local fields.
The command reports the SHA-256 of the exact manifest bytes.
Phase 15 must verify the committed manifest, authorization and deployed revision,
dataset identity, actual profile and real adapter access, and AWS service limits.
The `--execute` mode exits nonzero until the reviewed live runner is connected.

Replay the offline feature tests without network clients or an AWS profile.

```sh
bash -n scripts/run-experiment.sh
python3 -B scripts/tests/test_run_experiment.py
```
