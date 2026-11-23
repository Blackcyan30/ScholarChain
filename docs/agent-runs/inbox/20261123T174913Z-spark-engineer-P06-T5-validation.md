# P06-T5 local Spark validation

The four-source J09 sample comes from the bounded Hadoop run used in P06-T2.
It has no accepted identity decisions.
The production entry ran on pinned Spark 3.5.9 and Java 17.0.21.1, with two local
Spark threads and two hash partitions.

```bash
source toolchain/env.sh
spark_j09=/private/tmp/scholarchain-p04-locale.pATlou/ordinary
spark_j09="$spark_j09/snapshot=dblp.sample/run_id=22b222d5ff10d5ecc7464cbe28212054"
spark_j09="$spark_j09/J09-graph-candidate-export"
spark_out="$(mktemp -d /private/tmp/scholarchain-p06-t5-sample.XXXXXX)"
mkdir "$spark_out/events"
a=researcher:sc1:8d02c4e4c47e9f154966f4f5c4797fc4
b=researcher:sc1:ab075f2727070d44d14f7a57e81df6c3
c=researcher:sc1:461d4998f49ab6d6d460ce63baef35f6
sbt -Dsbt.task.cpus=1 "sparkAnalytics/Test/runMain scholarchain.spark.SparkExportMain \
  --master local[2] --j09 $spark_j09 --output-root $spark_out \
  --bucket scholarchain-spark-fixture --start-year 1989 --end-year 2026 \
  --comparison-start-year 1989 --comparison-end-year 2009 --partitions 2 \
  --code-version p06-analytics-v1 --event-log-dir $spark_out/events \
  --path-pairs \"$a,$b;$a,$c\""
```

The observed `spark_out` was `/private/tmp/scholarchain-p06-t5-sample.XkAGlI`.
The export is in `run_id=f204364bd9ab32efa1dcf2a95d85ea7d/window=1989-2026`
below that directory.
The logical bucket is `scholarchain-spark-fixture`.
The sample read 59 Hadoop authorship, 15 teams and 107 pair-candidate records.

| Primary window quantity | Observed |
|---|---:|
| Works | 64 |
| Authorship rows and active researchers | 186 each |
| Graph nodes and edges | 578 and 739 |
| Coauthor edges | 343 |
| Components and isolate researchers | 47 and 0 |
| Largest component | 8 / 186 (4.3011%) |
| Component and core iterations | 2 and 6 |
| Communities | 139 |
| Singleton and two-member communities | 92 and 47 |
| Cross-community edges | 204 |
| Path evidence rows | 140 |
| Selected paths | 1 one-hop result and 1 disconnected pair |
| Comparison rows | 186 |
| Semantic documents | 496 |
| Load manifests | 42 |
| Integrity violations | 0 |

Parquet row readback found one publication per researcher in this sample.
Distinct degree, coauthor occurrences, weighted degree, average and maximum team
coauthors, and coreness share this frequency distribution.
Each sample researcher is a separate unresolved mention active on one publication.

| Metric value | Researchers |
|---:|---:|
| 1 | 14 |
| 2 | 54 |
| 3 | 36 |
| 4 | 30 |
| 6 | 28 |
| 7 | 24 |

Bridge score values from the Parquet file were 0 (14), 0.5 (36), 0.6667 (18),
0.75 (12), 0.8333 (8), 0.8571 (6) and 1 (92).
The same 33 researcher IDs appear in both windows.
They each have zero distinct-degree changes and the same component and community
member sets.
The other 153 have an absent comparison row body and null deltas.
The separate hand graph measures nonzero temporal changes through linked identities.

The Spark event log records 62 completed jobs, 192 completed stages and 414 tasks.
Successful tasks read 2,970,529 and wrote 1,924,320 shuffle bytes.
Of the executed stages, 171 had two tasks and 11 had one.
The remaining stages read larger physical input and output partition sets.
The DAG is in `events/local-1795455880095`.
The stage, task and shuffle totals and byte-level validation are in
`dag-and-bytes.log` beside the output.
The event log includes source joins, component and core convergence, the selected
path layer, separate comparison analytics, Parquet writes and manifest inspection.
The [export contract](../../../modules/spark/EXPORT.md#partition-and-shuffle-boundaries)
documents hash keys, occupied-member sharding and checkpoint state.

The existing physical checker verified 36 Parquet files and 1,317 Neptune CSV rows.
Byte-level readback verified 42 manifest digests, 496 text hashes and 140 path
sources.
`physical.log` and `metrics.log` hold the physical check and direct Parquet counts.
The native-provenance regression has separate RED and GREEN logs, named
`/private/tmp/scholarchain-p06-t5-native-red.log` and
`/private/tmp/scholarchain-p06-t5-native-green.log`.
