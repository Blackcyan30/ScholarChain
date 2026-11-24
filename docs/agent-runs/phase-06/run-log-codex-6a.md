# Phase 6A run log

The [review][review] approved the final local Spark export and consumer compatibility.
The [work order](prompt.md) defines the complete Phase 6 gate.
P08-B9 is closed for local compatibility.

## Committed work

- P06-T1, build-engineer, `cf74a6d`. Additive shared `build.sbt` change for the local
  Spark test and test-run JVMs. It enables forks with JDK 17 module options, a maximum
  heap of 768 MiB and two active CPUs. [Build report][build].
- P06-T2, spark-engineer, `33b7394`. The bounded producer exports a temporal graph,
  schema v1 Parquet, replay records and load manifests. The final repair binds
  accepted-identity provenance and the concrete decision selection to the export.
  [Producer report][producer] and [export contract][contract].
- P06-T3, test-engineer, `e2965ee`. The real Spark fixture replay exercised Track 2
  GraphBatch, DynamoStore and EmbeddingBatch through offline ports.
  P08-B9 required no core or storage adapter changes. [Replay][replay] and
  [final fixture addendum][final-replay].

## Final bounded fixture

The final v3 fixture is under `/private/tmp/scholarchain-p06-export-v3.kpwNQw/`.
Its suffix is `run_id=43f9a07f25def8d752aa4e6f312d3e04/window=1989-2026`.
The manifests link to the actual bounded J09 producer
`run:22b222d5ff10d5ecc7464cbe28212054`.
The export contains 29 manifests, 578 graph nodes, 739 graph edges, 343 coauthor
pairs and 64 works.
Replay accepted 668 DynamoDB evidence rows and published 495 embedding records.
Both stores verified idempotent replay.
Independent checks verified all 23 Parquet parts and 1,317 Neptune CSV rows.
See the [producer][producer], [final fixture addendum][final-replay] and [review][review].

The fixture contains zero accepted decisions.
Separate focused tests exercise accepted-link provenance and conflict behavior.
The producer reported nine focused passes after reproducing three failures.
The locked stock check passed 1,176 tests with 3 ignored and zero failures.
The [export contract][contract] provides the entry point and bounded run command.
The earlier fixture samples v1 and v2 remain historical.
The Group 6A fixture runs and replay used local files and offline ports. Live AWS
and EMR execution remain pending. [Producer report][producer] and [review][review].

## Next

Group 6B is active under P06-T5 for full distributed graph analytics.

[review]: review-01-report.md
[build]: ../inbox/20261123T163422Z-build-engineer-P06-T1.md
[producer]: ../inbox/20261123T172437Z-spark-engineer-P06-T2.md
[replay]: ../inbox/20261123T170508Z-test-engineer-P06-T3.md
[final-replay]: ../inbox/20261123T172210Z-test-engineer-P06-T3-addendum.md
[contract]: ../../../modules/spark/EXPORT.md
