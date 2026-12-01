# P15-T5 attachment: integrated-scale limits, sizing and sweep

Attachment to `20261130T063043Z-storage-engineer-P15-T5.md`.

## 1. Integrated publication shape

- Signed bound: `experiments/phase15-course/integrated.json`, `maximum_dblp_works` 102,000.
- The sealed Spark v4 sample (`target/p14-known-answer-v4`, 24 works) has 465 typed rows:
  144 vertices, 190 edges, 107 coauthor supports and 24 work records.
  That is 19.4 typed rows a work and 900 S3 bytes a typed row (305,262 typed plus 113,236
  CSV bytes).
- So the integrated load is not "just above 100,000 vertices".
  At 102,000 works it is about 1.8M to 2.6M typed rows (18 to 25 a work; 25 assumes the
  DBLP average of about 3.1 authors a work), of which about 1.4M to 1.9M are CSV rows.
- Test shape `IntegratedGraphShape`: 3 authors a work gives 7 vertices, 7 edges, 3 supports
  and 1 work record, so 18 typed rows a work.
  The repro uses 14,286 works: 100,002 vertices, 100,002 edges, 257,148 typed rows, 16
  typed parts.

## 2. New bounds (`S3NeptuneArtifactVerifier.scala`)

| Bound | Old | New | Derivation |
|---|---|---|---|
| Typed rows, a part and the sum (:159, :284) | 100,000 | 3,264,000 | 102,000 works x 32 rows, 1.65 x sample |
| Total S3 read budget (:285) | 64 MiB | 5,013,504,000 B (4.67 GiB) | 3,264,000 x 1,536 B, 1.7 x sample |
| One typed part or CSV (:288) | 8 MiB part, CSV budget only | 512 MiB | about 135 MB a part at 16 partitions |
| Metadata files (:289) | 8 MiB | 8 MiB | unchanged |
| Heap guard (:164, :293) | none | 64 MiB + 1,280 B a typed row, at most the JVM max heap | measured |

Heap measured on the integrated shape: about 1,110 retained bytes for each typed row.
The two runs were 38 MiB for 36,001 rows and 153 MiB for 144,001 rows.
Time: 2.18 s for 36,001 rows (60 us a row) and 21.6 s for 257,148 rows (84 us a row) in a
768 MiB test heap, on 2 active cores of the Mac.

## 3. What it implies for the loader task (read-only, infra-engineer owns the size)

- Current task, `neptune_loader.tf:210-211`: 0.25 vCPU and 512 MiB, so the heap is 384 MiB
  (`docker/services/Dockerfile:23`, MaxRAMPercentage 75).
  The guard admits at most about 262,000 typed rows, about 14,500 works, so the integrated
  load is refused with "typed graph needs about N MiB of heap".
- Heap needed: about 2.3 GiB at 1.8M rows, 3.1 GiB at 2.6M rows and 3.95 GiB at the
  3,264,000 bound.
  That is a container of about 5.3 GiB.
- Smallest Fargate size that covers the bound: 1 vCPU with 6 GB (a 4.5 GiB heap).
  Fargate valid sizes:
  https://docs.aws.amazon.com/AmazonECS/latest/developerguide/fargate-tasks-services.html
- Time: about 2 to 4.5 minutes of CPU on the Mac for 1.8M to 3.26M rows.
  Expect about 5 to 10 minutes on 1 Fargate vCPU, plus up to about 2.9 GB of S3 reads at
  the bound.
  This is an estimate; it was not measured on Fargate.
  Each loader task run, including every pending-status relaunch, verifies the whole export
  again.

## 4. Other limits checked at integrated scale

Refuse the integrated load, outside storage:
- `modules/services/.../runtime/NeptuneLoadCommand.scala:51`: `MaxSeconds = 35` bounds the
  whole advance, which needs minutes at this scale.
  Owner: service-engineer.
- `NeptuneLoadCommand.scala:80-81`: S3 `apiCallTimeout` is 4 s and the attempt timeout is
  3 s, which may cut off a 135 MB typed part read.
  Owner: service-engineer.
- `infra/terraform/environments/course/neptune_loader.tf:210-211`: task size, as in
  section 3.
  Owner: infra-engineer.

Do not refuse at integrated scale:
- Verifier `MaxCsvFiles` 2048 (:273) and `MaxIndexRows` 50,000 (:274): about 32 CSVs and
  about 100 index entries.
- Vector shards: `modules/spark/.../LoadArtifacts.scala:43-44` rolls a shard at 1,024 jobs or
  8 MiB.
  That matches `modules/services/.../runtime/EmbeddingWorker.scala:13-14` and storage's
  `EmbeddingBatch.readLoadManifest`, so the run gets more shards and no refusal.
  The count of shards is unbounded (B2 of P15-T4, spark-engineer).
- S3 Vectors put batch: `ProductionRuntime.scala:306-313` sets batch 8, request 512 KiB and
  metadata 2,048 B.
  The service limits are 500 vectors a call, a 20 MiB payload and 2 KB filterable metadata
  on CLASSIC indexes, and none of them depends on scale.
  https://docs.aws.amazon.com/AmazonS3/latest/userguide/s3-vectors-limitations.html
- DynamoDB: storage has no batch write; `DynamoPort` makes single conditional puts.
  `DynamoSubmissionLedger.scala:118` (384 KiB) holds one row for each load.
  No storage loader consumes the Spark `DYNAMODB` manifests.
- `S3BoundedTextReader.scala:20` (1 MiB source metadata) applies to each object.
