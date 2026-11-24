# Track 2 archived-input bridge evidence

This evidence covers the initial Spark publication patch with upstream Spark 4.1.3.
It uses Java 17 and external Scala library and reflect 2.13.17.
The packaged public CLI exercised the production publisher through a file-backed
Hadoop connector that handles only the fixture S3 and HDFS URI schemes.
The exact Amazon EMR distribution and real S3 remain to be tested.

## Artifacts and provenance

- Snapshot before Spark overlays: `609d520bd4ab7704d8bb25b490152999a549dbcd`.
- Scratch root: `/tmp/scholarchain-t1-p06-b2-spark413`.
- Retained jar relative to that root: `bridge-probe/sparkAnalytics-initial-4.1.3.jar`.
- Jar SHA-256: `da43f3215b343767173ff79d82425d71479e6c94fda9f0fd794f027ed2f8d719`.
- J09 graph export: `run:22b222d5ff10d5ecc7464cbe28212054`.
- J09 manifest SHA: `08953d7d3ca42c0444b822f24c39e57305ed3e42901b07f380031342c2a2c0e1`.
- Phase 5 batch: `run:ad8dbcdda0e404ce4076772009c3f6f7`.
- Phase 5 input: `/tmp/scholarchain-p05-b357-review.R2cXyIK7/batch`.

The exact observed Spark inputs are staged under `bridge-probe/stores/s3/bounded`.
The J09 directory is `j09/actual-j09-v2`.
Decision objects are in `phase5/actual-phase5`.
The archived `rejected.jsonl` is empty and was not supplied.

| Decision object | Rows | SHA-256 |
|---|---:|---|
| `accepted.jsonl` | 47 | `baaeff37129764586203671d6ba1b0549444c25dfa64bfb167ad4a5690c1db9c` |
| `conflict.jsonl` | 13 | `e7d917f9ef3e9bd4ad991c79f339391e98769af326cd3da2293753fd7534070d` |
| `unresolved.jsonl` | 12 | `a8dc0a2aa4ba4055dce40b53ccd7621d369e809c8b69c0bce401c9a01b736e61` |

The Phase 5 J01 parent is `run:855eb05440f8ea4f7ba1397e1f0375eb`.
The four-source J09 J01 parent is `run:460653122ed6f4459053acd86cda4eea`.
Both use `snapshot:dblp:sample` and matching work and mention IDs and payloads.
This replay carries the existing archived decisions, including the 13 conflicts.
It did not regenerate or validate the current Phase 5 draft.

## Exact archived test arguments

The offline wrapper and complete JVM argument vectors are under `bridge-probe`.
Run from the isolated snapshot after sourcing `toolchain/env.sh`.

```bash
python3 bridge-probe/run-actual-bridge.py cloud
python3 bridge-probe/run-actual-bridge.py local
python3 bridge-probe/verify-receipt.py
```

The `cloud` wrapper uses the following app arguments after the main class.
The `local` wrapper replaces the HDFS output root and omits `--publish-root`.

```bash
bucket=scholarchain-bridge-fixture
j09=s3://$bucket/bounded/j09/actual-j09-v2
phase5=s3://$bucket/bounded/phase5/actual-phase5
decisions=$phase5/accepted.jsonl,$phase5/conflict.jsonl,$phase5/unresolved.jsonl
j09_sha=08953d7d3ca42c0444b822f24c39e57305ed3e42901b07f380031342c2a2c0e1
event_dir=/tmp/scholarchain-t1-p06-b2-spark413/bridge-probe/events-cloud

# Main class: scholarchain.spark.SparkExportMain
--master 'local[2]' --bucket "$bucket" --j09 "$j09" \
--j09-manifest-sha256 "$j09_sha" --decisions "$decisions" \
--start-year 1989 --end-year 2026 \
--comparison-start-year 1989 --comparison-end-year 2009 \
--partitions 2 --code-version p06-b2-actual-archive-proof \
--event-log-dir "$event_dir" --output-root hdfs:///p06-b2-stage \
--publish-root "s3://$bucket/pipeline-work/p06-b2-archive/spark"
```

## Readback

The cloud run ID is `run:6921312112dd86771837c9f8ded98c1f`.
Its cloud fixture object root is the concatenation of these lines.

```text
s3://scholarchain-bridge-fixture/pipeline-work/p06-b2-archive/spark/
run_id=6921312112dd86771837c9f8ded98c1f/window=1989-2026/
```

The backing bytes are at the same object path under `bridge-probe/stores/s3`.
`readback-evidence.json` holds the full receipt and validated destination totals.

| Published evidence | SHA-256 |
|---|---|
| `_publication-index.ndjson` | `bf845a2389c0062d1c3834052b045475628fe54707aaadd7b3001ae3aaf7f672` |
| `_SUCCESS` | `f087ac3ff2a950ab63188dad8e848d56aa1f9249e20917f794a0756f62d62b5e` |
| `_run-manifest.json` | `1c2127a4d90b3f856dd0058bb3ca1acb1016f2f5489ba82daf423e20a47d1913` |
| `_load-manifests.ndjson` | `1023192ae2c8693cd53446ffdfad333302b4c686faff76db95206fd2f52fdeff` |
| `_counters.json` | `be2984cf9d80c81d8d7e9d7ea00f23d9e60bf8f13100234505bed6c765941426` |

All 677 indexed files passed SHA-256 readback, totaling 3,429,985 bytes.
There were 36 Parquet files with valid header and footer magic.
Cloud and local counters were byte-identical, with zero integrity violations.
The unchanged replay ran on the packaged local output.
The cloud replay used the exact published files with one scratch base-URI adaptation.
Both used the same loader verification, GraphBatch, DynamoStore and EmbeddingBatch.
See `local-loader.log` and `cloud-loader.log` in `bridge-probe`.
The Spark, Scala library, reflect and application class origins are in `class-cloud.log`.

## Managed release verification

The proposed release label is `emr-spark-8.2.0`.
For the live workflow, stage the same J09 payload under the approved curated prefix
`bounded/j09/<snapshot>/` with decision objects in its `phase5/` subdirectory.
Use the packaged job under the selected immutable artifact release prefix.
The reviewed workflow supplies the YARN runner and approved S3 publication prefix.
Its additional input-inventory flags require the coordinated Spark revision and rebuild.
Use a fresh workflow run ID and record the actual output URI and publication index SHA.
Fixture URIs and digests are evidence for this offline run.
Exact regional release availability, runtime class origins and live S3 readback remain
subject to the approved bounded run, with no AWS calls made by this probe.
