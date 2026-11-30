# P15-T1 findings (infra-engineer), companion to the P15-T1 report

The lasting contract is in `infra/terraform/execution.md`, section "Phase 15 operations".

## Gap 5: chunks per message, from the code

- One SQS message is one `S3_VECTORS` line of the Spark `_load-manifests.ndjson`.
  The worker parses that line as a `LoadManifest` (`EmbeddingWorker.process`).
  It must be at most 8,192 bytes, with `recordCount` from 1 to 1,024 (`MaxShardJobs`).
- Each line names one `replay/vector-jobs/part-*` shard.
  `BoundedVectorShardOutputFormat` caps a shard at 1,024 rows and 8 MiB.
  There is one shard file per `HashPartitioner(partitions)` partition (`LoadArtifacts.write`).
- The integrated profile has `spark_partitions = 16` (`emr.tf`).
  So 10,000 chunks make about 16 messages of about 625 chunks each.
- The cut list assumption ("more than 200 messages") is denied.
  With the default target of 100, the worker never goes from 1 to 2.
- Cheapest fix, Terraform only and default off: `runtime_worker_backlog_target = 4` and
  `runtime_worker_backlog_counts_in_flight = true`.
  Then 0 to 1 (wake alarm), 1 to 2 (16 > 4), hold while (visible + in flight) / 2 >= 4,
  then back to 1 and 0 with no cut-off shard.
- Without in-flight counting, a drain scales to 0 under the last shards.
  Each cut-off delivery adds a receive, and the third goes to the DLQ (`maxReceiveCount` 3).
- The alternative is more than 200 messages, which needs a Spark shard row cap of 48 or
  fewer (spark-engineer, a contract change).
  It is not needed for Plan A.

## P15-D14 (rank 7, Plan C): confirmed as an allowed path

- A `spark-j09` binding has no `sourceSha256` or `minAcceptedWorks` (`phase12_ops.pipeline_binding`).
- The run-size works floor applies only to a `hadoop-j09` input manifest (`emr.tf` validation).
- `check_stage_binding` pins only `inputInventorySha256`.
- So `run_size = "burst"` Spark can consume the integrated Hadoop publication.
- Caveat: the burst and integrated profiles both have `spark_partitions = 16`.
  Rank 7's "higher partition count" is therefore not delivered today; only managed
  scaling and Spot are.
  A burst-only `spark_partitions` raise would be a one-line `emr.tf` change, and it is not
  made here.

## Fixed while extending the runner

- B's Hadoop stage (250,000 works) was refused as experiment B: the capacity check
  required Spot scaling for every B stage.
  It now keeps the fixed pair; only B's burst Spark stage takes Spot.
- The integrated EMR stages run as experiment `integrated`, so A can reuse them by run ID.

## What storage-engineer must deliver (not blocking Plan A)

1. A test in `modules/storage` proving the shard contract the runner relies on.
   Every `S3_VECTORS` `LoadManifest` line that Spark emits must be accepted by
   `EmbeddingBatch.runLoadManifestBatched` within 1,024 records.
   A second delivery of the same line must return only `Skipped`.
2. A `DeliveryOutcome` summary of `Vector[JobResult]`: published, skipped, failed, conflict,
   in-progress and embedding attempts per `artifactUri` and `contentHash`, with a wire form.
   service-engineer emits it as one JSON log line per delivery in `EmbeddingWorker`.
   Until then the runner proves first writes only by S3 Vectors key-count deltas, and it
   cannot split skips from retries.
3. The P08 `experiments/phase15-vector-ingestion` `--execute` stub is superseded.
   The course runner's `vector-ingestion` mode is the live path, so no adapter wiring
   remains; `BedrockTitanEmbedder` is already wired in `ProductionRuntime`.

## What experiment-engineer's manifests must match

- Integrated EMR stages: `experimentId` `integrated`.
  A: mode `trace-reuse`, naming both stage results by commit, run ID and SHA-256.
- Ingestion: mode `vector-ingestion`, signing `priorVectors`, `priorDeadLetters`,
  `expectedFirstWrites` and the scaling values above.
  The send rule is messages > target x maxCapacity (16 > 8).
- C: mode `backlog-record`, bound to the ingestion result SHA-256.
- D and E: the generator contract in `execution.md`.
- F: mode `embedding-recovery`, one corrected line by SHA-256.
  Run F after the ingestion, because its shard is then already published and expects [0, 0].
  Or run F first, and the ingestion then signs `priorDeadLetters` 1 and 9,375 writes.

## Gate fields the human signs in `docs/agent-runs/phase-15/human-gate.md`

- Window modes: `APPROVED-EXPERIMENT-MANIFEST-SHA256` (existing, one manifest at a time),
  `APPROVED-EXPERIMENT-COST-LIMIT-USD` and `BUDGET-REMAINING-USD`.
- Corpus fetch: `APPROVED-CORPUS-FETCH-COMMIT`, `-RUN-ID`, `-BOUND`, `-ACCOUNT`, `-PROFILE`,
  `CORPUS-FETCH-COST-LIMIT-USD` (at least $0.38) and `BUDGET-REMAINING-USD`.
