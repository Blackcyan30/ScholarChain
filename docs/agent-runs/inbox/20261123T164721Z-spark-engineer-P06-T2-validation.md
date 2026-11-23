# P06-T2 local Spark producer evidence

The [export contract](../../../modules/spark/EXPORT.md) documents partitioning,
shuffle boundaries, source mapping, evidence algorithms, and loader companion files.
This run used Spark 3.5.9, Java 17.0.21.1, `local[2]`, and two hash partitions.
It used the existing bounded four-source J09 result, which had 747 accepted rows,
no rejected rows, and no match decisions.

```bash
source toolchain/env.sh
spark_hadoop=/private/tmp/scholarchain-p04-locale.pATlou/ordinary
spark_j09="$spark_hadoop/snapshot=dblp.sample"
spark_j09="$spark_j09/run_id=22b222d5ff10d5ecc7464cbe28212054"
spark_j09="$spark_j09/J09-graph-candidate-export"
spark_out=/private/tmp/scholarchain-p06-export.bdpqRa
sbt -Dsbt.task.cpus=1 "sparkAnalytics/Test/runMain scholarchain.spark.SparkExportMain \
  --master local[2] --j09 $spark_j09 --output-root $spark_out \
  --bucket scholarchain-spark-fixture --start-year 1989 --end-year 2026 \
  --partitions 2 --code-version p06-local-v1 --event-log-dir $spark_out/events"
```

The command passed.
Its result is below `spark_out` at
`run_id=0fa382465fce48cad85042bef6e8af58/window=1989-2026`.
The URI mapping starts at `s3://scholarchain-spark-fixture/spark/`, followed
by the same run and window segments.
The selected window includes both endpoint years.

| Output | Rows |
|---|---:|
| WorkRecord | 64 |
| AuthorshipRecord | 186 |
| GraphNode | 578 |
| GraphEdge | 739 |
| CoauthorEdge | 343 |
| CollaborationStats | 186 |
| CommunityMembership | 186 |
| CommunitySize | 139 |
| CrossCommunityEdge | 204 |
| PathEvidence | 139 |
| SemanticDocument | 495 |
| LoadManifest | 29 |

J09 supplied 59 provisional authorships, 15 teams and 107 v3 pair candidates.
The graph contains 186 researcher, 186 mention, 64 work, 31 topic, 106 institution,
and five venue nodes.
There are 186 AUTHORED, 343 COAUTHORED_WITH, 41 PUBLISHED_IN, 109 AFFILIATED_WITH,
and 60 HAS_TOPIC edges.
All 343 pair weights have one supporting publication in the real unresolved sample.
Distinct degrees of 1, 2, 3, 4, 6 and 7 occur for 14, 54, 36, 30, 28 and 24
researchers, respectively.
There are 92 singleton and 47 two-member communities under reciprocal strongest
influence.
Semantic documents comprise 186 researcher profiles, 139 community summaries,
139 collaboration paths and 31 topic summaries.
The input had zero supplied abstract texts.

The completed event log is under `spark_out/events`.
It records 29 jobs, 84 completed stages and 199 task completions.
Of the completed stages, 73 have DAG parents.
The stage task count distribution is 3 stages with 1 task, 75 with 2, 3 with 4,
1 with 10, and 2 with 12.
Shuffle read was 2,466,135 bytes and shuffle write was 1,612,391 bytes.
The graph, DynamoDB, and vector-job NDJSON outputs have 2 shards each.

Offline Python inspection passed for unique nodes and edges, all graph endpoints,
the exact support count and year bounds of every coauthor pair, the AUTHORED support
for both endpoints, manifest shard byte hashes and NDJSON line counts, the Neptune
CSV index and ID coverage, all 495 semantic text hashes, and all 139 path support URIs.
A Parquet footer test checks the v1 required and optional repetition, UTF8 binary
and integer primitives, list element repetition, and nested provenance.

| File | SHA-256 |
|---|---|
| `_load-manifests.ndjson` | `a53ecc930237607d6e72c7bc4c6d4eb983a3cc59d3e38aa2b5edf9009afe71f9` |
| `replay/neptune-files.ndjson` | `2f49170c4641d1a8afce96c16dbefe35c7fc5f2f20757daa0e9fe83630640522` |

The manifests identify 24 S3 parts, two DynamoDB shards, two vector-job shards and
one Neptune CSV prefix.
The two vector-job shards have 254 and 241 rows.
Use every exact URI from the load manifest to resolve a file or the Neptune prefix.
The independent consumer proof is P06-T3.
