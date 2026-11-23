# Local temporal collaboration export

`scholarchain.spark.SparkExportMain` reads a completed Hadoop J09
`graph-export-v2` directory, with optional version 1 MatchDecision files.
It validates typed wire envelopes, declared input run and snapshot IDs, and
the work, mention, team, authorship and v3 pair references used by Spark.
Input directories and decision run contents must stay immutable for the run.

The job accepts one inclusive publication window per invocation.
Undated works are excluded from that window.
Accepted work and author pairs are undirected, regardless of file order.
Every accepted work and mention endpoint must exist in the selected input.
Explicit provisional researcher IDs participate only when named by an accepted pair.
Component representatives use a dated work first, then a Crossref work, then the
lowest stable work ID among remaining ties.
The representative WorkRecord supplies the canonical year and source metadata.
Its graph node records the source work IDs and decision runs of the component.
Author components prefer a validated ORCID, an explicit researcher ID, a source
author anchor, then the lowest mention ID.
A component containing contradictory authoritative identifiers, or a pair that
the selected decisions also reject or mark as conflict, fails export.
After anchor selection, validation also covers accepted components that produce
the same canonical researcher ID.
Minimum accepted confidence and decision run IDs record the component's evidence.
An accepted researcher node points to all source mentions and Phase 5 decision
runs, endpoints and evidence records that contributed to its identity.
The identity can use mentions outside the publication window, while authorship
and metric rows use only works included in the window.
Without an accepted link, a deterministic researcher ID derived from the source
mention preserves the unresolved slot.
Source mentions remain distinct in the graph even when authorship resolves to
the same researcher.
The run manifest binds the J09 run and up to 4,096 selected external decision files.
When files are selected, the `decisionArtifacts` parameter contains a JSON array
of qualified `uri` and `sha256` entries sorted by URI.
The `decisionSelectionHash` parameter hashes that array's UTF-8 bytes.
Supply the same concrete files and verify their raw SHA-256 digests to replay the
selection, even if the original command selected a directory.

## Reproduce the bounded replay fixture

Produce the four-source local Hadoop sample using
[the bounded driver](../hadoop/JOBS.md#bounded-local-driver).
Set `spark_j09` to its completed `J09-graph-candidate-export` directory.
The sample has no accepted entity decisions.
Run from the repository root.

```bash
source toolchain/env.sh
spark_output="$(mktemp -d /private/tmp/scholarchain-p06-export.XXXXXX)"
spark_events="$spark_output/events"
mkdir "$spark_events"
sbt -Dsbt.task.cpus=1 "sparkAnalytics/Test/runMain scholarchain.spark.SparkExportMain \
  --master local[2] --j09 $spark_j09 --output-root $spark_output \
  --bucket scholarchain-spark-fixture --start-year 1989 --end-year 2026 \
  --partitions 2 --code-version p06-local-v2 --event-log-dir $spark_events"
```

The main prints the output path, logical S3 base URI, run ID and table counts.
An existing completed run in the same output root is reused.
Writes take place below a sibling staging directory on a shared POSIX filesystem,
then publish by atomic rename.
The local bucket name defines object addresses for offline replay.
The command does not upload the exported files.

## Graph and analytics

Work aliases are joined to source mentions and resolved using accepted author links.
Distinct canonical researcher IDs on a canonical work determine the team size `n`.
Hadoop candidate endpoints join to those resolved mention IDs.
The canonical authorship teams also supply pairs after merges and for sources
that have no Hadoop J07 and J08 partitions.
The graph drops self-pairs and reduces both streams by
`(canonicalWorkId, researcherA, researcherB)` before aggregating each pair.
Every CoauthorEdge contains the exact joint publication count, year bounds and
all supporting canonical work IDs in sorted order.

The separate D3 influence sums `1 / (n - 1)` once per supporting work.
Solo works generate no pair and contribute to the researcher's publication and
team-size measures.
Each paper's influence is rounded to 18 fractional digits with half-even
rounding and the sum uses integer units.
Exact publication counts determine weighted degree.
The collaboration table retains publication count, distinct neighbors,
coauthor occurrences, average and maximum coauthors per publication, all
canonical works tied for that maximum, and weighted degree.
The producer checks coauthor occurrences against the sum of joint edge counts.

The initial community method assigns mutual strongest neighbors to a pair
community and all other researchers to singleton communities.
Strength is the D3 influence and equal scores prefer the lower researcher ID.
The lower member ID represents a pair community.
Cross-community rows retain all contributing CoauthorEdge IDs.
One-hop evidence keeps the actual coauthor edge each non-isolate ranks first,
deduplicates the selected edges, and writes at most one selection per researcher.
The support URI describes the actual CoauthorEdge record.
The initial algorithms use bounded joins and reductions with no iterative
checkpoint state.
They cover the replay fixture while later work adds component, selected
multi-hop path, bridge, k-core and temporal comparison outputs.

Researcher, community and path summaries use the computed graph records.
Topic summaries count selected works carrying the source's topic assignment.
Paper summaries use supplied abstract text when present.
Every document has an explicit publication window, provenance and source
pointers, with NFC-normalized UTF-8 bytes at its text URI.

## Output and replay

Every table is below `run_id=<id>/window=<start>-<end>/parquet/<table>/`.
The Parquet schema includes the envelope fields and required nested list
elements specified by [core schema v1](../core/MODULE.md#parquet-mapping).
The collaboration metrics table uses the Spark-local `CollaborationStats` v1
envelope pending component and bridge enrichment.
The D3 influence is in each COAUTHORED_WITH GraphEdge's properties.

- `replay/graph/part-*` contains versioned GraphNode, GraphEdge, CoauthorEdge and
  WorkRecord envelopes for constructing the bounded Track 2 GraphBatch.
- `replay/neptune/` holds typed vertex and edge CSV shards.
  The NEPTUNE manifest identifies this prefix and its record count excludes
  CSV headers and auxiliary support.
  Its digest is the SHA-256 of `replay/neptune-files.ndjson`, which names and
  hashes every CSV object by ascending path.
  An offline verifier checks the index and each CSV shard before using the
  accompanying graph replay records.
- `replay/dynamodb/part-*` holds community and path evidence envelopes.
- `replay/vector-jobs/part-*` holds version 1 SemanticDocument envelopes.
  Each S3_VECTORS manifest names one UTF-8 NDJSON shard and its byte hash and
  line count.
  The document's `textS3Uri` maps to a file under `texts/`.
- `_load-manifests.ndjson` contains v1 LoadManifest envelopes.
  Each ordinary S3 manifest binds one Parquet part or one graph replay shard
  to its exact file bytes.

Replace the printed S3 base URI with the printed export path to locate any
replay object.
The Neptune prefix maps to a directory, and its index URI maps to a file.

## Partition and shuffle boundaries

Spark reads the named Hadoop parts in parallel.
The configurable hash partitioner applies to duplicate reduction, link and
mention lookup, work teams, pair support, pair totals, degree, community,
path and graph endpoint joins.
When accepted decisions exist, their connected components use synchronous
minimum-label propagation with a 64-round convergence limit.
Spark uses executor-local checkpointing to truncate the per-round RDD lineage.
Loss of those checkpoint blocks requires retrying the export from its immutable
inputs.
The graph relation and supporting records remain distributed.
Spark materializes the reused canonical and temporal tables with
`MEMORY_AND_DISK` persistence and releases them after export.
Replay NDJSON coalesces to at most the configured number of partitions.
Each Parquet output sits under a run and window directory; the base graph,
metrics and evidence writes inherit their computed RDD partitions.
Each pair's complete supporting work IDs and each paper's full team must fit
in one executor record.
An accepted researcher's complete identity provenance must also fit in one
executor record.
Pair expansion is quadratic in a publication's distinct canonical team size.
No graph or all-pairs data is collected to the driver.
The driver reads run and partition metadata, computes totals and collects
bounded decision-origin and part-file descriptors.
The file hash and Parquet footer checks run on executors.
Supply `--event-log-dir` to record Spark stages and shuffle metrics locally.
