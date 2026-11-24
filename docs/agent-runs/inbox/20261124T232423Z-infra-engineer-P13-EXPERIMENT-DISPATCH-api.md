# Bounded experiment stage interface

The existing Phase 15 vector-ingestion command still performs offline preflight.
The new `--course` dispatch supports a Hadoop or Spark stage of the fixed baseline.
Planning manifests for the seven workloads describe larger runs and remain drafts.
Each executable stage uses an exact byte-pinned manifest for the clean release.

## Validate and approve

Run `bash scripts/run-experiment.sh --course --manifest FILE --validate-only`.
Validation reads the local file and prints its SHA-256 with no Git or AWS calls.
The human records `APPROVED-EXPERIMENT-MANIFEST-SHA256: <digest>` in
`docs/agent-runs/phase-15/human-gate.md` on local `main`.
The ordinary signed pipeline gate independently pins the run ID, commit, AWS profile,
account, exact numeric workflow version, plan, deployment receipt, and run cost.
Its limit must be inside the signed stage limit and course budget.

The version-1 JSON object has exactly the following fields.

| Field | Value |
| --- | --- |
| `schemaVersion`, `state` | `1` and `APPROVED` |
| `experimentId` | `A` for execution. `B` shape checks only. |
| `mode` | `hadoop-j09` or `spark-j09` |
| `commit` | Full clean release commit SHA |
| `region`, `environment` | `us-east-2` and `course` |
| `account`, `profile` | Named AWS target matching the ordinary run gate |
| `runId` | Unique 1-48 character lowercase run ID |
| `stateMachineArn` | Base ARN for the course bounded pipeline in that account |
| `dataset.snapshot` | Snapshot label from the deployed workflow |
| `dataset.inputSha256` | Hadoop source SHA-256 or sealed Spark J09 inventory digest |
| `limits.instanceType` | `m5.xlarge` or `m6g.xlarge`, matching deployed capacity |
| `limits.workflowSeconds` | Integer 60-3,420, at least the deployed workflow timeout |
| `limits.pollSeconds` | Integer no smaller than workflow limit and at most 3,900 |
| `limits.maxCostUsd` | Positive quoted USD amount up to $25, at most two decimals |
| `planSha256`, `deploymentReceiptSha256` | Exact approved file digests |

The adapter permits one On-Demand primary and one On-Demand core node, zero tasks,
one step at a time, a five-minute EMR idle timeout and signed termination paths.
It checks the existing immutable numeric version before any start request.
It refuses secondary cluster creation, capacity-changing services and a repeated
cluster-creation route in that definition.
The Hadoop stage also checks the exact 12,587-byte sample declaration.
The Spark stage checks the input inventory digest in the signed deployment binding.
These controls bound the authorized run and estimated cost.
The AWS bill and observed scaling require live proof.

## Execute after separate live approval

```sh
bash scripts/run-experiment.sh --course --execute --manifest FILE \
  --run-gate docs/agent-runs/phase-14/human-gate.md \
  --plan PATH_TO_SAVED_PLAN --deployment-receipt PATH_TO_DEPLOYMENT_RECEIPT
```

Run from the approved clean checkout with that course deployment initialized.
Use a separately signed stage manifest and run gate for each Hadoop or Spark run.
The adapter verifies the plan and deployment snapshots and delegates actual start,
polling and readback to the bounded pipeline implementation.
Evidence uses `scripts/target/experiments/<commit>/<runId>/`.
Files include `manifest.json`, immutable `attempt.json` and `result.json`, plus the
pipeline's `pipeline.json` when available.
The final result records wall-clock start and end timestamps, limits, region,
the downstream receipt digest, and CloudWatch dimensions or S3 pointers when found.
An existing attempt prevents a second launch in that checkout.
If interrupted, reconcile the same run with the pipeline's read-only resume command
and a new receipt path.
The existing evidence archiver accepts these local files as `experiment-output`.
Automatic window retirement currently consumes separately approved smoke evidence.

## Offline validation

Fake workflow protocol tests cover successful and failed receipts, repeated starts,
and rejected digests, wrong inputs, dirty checkout, extra capacity or cluster create,
and a workflow timeout above the approved limit.
Provider-free rendering of the tracked Terraform supported both stage modes with and
without the exact-version window guard.
No AWS account operation ran.
