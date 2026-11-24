# Phase 6 work order

The 2026-11-23 Track 1 restart orders a real local Spark export fixture first.
Track 1 owns P08-B9, including any required producer, core, or loader repair.
The [joint Phase 4 and 5 gate](../phase-05/gate-packet-codex.md) remains available
while Phase 6 proceeds under C18.
Use [C1-C20](../human-decisions-2026-11-23.md) and the final C2 in
[Track 1 status](../../../STATUS.md#track-1).

Read the Phase 6 work order and gate in the [assignment](../../spec/assignment.md)
and [Detailed Spark requirements](../../spec/assignment.md#detailed-spark-requirements).
Use the version 1 export contracts in the [core module](../../../modules/core/MODULE.md)
and the [consumer evidence](../phase-08/gate-packet.md#cross-track-decision).
Use Hadoop's typed output at the stage boundary and the supported match-decision wire
format when decisions are available.
Keep unresolved mentions distinct and retain source and run provenance.

## Group 6A - Local Spark export and consumer proof

- **P06-T1, build-engineer.** Enable the first Spark module test JVM on the pinned
  local Spark and JDK stack.
  Keep existing project boundaries and package scopes.
  Use a small fork per local Spark test workload if Java module access requires it.
  Run the focused compile and report the exact test configuration and limits.
  List any change to a shared build file in Track 1 status.
- **P06-T2, spark-engineer.** Start with failing tests for four components: typed
  Hadoop input and canonical authorship; temporal pair and collaboration aggregation;
  initial evidence, community, and semantic records; schema-v1 Parquet and manifests.
  Exercise the real Spark job on a tiny, reproducible Hadoop export using the current
  bounded driver. A known-graph fixture can supplement its checks.
  Validate stable IDs, matching endpoints, supporting works, time windows, source and
  run provenance, physical Parquet schema, and manifest counts and hashes.
  Produce the loader artifacts required by the existing consumers, including
  schema-versioned semantic NDJSON for the S3 Vectors load manifest.
  Local artifact URIs must map to actual fixture bytes for inspection.
  Record the fixture command, paths, and results. Keep generated output out of Git.
- **P06-T3, test-engineer.** Independently run the applicable Track 2 consumer checks
  on the Spark-produced fixture, using the public APIs or existing tests.
  Check IDs, types, links, provenance, counts, and artifact hashes.
  Exercise actual applicable loader entry points with local ports or fakes.
  Record the fixture path and replay command so a static golden fixture cannot be
  mistaken for producer evidence.
- **P06-T4, code-reviewer.** Verify contract compatibility and the first Phase 6
  gate lines from the actual output. Route a verified mismatch to its owner on
  Track 1. Spark adapts to the core contract by default.
  If core or the loader is wrong, route a minimal change with tests to domain or
  storage and record it as a shared change. Close P08-B9 when the replay passes.

For D3, preserve exact distinct joint publication counts for every researcher pair.
Weighted degree uses those joint counts as specified in What must be measured.
Keep a separate, documented per-paper weight of `1 / (n - 1)` for community and
bridge analysis. Define `n` and its treatment after canonicalization.
Cover duplicate support, self-pairs and one-, two-, and larger-author works.
Verify integer counts, fractional weights and explicit inclusive windows by hand.

## Group 6B - Complete distributed analytics

- **P06-T5, spark-engineer.** Complete components, bounded shortest paths,
  communities, bridge analysis, and k-core or equivalent through scoped delivery.
  Finish required researcher and team-size metrics, including all tied works behind
  the maximum, temporal comparisons, and source-backed semantic context.
  Use distributed work and bounded result collection.
  Document partition and shuffle boundaries, checkpointing, graph invariants and
  counters, community parameters, and bridge limitations.
  The hand-checkable graph must cover weighted and distinct degree, team-size maxima,
  components, paths, communities, bridges, and k-core or equivalent.
- **P06-T6, test-engineer.** Verify the hand-checkable graph and chained local sample
  through public entry points and contracts. Record raw outputs and reproducible
  commands. Keep optional path-length or diameter estimates below required metrics
  in priority, as allowed by Phase 6.
- **P06-T7, code-reviewer.** Give PASS or FAIL on each exact Phase 6 gate line.
  Assess real distributed transforms, driver collection, known-graph results,
  explicit windows, documented shuffle behavior, and reproducible evidence.

The Phase 6 gate requires these checks.

- Spark performs real distributed transformations and graph analytics.
- No complete graph is collected to the driver.
- Distinct coauthor counts and pair weights pass small known-graph tests.
- Connected components, community assignment behavior, path queries, and k-core or
  equivalent tests are demonstrated on hand-checkable fixtures.
- Every bridge measure is defined and its limitations are stated.
- Time windows are explicit in outputs.
- Partition and shuffle behavior are documented.
- Code review returns APPROVE.

## Checks and closeout

Use the pinned local Spark/Scala runtime for the offline milestone.
The stock EMR Spark ABI mismatch is a separate live runtime decision.
An EMR action needs the human's C13 approval and compatible runtime evidence.
The group starts from samples and makes no AWS calls.
The C20 aggregate lock is `/tmp/scholarchain-sbt.lock`.
Run focused tests first and coordinate one locked `sbt -Dsbt.task.cpus=1 check`
after both source and build changes stabilize.
The phase records the local fixture, compatibility verdict, outstanding live work,
review decisions, scoped commits, and any remaining gate decisions.
