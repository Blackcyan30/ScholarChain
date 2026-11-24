# Module `spark`

## Purpose

Temporal weighted coauthorship graph construction and distributed graph analytics.
The analytics are degrees, components, distances, communities, bridge scores, k-core,
trends and evidence paths.

## Owner and paths

- Owner: spark-engineer (documentation-engineer owns only this file).
- sbt project: `sparkAnalytics`; folder: `modules/spark`.
- Source root: `modules/spark/src/main/scala`.
- Unit-test root: `tests/module-unit/spark/` (never `src/test`).

## Public API

`scholarchain.spark.SparkExportMain` reads a completed Hadoop J09
`graph-export-v2` directory and optional schema v1 MatchDecision files.
`run(spark: SparkSession, spec: Spec): Result` is the in-process entry point.
`Spec` takes the J09 path, output root, bucket, inclusive `GraphWindow`, partition
count and code version. Optional fields select decision paths, shortest-path pairs,
path and iteration limits, and a second inclusive window.
`Result` contains the output path, logical S3 base URI, run and load manifests,
and counters. The [export contract](EXPORT.md) gives the CLI and bounded run command.

The export keeps unresolved author slots distinct and canonicalizes accepted
identities against source and decision references.
The manifest binds selected decision files by qualified URI and raw SHA-256.
Each pair carries exact joint-publication count and all supporting canonical works.
Community and bridge analysis have a separate per-paper influence of `1 / (n - 1)`,
where `n` counts distinct canonical researchers on the publication.
Schema v1 Parquet, loader replay records and file digests live under the run ID
and explicit publication window.
The collaboration outputs include components and sizes, communities, bridges,
exact coreness, selected path statuses and ordered evidence, and temporal changes.

## Done

- P06-T1 `cf74a6d` enables the local Spark test and test-run JVM forks with JDK 17
  module options and a 768 MiB heap cap.
- P06-T2 `33b7394` exports the canonical graph, collaboration metrics, initial
  pair or singleton communities, one-hop evidence and semantic records.
- P06-T3 `e2965ee` replayed the final fixture with Track 2 consumers via offline ports.
  P08-B9 is closed for local compatibility.
  [P06-T3 evidence][replay].
- P06-T5 `890653a` implements the full distributed analytics for the local gate.
- P06-T6 `8161d04` independently verified both known-graph variants and the
  four-source replay. [Phase 6 report][phase-6].

## Not done

- P06-B2 parks live EMR pending compatible runtime, infrastructure and approval.
- Live AWS loader validation remains open.

## Known issues

The local Scala 2.13 fixture leaves the stock EMR Scala ABI concern unresolved.
Compatible runtime evidence and human approval are required before a live EMR run.
[Runtime evidence][runtime].

One executor record holds each paper's full canonical team and each accepted
researcher's full identity provenance.
Community membership is capped at two researchers by the reciprocal-neighbor
heuristic. Bridge measures estimate direct community reach and intensity.
Executor-local checkpoint loss requires replay from immutable inputs.
See [partition details](EXPORT.md#partition-and-shuffle-boundaries).

## Dependencies

- Project: `core`.
- Library: `spark-sql` 3.5.9 via `CrossVersion.for3Use2_13`, Provided.
- Packaged by `packageJobs` into `target/jobs/`.

Allowed by the boundary table in `AGENTS.md`; no module depends on `services`.

[replay]:
 ../../docs/agent-runs/inbox/20261123T172210Z-test-engineer-P06-T3-addendum.md
[phase-6]: ../../docs/agent-runs/phase-06/phase-report.md
[runtime]: ../../docs/agent-runs/phase-02/step-08-spark-engineer-report.md
