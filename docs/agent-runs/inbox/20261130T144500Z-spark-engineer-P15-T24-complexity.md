# P15-T24 complexity analysis of SparkExportMain

Symbols: n = input records (j09: 1.40M), W = works (102k), M = mentions (302k),
V = researchers, E = coauthor edges, T = sum over works of team size squared,
P = partitions (16), D = component diameter, K = k-core peeling levels,
F = published files, L = per-file filesystem round trip (HDFS create/close or S3 request).
Measured values come from the executor and DataNode logs of p15-spark-100k-1.

## Measured timeline of p15-spark-100k-1 (2 executors x 1 core x 2g)

| Time (UTC) | Phase | Source |
|---|---|---|
| 13:21-13:25 | input staging, canonical graph, temporal pairs | stages 3-225 |
| 13:25-13:30 | components and k-core rounds, analytics, evidence, vector cap | stages 225-1000 |
| 13:30:14-13:32:28 | 17 Parquet tables | 175 task commits |
| 13:32:45-13:33:33 | replay graph, runtime metrics, vector jobs, dynamodb | jobs 1129-1145 |
| 13:33:34-13:57:19 | stage 1534: `texts/`, 10,513 files, 24 min | DataNode log |
| 13:57:19-after 14:31 | stage 1550: `replay/coauthor-support/`, still running | DataNode log |

Stage 1534 is `text(evidence.documents ..., "texts")` in `LoadArtifacts.write`.
It writes one HDFS file per kept semantic document through `ExportTextOutputFormat`.
Stage 1550 is `text(evidence.pathSupport ..., "replay/coauthor-support")`.
It writes one HDFS file per strongest-neighbor edge.
The DataNode logged 4,661 plus 5,852 blocks in the first window, so exactly the 10,500
capped documents.
In the second window it logged 48,038 plus 18,670 blocks for 4.5 of 16 tasks, about
12,000 files per task, so about 190,000 files in total.

## Why a partition costs minutes

- The task is not CPU or GC bound.
  Executor young GCs took 3 ms every 10-20 s, and the cached partition was found locally.
- The task spends its time waiting on one `create`, `write`, `close` per file.
  Per client the DataNode saw one new block every 0.30-0.41 s in stage 1534
  (the two clients in lockstep 35 ms apart) and every 0.03-0.10 s in stage 1550.
  The code was sequential, so a task cost files x L.
- That is the iron-law cost model: O(F x L) with L about 30-400 ms and no overlap.
- Stage 1534: 656 files x 0.3 s = 3 min per task (matches 145-225 s).
- Stage 1550: 12,000 files x 0.04 s = 8 min per task (matches 6.4-8 min,
  22 min on the slower executor), plus a 34 s task commit that renames 12,000 files.
- The cause of L itself (a 400 ms client retry sleep on file close fits the lockstep
  pattern) is inferred, not proven from the logs.
  The fix does not depend on it, because it overlaps the latency.

## What still runs after 1550

1. `writeCsv`: two `saveAsTextFile` jobs, then 32 driver renames.
2. `inspect`: one task per artifact (about 270 files), hashing on executors.
3. `CloudExportPublication.publish` on the driver, which was one file at a time:
   HDFS read and SHA-256, S3 create, S3 read-back SHA-256, and for texts extra
   metadata HEAD requests.
   F is about 190,000 + 10,500 + 400 files.
   At the optimistic 0.1 s per file (3 requests) that is 5.6 h, at 0.25 s it is 14 h.
   This is a lower bound from the request count, not a measurement.
4. Verify of the uploaded index and `_SUCCESS`.

Estimated runtime of the committed code at this scale: stages through 1550 about
90-110 min, then at least 5.6 h of serial publication, so more than 7 h in total.
No step window of one to two hours could ever have passed.

## Complexity of every stage

| Stage | Cost | Grows 100k vs sample | Flag |
|---|---|---|---|
| Stage and verify j09 input | O(bytes), driver copy of at most 8,192 files | linear | serial but bounded |
| SparkInputs read, decode | O(n) | linear | none |
| CanonicalGraph build, checks | O(n), a few joins on hash keys, 3 counts | linear | none |
| Accepted identity components | O(rounds x n), 64-round cap, only with decisions | linear x rounds | none here |
| TemporalGraph teams | groupByKey on authors per work, O(M) | linear | `teams` is rebuilt twice |
| TemporalGraph pairs | O(T) expansion per work, reduceByKey by work and pair | quadratic in team size only | inherent |
| Community best and pairs | O(E) reduceByKey, two keyed joins | linear | none |
| Components | O(D x (V + E)); one shuffle per round, joins co-partitioned | grows with diameter | diameter bound |
| K-core | O(K x (V + E)); one shuffle per round | grows with peeling levels | level bound |
| ResearcherAnalytics | O(V + E) reduceByKey and keyed joins | linear | none |
| SelectedPaths | BFS O(hops x (V + E)), at most 16 pairs, none here | n/a | none here |
| GraphRecords | O(V + E + W) | linear | 2 counts |
| InitialEvidence | O(V + E + W) joins on hash keys, no broadcast | linear | cached `paths`, `documents` |
| VectorSelection | 1 countByValue pass, then sortBy O(n log n) of the cut type, zipWithIndex, one key collected | n log n | 4 jobs over the cached 1 GiB RDD, not hot |
| Parquet tables (17) | O(rows) each, one job each | linear | measured 2.2 min |
| NDJSON replay saves | O(rows), coalesce P | linear | measured 0.8 min |
| `texts/` and `coauthor-support/` | O(F x L), sequential per task | linear in F but L is 0.03-0.4 s | WORST OFFENDER, fixed |
| Neptune CSV | O(V + E) | linear | none |
| `inspect` | O(files) tasks | linear | none |
| `publish` | O(F x L), one file at a time on the driver | linear in F but L is 0.1-0.25 s | WORST OFFENDER, fixed |
| `verify` on reuse | O(F x L) serial | linear | not fixed, reuse only |

No stage uses a cartesian product, an unkeyed self-join, a per-element driver loop,
a lookup per row, or a collect inside a loop.
Only `SelectedPaths` calls `lookup` per path pair, bounded at 16 pairs.
The round-based stages launch a few jobs per round.
The truncated driver log shows 45 component rounds between 13:24:39 and 13:26:16,
about 2.2 s per round; the k-core rounds are not in it.
Round count grows with graph diameter and peeling levels, but a round is one shuffle of
16 partitions, so all rounds together stayed under about 5 of the 9 minutes of compute.

## Changes made

1. `ExportTextOutputFormat` writes through `ConcurrentTextWriter`, 32 threads per task
   (configurable by `scholarchain.export.text-writers`).
   Each file is created and closed on its own pooled thread, in flight at most 4 x threads,
   with the bytes copied because Hadoop reuses the `Text`.
   `close` waits for every file and rethrows the first failure.
2. `CloudExportPublication.publish` copies and verifies 64 files at a time in batches
   of 512 files or 32 MiB of lineage companions.
   The index rows are written by the driver thread in submission order, so the index and
   `_SUCCESS` hash are identical to a sequential publish.
   The first failure cancels the batch and rethrows its original exception type.

Not changed: records, file names, hashes, run manifest parameters and run ID.

## Not done (listed, not needed for the two slow stages)

- Persist `teams` in `TemporalGraph`: saves one groupByKey and join shuffle.
- Drop the per-round `join` and `count` in components and k-core by carrying a change flag.
- Replace the VectorSelection `sortBy` with a bounded per-type threshold search.
- Parallel `verify`: only used when a completed run is reused.

## Test that pins the cost model

`tests/module-unit/spark/scholarchain/spark/ExportThroughputSuite.scala`:
every selected create blocks until 8 are in flight at once, and fails after 5 s if not.
A sequential writer or publisher can never reach 8, so it fails; no wall-clock assertion.
It also checks that the bytes, the index order and the SHA-256 of 200 files are unchanged.

## Measured local comparison (simulated 30 ms per create on the local filesystem)

| Case | Before (1 thread) | After |
|---|---|---|
| 600 text files, writer | 23.9 s | 1.43 s (32 threads) |
| 600 published files | at least 18 s (30 ms x 603 creates, computed) | 5.0 s (64 threads) |

The publication before-figure is computed, not run.
These are latency overlaps, not a model of S3; the 100k figure below is a projection.

## Projection at 100k on 3 executors x 1 core x 3g

| Phase | Estimate | Reasoning |
|---|---|---|
| Compute through evidence | 6 min | measured 9 min on 2 cores, scaled by 2/3 |
| Parquet and NDJSON replay | 2 min | measured 3 min, scaled by 2/3 |
| `texts/` and `coauthor-support/` | 8-12 min | 200k files, 3 x 32 writers, plus task commits |
| CSV, inspect, index | 3 min | not measured; nothing was logged after stage 1550 |
| Publication | 7-14 min | 200k files x 0.1-0.25 s / 64, driver CPU permitting |
| Total after cluster ready | 26-37 min | target 30 min is possible, not certain |

The two estimates with the widest error are the S3 per-file cost and the HDFS
create rate under 96 threads on one 4-vCPU node.
Recommended for infra-engineer: keep the step timeout at 75 min or more so a slow
publication still completes, because the run now ends by itself; the executor sizing
3 x 1 core x 3g needs the YARN allocatable memory of the core node to be at least
3 x 3.4 GiB plus the driver container (1.4 GiB), about 11.6 GiB; if it is smaller use
3 x 1 core x 2g with `--driver-memory 2g`.
