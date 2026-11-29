# P11 runtime metrics export replay

Start from the Track 1 worktree with the retained local Hadoop J09 output.
The Hadoop input started at the committed 12,587-byte DBLP sample.
Its snapshot is `snapshot:dblp:sample`.

```sh
spark_root=/Users/talha/dev/ScholarChain-t1
spark_j09="$spark_root/target/c24-emr-local-handoff/hadoop/snapshot=dblp.sample"
spark_j09="$spark_j09/run_id=74147535f4227d4e82a568db69075e15/J09-graph-candidate-export"
spark_output="$spark_root/modules/spark/target/p11-runtime-metrics-local"
spark_j09_hash=b9ddad32e1579b76fb5882ed2d23e99f7320b974f98ca007feed62f6973c1622
scripts/locked-check.sh "sparkAnalytics/Test/runMain scholarchain.spark.SparkExportMain \
  --master local[2] --j09 $spark_j09 --output-root $spark_output \
  --bucket scholarchain-spark-fixture --start-year 1989 --end-year 2026 \
  --partitions 2 --code-version p11-runtime-metrics-v3 \
  --j09-manifest-sha256 $spark_j09_hash"
```

The CLI exited 0 and produced `run:45c532db8b4aeeda7cbed29a3719c0c4`.
The output is below the stated root at
`run_id=45c532db8b4aeeda7cbed29a3719c0c4/window=1989-2026`.
The local POSIX marker has no payload.
The file-backed cloud publication regression verifies the digest-bearing cloud marker.

The CLI reported 24 works, 59 authorships, 107 coauthor edges, 144 nodes, 190 edges,
42 load manifests and zero integrity violations.
Independent readback verified four Neptune CSVs and two runtime metric shards.
The shards contain 59 unique ResearcherMetrics records with the exact run, 1989 to
2026 window and `researcher-graph-analytics-v1` policy.
That equals the separately reported Parquet researcher metric count.
The same readback joined all metric researcher IDs to exported graph nodes.

SHA-256 of the local `_load-manifests.ndjson`:
`5b785fac3c526456b9335100eb887d0cf99e849bc4f53947602d5f208ba41df2`.

The distinct-coauthor histogram is `1:4 2:18 3:12 4:10 6:7 7:8`.
Eight provisional researcher rows tie at seven distinct coauthors.
Sorting tied rows by stable researcher ID places these two first:

| Label | Researcher ID | Maximum-team work |
| --- | --- | --- |
| Tsung-Yi Ho | `researcher:sc1:1972891afc9f74a563866987a176d6fb` | See below |
| Mingxuan Yuan | `researcher:sc1:575e1212b313c7d54f06e7bbaf03da9e` | See below |

Both cite `work:dblp:conf/dac/LiuXPYZYH024` as a maximum-team work.

The red condition was reproduced with this focused test command:

```sh
scripts/locked-check.sh \
  'sparkAnalytics/testOnly scholarchain.spark.SparkExportSuite -- --tests *workflow*'
```

It exited 1 at the new assertion `missing runtime metric shards`.
After the implementation, queued `sparkAnalytics/test` passed 26 of 26 tests.
