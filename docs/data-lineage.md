# Data lineage

This traces one fact from its source record to an answer.
Every stage carries the run ID, snapshot ID and policy version of its `RunContext`
(`modules/hadoop/JOBS.md`, shared plumbing).
Claims in answers carry evidence IDs.

| Step | Input | Output | Provenance carried | Contract and evidence |
| --- | --- | --- | --- | --- |
| 1. Source | DBLP XML snapshot, pinned in the manifest | Staged raw input | Snapshot date, SHA-256, licence | [dataset manifest](../datasets/dataset-manifest.yaml) |
| 2. J01, J02 | DBLP and source records | Normalized `WorkRecord`, rejects | Source record key, reject reason, counters | [JOBS.md](../modules/hadoop/JOBS.md) |
| 3. J03 to J06 | Normalized records | Identifier index, joins, blocking keys, candidates | Run ID, counters reconcile (input = accepted + rejects) | JOBS.md |
| 4. J07 to J09 | Candidates | Publication teams, coauthor pairs, `graph-export-v2` | Provisional researcher keys, v3 pair references | JOBS.md |
| 5. Entity resolution | Mentions and works | `MatchDecision` v1 (ACCEPTED, REJECTED, UNRESOLVED, CONFLICT) | Policy version, features, decision run | [module](../modules/entity-resolution/MODULE.md) |
| 6. Spark | J09 export and decisions | Temporal edges, metrics, Parquet and load manifests | Raw SHA-256 of each decision file, source work IDs | [EXPORT.md](../modules/spark/EXPORT.md) |
| 7. Stores | Exports and manifests | Neptune graph, S3 Vectors, DynamoDB items | Manifest hashes, length-prefixed SHA-256 source references | [storage](../modules/storage/MODULE.md) |
| 8. Retrieval | Query plan | Evidence bundle of `EvidenceItem` with IDs | Evidence ID, source work IDs | [rag](../modules/rag/MODULE.md) |
| 9. Answer | Evidence bundle | Claims, each checked against evidence IDs | Prompt version, model ID, query ID | [services](../modules/services/MODULE.md) |

Local replay of steps 2 to 4 and 6: 25 DBLP records in, one reject, 107 v3 pairs, 264
accepted J09 rows, then 29 Spark manifests
([final report, verified local results][fr-local]).
The known-answer replay shows evidence IDs reaching the API answer (same section).

Replay the local Hadoop chain:

```sh
source toolchain/env.sh
bash scripts/locked-check.sh 'hadoop/testOnly *BoundedDblpGraphPipelineSuite'
```

Observed on 2026-11-30 at `b53887a` with exit 0: `Passed: Total 13, Failed 0,
Errors 0, Passed 13`.

TODO(P15 integrated run): live run IDs, input sizes and S3 prefixes for each step, from
the run records under `docs/agent-runs/phase-15/`.
Optional OpenSearch indexing was not implemented.

[fr-local]: ../reports/final-report.md#verified-local-results
