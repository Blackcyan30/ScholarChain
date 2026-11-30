# Temporal collaboration export

`scholarchain.spark.SparkExportMain` reads a completed Hadoop J09
`graph-export-v2` directory, with optional version 1 MatchDecision files.
It validates typed wire envelopes, declared input run and snapshot IDs, and
the work, mention, team, authorship and v3 pair references used by Spark.
Input directories and decision run contents must stay immutable for the run.

The job accepts a primary inclusive publication window and an optional comparison window.
Both exclude undated works and use the same canonical identities and inclusion rules.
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
An accepted researcher node points to its source mentions, Phase 5 decision runs,
endpoints and stable evidence IDs.
Native record keys stay in the original version 1 decision, traceable through the
J09 input or the manifest's selected decision file and digest.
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
  --comparison-start-year 1989 --comparison-end-year 2009 \
  --partitions 2 --code-version p06-analytics-v1 --event-log-dir $spark_events"
```

The main prints the output path, logical S3 base URI, run ID, table counts,
singleton researcher count, largest component size and largest component fraction.
An existing completed run in the same output root is reused.
Writes take place below a sibling staging directory on a shared POSIX filesystem,
then publish by atomic rename.
The local bucket name defines object addresses for offline replay.
The command does not upload the exported files.

## Bounded EMR workflow publication

The workflow passes a completed J09 S3 directory and its pinned manifest checksum
in `--j09-manifest-sha256`.
It also passes `--input-inventory` with a concrete S3 object URI and
`--input-inventory-sha256` with the approved checksum of that exact object.
All input checksum arguments use 64 lowercase hexadecimal digits.
The inventory is a schema version 1 JSON object with fields `schemaVersion`,
`j09`, and `decisions`.
Each `j09` entry has a relative `path` and `sha256` for the J09 `_SUCCESS`,
`_run-manifest.json`, and every part file in a consumed partition.
Each `decisions` entry has a concrete `uri` and `sha256`, and the URIs must match
`--decisions` exactly.
An empty `decisions` array is valid for a run without external decision files.

The driver verifies and stages at most 8,192 files and 2 GiB of input bytes by default.
`--max-input-objects` (1 to 8,192) and `--max-input-bytes` (1 to 2,147,483,648) set
lower bounds for a run; the defaults are also the hard ceilings.
A value that is not a whole number, or lies outside its range, is a usage error.
Both options apply only to cloud publication, so a local run (no `--publish-root`)
rejects them, and both are recorded as run manifest parameters `maxInputObjects` and
`maxInputBytes` on cloud runs.
The driver sums the listed object sizes before it copies anything and refuses a run
over the byte bound without writing a byte; a check during the copy remains as a
backstop for objects that grow after listing.
The J09 manifest checksum must match both the inventory and the staged bytes.
The staged file contents come from the same stream used for SHA-256 verification.

### Vector document cap

`--max-vector-documents <n>` (a whole number of at least 1, local or cloud) bounds the
`replay/vector-jobs` lines, the S3_VECTORS embedding jobs, to exactly `min(n, total)`.
Each line is one whole SemanticDocument with no ordinal, so one line is one chunk and
one vector; a document is kept or dropped whole, never cut.
Inside each type, documents order by ascending `textHash`, then `documentId`.
The selection deals rounds across the types: round `i` takes the `i`-th document of
every type that still has one, in the priority `RESEARCHER_PROFILE`,
`COLLABORATION_PATH`, `COMMUNITY_SUMMARY`, `TOPIC_INSTITUTION_SUMMARY`,
`PAPER_ABSTRACT`, and the first `n` documents of that order are kept.
Every type is represented, a small type such as topics is kept whole, and
researcher profiles and paths take any remainder of a round before abstracts.
A strict type priority was rejected: at the integrated scale researcher profiles
alone would fill the cap and leave the path, community, topic and abstract indexes
empty, while the benchmark questions cover all of them.
The content hash leads inside a type because a path document's ID embeds its
run-scoped evidence ID, so the kept texts are the same at any partition count.
The driver receives five type counts and one selection key per type the cap cuts.
The run manifest records `maxVectorDocuments`, `vectorSelectionPolicy`
(`vector-type-round-robin-text-hash-v1`) and `vectorSelectionPriority`, so a cap
gives its own run ID.
`_counters.json` records `vector-documents-total` (before the cap),
`vector-documents-kept` and `vector-documents-kept-<type>` for each type.
The cap narrows every semantic output together: the vector lines, the `texts/` files
and the Parquet `semantic-documents` rows hold exactly the kept documents.
A dropped document has no text file and no Parquet row, so no `textS3Uri` dangles,
and native S3 publication still finds one staged text per vector line.
Its `semantic-documents` counter is then the kept count; the total is in the counters.
The export fails before publication when the vector lines, the Parquet rows and the
kept count disagree.
Without the option the export is unchanged, byte for byte outside Spark SQL Parquet
parts, and none of these parameters or counters appear.
Spark reads only the verified copies and retains compressed file extensions.
The run manifest records the original decision URIs and hashes, the inventory URI
and checksum, and the driver-observed Spark, Scala, JVM and Hadoop versions.
Use `--output-root` with a cluster-shared `hdfs:///` directory for staging and
`--publish-root` with `s3://<bucket>/pipeline-work/<workflow-run>/spark/` for output.
The publication bucket must match `--bucket`.

Executors produce the Parquet and replay files on HDFS.
The driver streams each staged file to the workflow prefix and checks its SHA-256
by reading the uploaded bytes back.
This publication path is for a bounded workflow and performs one copy at a time.
S3 publication requires the Hadoop S3A create-header and conditional-create capabilities.
Every destination object is created conditionally.
The driver reads semantic records one at a time to publish the referenced text objects.
Vector shards and referenced texts carry the raw `sha256:` byte digest.
The ordered source pointers from the manifest or semantic record use Base64 JSON in the
`sources` metadata field when it fits within the S3 2 KiB user metadata limit.
Larger arrays use `sources-sha256` and a create-only `<key>.sources.json` object in the
same bucket, capped at 1 MiB of exact UTF-8 JSON bytes.
The driver checks companion bytes and digest metadata, and verifies the primary has
exactly its expected lineage representation before sealing and on reuse.
Invalid provenance or a failed readback leaves the export without a success marker.
The resulting base URI includes `run_id=<digest>/window=<start>-<end>/`.
Every manifest and embedded artifact URI uses that physical S3 base.
The driver writes `_publication-index.ndjson` after the data and export metadata.
Each row contains only `path` and `sha256`, including rows for lineage companions.
S3 verification streams the leading embedding entries in manifest and semantic-record
order, with each required companion immediately before its primary object.
The root `_SUCCESS` marker contains `sha256:<digest>` and a newline, and is written
last, after the driver checks the uploaded publication index.
Ignore `_SUCCESS` files inside individual Spark output partitions.

Only one writer should publish to a workflow prefix at a time.
A completed run is reusable after checking the root marker, inventory, object
checksums, embedding metadata and run manifest.
Incomplete output is never accepted or overwritten, and a retry uses a fresh
workflow prefix.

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

### Components, communities and coreness

Connected components use synchronous minimum-label propagation on the simple
undirected graph.
Each active researcher starts with its own stable ID, including solo authors.
Each round sends labels across coauthor edges and retains the minimum at each vertex.
On convergence, the component ID is the minimum stable researcher ID in the component.
Member counts include singletons.
The largest component fraction uses researchers with a publication in the window
as the denominator and is zero when the window has no researchers.

The reciprocal strongest-influence method assigns mutual strongest neighbors to a
pair community and the remaining researchers to singleton communities.
Strength is the D3 influence and equal scores prefer the lower researcher ID.
The lower member ID represents a pair community.
Cross-community rows retain all contributing CoauthorEdge IDs.
This deterministic local method exposes strongest mutual ties.
It limits community size to two, including in large cohesive components.

Bridge analysis reports the distinct count of external communities reached by a
direct coauthor edge, the number of cross-community coauthors and the sum of D3
influence on those cross-community edges.
The latter is the `ResearcherMetrics.bridgeScore` and counts each cross-community
coauthor's influence once.
The same exact integer units as the pair calculation are summed before conversion
to the schema's Double.
These local measures depend on the community heuristic and can increase when that
heuristic splits a cohesive group.
They measure direct reach and intensity and do not estimate betweenness.

Exact k-core uses synchronous minimum-degree peeling on distinct undirected edges.
Each round raises the threshold to the residual minimum degree when it exceeds the
previous threshold, removes all vertices at or below it, and decrements their active
neighbors' residual degrees.
Removed vertices receive the current threshold as their coreness.
The algorithm jumps over thresholds satisfied by the entire residual graph and peels
each current threshold to exhaustion before increasing it.
An isolate has coreness zero.
Joint publication counts and D3 influence do not affect component or core membership.

### Selected shortest paths

The default one-hop evidence keeps each non-isolate's strongest coauthor edge and
deduplicates edges selected by both endpoints.
To add exact unweighted shortest paths, pass `--path-pairs` with up to 16 pairs of
existing stable researcher IDs, a comma between endpoints and a semicolon between
pairs.
For multiple pairs, keep the value quoted within the sbt command, for example
`--path-pairs \"$a,$b;$c,$d\"`.
The window must contain both distinct endpoints.
Endpoint order is canonicalized by stable ID and duplicate unordered requests fail.
Distributed breadth-first search takes the lexicographically smallest researcher ID
sequence among shortest paths from the smaller ID.
Paths preserve the order of the researcher IDs and the actual coauthor edge IDs.
A known disconnected query writes `DISCONNECTED` without hop count or evidence ID.
A found query writes `FOUND` with the hop count and v1 PathEvidence ID.
The evidence's `sourceUri` maps to one CoauthorEdge envelope for a direct path or to
ordered CoauthorEdge NDJSON for a multi-hop path.

Search defaults to 8 hops and one million visited vertices per pair.
`--path-max-hops` accepts 1 to 32 and `--path-max-visited` accepts 2 to 10 million.
The visited cap counts distinct vertices including the source and the arrival layer.
It is checked after generating each layer and does not bound the layer's transient
messages.
A connected query exceeding either cap fails the export before publication.

### Temporal comparison and semantic context

Pass both `--comparison-start-year` and `--comparison-end-year` to recompute analytics
over the second inclusive window in the same run.
Comparisons join on stable canonical researcher IDs.
Rows include both sets of metrics when the researcher appears in both windows.
An absent researcher has null metrics for that window and null deltas.
Numeric changes are comparison minus primary.
Component and community change flags compare exact member sets using overlap counts,
including changes when the representative and size stay the same.
The primary and comparison windows may overlap.

Researcher, community and path summaries use the computed graph records.
Topic summaries count selected works carrying the source's topic assignment.
Paper summaries use supplied abstract text when present.
Every document has an explicit publication window, provenance and source
pointers, with NFC-normalized UTF-8 bytes at its text URI.

## Output and replay

Every table is below `run_id=<id>/window=<start>-<end>/parquet/<table>/`.
The Parquet schema includes the envelope fields and required nested list
elements specified by [core schema v1](../core/MODULE.md#parquet-mapping).
The `collaboration-metrics` table keeps the Spark-local `CollaborationStats` v1
record, including the integer weighted degree.
`researcher-metrics` adds the core `ResearcherMetrics` v1 record with component,
community, fractional bridge score and coreness fields.
The D3 influence is in each COAUTHORED_WITH GraphEdge's properties.

The additional Spark-local Parquet records use schema version 1.
They include `windowStartYear`, `windowEndYear` and `provenance`, except the
comparison table, which carries both window pairs explicitly.

- `components` (`ComponentMember`) carries `researcherId`, `componentId` and
  `componentSize`.
- `component-sizes` (`ComponentSize`) carries `componentId` and `memberCount`.
- `bridges` (`BridgeMeasures`) carries `researcherId`, `externalCommunityCount`,
  `crossCommunityCoauthorCount` and `fractionalCrossCommunityDegree`.
- `k-core` (`ResearcherCore`) carries `researcherId` and `coreness`.
- `path-queries` (`PathQuery`) carries `researcherA`, `researcherB`, `status`,
  and the nullable fields `hopCount` and `evidenceId`.

`temporal-comparison` uses Spark-local `TemporalComparison` v1.
Each row has `researcherId`, nullable `baseline` and `comparison` structs with
ResearcherMetrics bodies, and both inclusive year pairs
(`baselineWindowStartYear`, `baselineWindowEndYear`, `comparisonWindowStartYear`,
`comparisonWindowEndYear`).
The nullable comparisons are `distinctCoauthorChange`, `averageCoauthorsChange`,
`maximumCoauthorsChange`, `componentChanged`, `componentSizeChange`,
`communityChanged`, `bridgeScoreChange` and `externalCommunityCountChange`.
The table is present when comparison years are supplied.
The other output and replay tables describe the primary window.

Every exported GraphNode carries the export manifest's `runId` in `properties.graphRunId`.
The corresponding Neptune vertex column is `graphRunId:String(single)`.
Typed records retain the provenance run in `provenance.runId`.
The CSV retains it in `runId:String(single)`.
For Topic and Institution vertices, both identify the upstream source run.

The manifest parameter `exportFormatVersion=4` identifies this artifact format.
The version enters the configuration digest and run ID for both publication paths.
An unchanged `--code-version` therefore still gives the new format its own run prefix.
Earlier sealed exports remain at their original run prefixes.

- `replay/graph/part-*` contains versioned GraphNode, GraphEdge, CoauthorEdge and
  WorkRecord envelopes for constructing the bounded Track 2 GraphBatch.
- `replay/runtime-metrics/part-*` holds version 1 ResearcherMetrics envelopes for
  the primary publication window, with `researcher-graph-analytics-v1` provenance.
  The publisher checks its row count against the researcher tables.
  Each shard has an ordinary S3 load manifest and appears in the cloud index.
  The `_counters.json` entry `runtime-metrics` records the total rows.
- `replay/neptune/` holds typed vertex and edge CSV shards.
  The NEPTUNE manifest identifies this prefix and its record count excludes
  CSV headers and auxiliary support.
  Its digest is the SHA-256 of `replay/neptune-files.ndjson`, which names and
  hashes every CSV object by ascending path.
  An offline verifier checks the index and each CSV shard before using the
  accompanying graph replay records.
- `replay/dynamodb/part-*` holds community and path evidence envelopes.
- `replay/coauthor-support/` and `replay/path-support/` hold the records linked
  by PathEvidence source URIs.
- `replay/vector-jobs/part-*` holds version 1 SemanticDocument envelopes.
  Each S3_VECTORS manifest names one UTF-8 NDJSON shard and its byte hash and
  line count.
  Each shard contains at most 1,024 rows and 8 MiB, counting its LF delimiters.
  A single row beyond the byte limit fails the export before publication.
  The document's `textS3Uri` maps to a file under `texts/`.
- `_load-manifests.ndjson` contains v1 LoadManifest envelopes.
  Each ordinary S3 manifest binds one Parquet part or one graph or metric replay shard
  to its exact file bytes.

Replace the printed S3 base URI with the printed export path to locate any
replay object.
The Neptune prefix maps to a directory, and its index URI maps to a file.

## Partition and shuffle boundaries

Spark reads the named Hadoop parts in parallel.
The configurable hash partitioner applies to duplicate reduction, link and
mention lookup, work teams, pair support, pair totals, degree, community,
path and graph endpoint joins.
Coauthor adjacency is keyed by researcher with one directed link for each end of
each undirected edge.
Component label messages and k-core decrements reduce by destination researcher.
Component size and window-overlap counts reduce by group, then join to members by
group and researcher hash shard to spread members of large components across tasks.
Community join shuffles keyed by endpoints annotate cross edges.
Bridge aggregation first reduces by researcher and external community to count
reach, then reduces by researcher to obtain totals.
Each path frontier is keyed by reached researcher.
Frontier expansion redistributes shortest path candidates by destination researcher
and removes visited vertices using a partitioned anti-join.
There are no broadcast graph or membership joins.

When accepted decisions exist, their connected components use synchronous
minimum-label propagation with a 64-round convergence limit.
For collaboration components and k-core, the default is 128 rounds each.
`--component-max-rounds` and `--core-max-rounds` accept 1 to 4096.
The component limit includes the final round that confirms labels are unchanged.
A round limit fails visibly and prevents publication if the algorithm has not
converged.
Spark configures executor-local disk-backed checkpointing every iteration for
component labels, peeling state and path frontier and visited state.
Loss of those checkpoint blocks requires retrying the export from its immutable
inputs.
Use fixed executor allocation when running with executor-local checkpoints.
The manifest binds every algorithm version, selected path pair, limit, partition count,
publication window and selected decision artifact to the run ID.
Spark persists reused canonical, topology, community and metric relations with
`MEMORY_AND_DISK` storage and releases them after export.
Graph, metric and DynamoDB replay NDJSON coalesce to at most the configured number of
partitions.
Vector jobs hash-partition and sort by document ID in Spark, then each partition
streams numbered shards through Hadoop's output committer.
The driver inspects one file descriptor per shard without collecting document rows.
Base graph, metric and evidence Parquet outputs keep their computed RDD partitions
under the run and window directory.
Each pair's complete supporting work IDs and each paper's full team must fit
in one executor record.
An accepted researcher's complete identity provenance must also fit in one
executor record.
Each selected multi-hop evidence file must fit in one executor record.
Pair expansion is quadratic in a publication's distinct canonical team size.
The driver reads run and partition metadata, scalar convergence and count results,
bounded decision and part-file descriptors, and the requested shortest path results.
No graph or all-pairs data is collected.
The file hash and Parquet footer checks run on executors.
The producer rejects mismatched team and pair counts, nonconverged graph analytics,
invalid core and bridge values, and unequal researcher table coverage counts.
`_counters.json` preserves table counts, singleton and largest component counts,
iteration counts, selected path statuses and the successful run's integrity count.
Supply `--event-log-dir` to record Spark stages and shuffle metrics locally.
