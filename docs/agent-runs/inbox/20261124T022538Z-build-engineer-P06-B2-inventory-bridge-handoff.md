# Track 2 Spark inventory and publication handoff

The packaged public CLI ran against upstream Spark 4.1.3 under Java 17.0.21.1.
It loaded Scala library and reflect 2.13.17 and upstream Hadoop 3.4.2.
Spark and Hadoop remain Provided in the release assembly.
The fixture maps HDFS and S3 URIs to Hadoop local filesystem storage.
The managed EMR runtime and live S3 still require a bounded AWS run.

## Exact proved inputs

Spark code was overlaid on snapshot `609d520bd4ab7704d8bb25b490152999a549dbcd`.
The scratch root is `/tmp/scholarchain-t1-p06-b2-spark413`.
The retained jar is `bridge-inventory-probe/sparkAnalytics-inventory-4.1.3.jar`.

```text
Jar SHA-256
74a923768c7e342268adf79d71d2809359dd2def35e13aa2bc7d47523188312f
J09 manifest SHA-256
08953d7d3ca42c0444b822f24c39e57305ed3e42901b07f380031342c2a2c0e1
Fixture input inventory SHA-256
3167fa987737410edd238c81d1a59efa17d223f66350df1e6b71d6e8e6df1df9
```

J09 is `run:22b222d5ff10d5ecc7464cbe28212054`.
Archived Phase 5 is `run:ad8dbcdda0e404ce4076772009c3f6f7`.
J09 supplies 20 objects including its completion marker and manifest.
Phase 5 supplies three objects containing 47 accepted, 13 conflict and 12 unresolved rows.
The archived rejected file is empty and was left outside the Spark input list.
The 23 selected input files contain 131,645 bytes.
The archived Phase 5 output did not undergo a new verification run.

```text
phase5/accepted.jsonl
baaeff37129764586203671d6ba1b0549444c25dfa64bfb167ad4a5690c1db9c
phase5/conflict.jsonl
e7d917f9ef3e9bd4ad991c79f339391e98769af326cd3da2293753fd7534070d
phase5/unresolved.jsonl
a8dc0a2aa4ba4055dce40b53ccd7621d369e809c8b69c0bce401c9a01b736e61
```

## Offline launch and readback

`bridge-inventory-probe/arguments-cloud.json` contains the full executed argument vector.
The exact input inventory resides at this path relative to the scratch root.

```text
bridge-inventory-probe/stores/s3/bounded/j09/actual-j09-v2/_input-inventory.json
```

Run the following from the scratch root on the same checkout and fixture files.
The wrapper sets up the fixture adapter and explicitly selects the packaged jar.

```bash
source toolchain/env.sh
python3 bridge-inventory-probe/run-actual-bridge.py cloud
python3 bridge-inventory-probe/verify-receipt.py
```

The cloud fixture object root is the concatenation of these lines.

```text
s3://scholarchain-bridge-fixture/pipeline-work/p06-b2-inventory/spark/
run_id=4df43f6d94afdf269b1a291282195ac2/window=1989-2026/
```

Read the equivalent object path under `bridge-inventory-probe/stores/s3`.
The readback script checked the exact inventory and all indexed output files.
`bridge-inventory-probe/readback-evidence.json` contains the signed-by-hash receipt.

```text
_publication-index.ndjson SHA-256
8f09c630f53034d207c931144a62b6d71922984ed9ecd0fb0f794f43669c3189
_SUCCESS SHA-256
a98ee8a25723e453a6032c34b058a6fc9e806e7221c1f6f9c1ff61dd23d1a3f0
_run-manifest.json SHA-256
db32fb05fbd7dfb4b0ba8fad629d6968c2025c27709d387bdd99a3fff85a637e
_load-manifests.ndjson SHA-256
9bb0feca962db99bfa4af51a3d469c9bcf709318a788b5b3015504b8d923381b
_counters.json SHA-256
be2984cf9d80c81d8d7e9d7ea00f23d9e60bf8f13100234505bed6c765941426
```

The prefix-adapted scratch replay used the unchanged loader validation and storage code.
It accepted 562 graph nodes, 752 graph edges, 334 coauthor records and 64 works.
It replayed 664 Dynamo rows and 469 embedding documents across 42 load manifests.
All 36 Parquet files had valid header and footer magic.
Counters and destination row totals are the same as the earlier packaged local export.
Logs are `cloud.log`, `class-cloud.log` and `cloud-loader.log` in the probe directory.

## Proposed Track 2 launch on the approved EMR workflow

Proposed release label `emr-spark-8.2.0` in `us-east-2`.
Populate the reviewed workflow variables from the approved plan and real S3 readback.
Stage J09 and Phase 5 bytes under `bounded/j09/<snapshot>/` as shown below.
Use the built jar hash above if the candidate bytes are approved unchanged.
Generate the real `_input-inventory.json` with real S3 decision URIs.
Hash that inventory after staging; the fixture inventory uses a fixture bucket.
The workflow constructs this `spark-submit` argument shape.

```bash
bridge_j09=s3://$bridge_curated/bounded/j09/$bridge_snapshot/
bridge_atoms=${bridge_j09}phase5/accepted.jsonl
bridge_atoms+=,${bridge_j09}phase5/conflict.jsonl
bridge_atoms+=,${bridge_j09}phase5/unresolved.jsonl
bridge_release=s3://$bridge_artifact/releases/$bridge_revision
bridge_jar=$bridge_release/jobs/sparkAnalytics-0.1.0-SNAPSHOT.jar

spark-submit --master yarn --deploy-mode cluster \
  --class scholarchain.spark.SparkExportMain \
  --conf spark.dynamicAllocation.enabled=false \
  --num-executors 2 --executor-cores 1 --executor-memory 2g "$bridge_jar" \
  --j09 "$bridge_j09" --j09-manifest-sha256 "$bridge_j09_sha" \
  --input-inventory "${bridge_j09}_input-inventory.json" \
  --input-inventory-sha256 "$bridge_inventory_sha" --bucket "$bridge_curated" \
  --start-year 1989 --end-year 2026 --partitions 2 --code-version "$bridge_revision" \
  --decisions "$bridge_atoms" \
  --output-root "hdfs:///tmp/scholarchain/spark/$bridge_workflow_run" \
  --publish-root "s3://$bridge_curated/pipeline-work/$bridge_workflow_run/spark/"
```

The offline proof also supplied comparison years 1989 through 2009.
Use those options in the approved workflow when comparison output is required.
The job emits the actual `EXPORT_BASE_URI` and Spark `RUN_ID`.
Read back `_SUCCESS`, `_publication-index.ndjson` and all indexed object bytes.
Require the marker to bind the index SHA and each listed object to match its SHA.
Verify both input run IDs, the real input inventory SHA and the managed runtime fields.
Retain Spark stage evidence, the exact jar digest and the actual run/window URI.
Live app and output identity depend on the approved plan and real artifact locations.
No deployed runtime or S3 copy is represented by this offline evidence.
