# Phase 6 report

The [final review](review-02-report.md) passed all eight Phase 6 gate checks for the
supported local scope through `8161d04`. Human ratification remains pending.
See the [Phase 6 gate packet](gate-packet.md) and [Phase 4 and 5 gate][prior-gate].

## Committed work

- `cf74a6d`, P06-T1, forks local Spark tests and runs with a 768 MiB heap cap in
  shared `build.sbt`. [Build report][build].
- `33b7394`, P06-T2, implements the real Spark graph export and versioned artifacts.
  [Producer report][producer].
- `e2965ee`, P06-T3, verifies the v3 fixture through the Track 2 GraphBatch,
  DynamoStore and EmbeddingBatch using offline ports. [Replay proof][replay].
- `890653a`, P06-T5, completes distributed metrics, components, communities,
  bridge measures, bounded paths, k-core and temporal comparisons.
  [Export contract][export] and [validation][validation].
- `8161d04`, P06-T6, independently verifies the known graph and four-source replay.
  [Test report][tests] and [fixture reproduction][known-graph].

P08-B9 is closed for local producer-to-consumer compatibility.
The v3 replay used actual bounded J09 provenance and verified 29 manifests,
23 Parquet parts and 1,317 Neptune CSV rows.
This compatibility proof required no core or storage adapter change.
See the [producer report][producer] and [final T3 replay][replay].

## Local analytics evidence

The four-source P06-T5 sample used the inclusive primary window 1989-2026 and
comparison window 1989-2009.
Its normal Hadoop J09 input contains zero accepted identity decisions.
Within the primary window it emitted 186 researchers in 47 components and
139 communities with 343 coauthor pairs.
The largest component contains 8 researchers. [Sample validation][validation].

The independent P06-T6 known graph used inclusive windows 2000-2002 and 2001-2003.
It verified component sizes 4, 2 and 1, five pairs, exact D3 influence, tied
maximum-team works, a two-hop path, a disconnected query, bridges and coreness.
The unchanged native DBLP accepted-decision fixture passed after repair.
The review verified 15 traceable stable identity lineage pointers.
A separate accepted-decision fixture with ScholarChain source provenance passed.
See the [independent tests][tests] and [review](review-02-report.md).

The locked `sbt -Dsbt.task.cpus=1 check` passed 1,178 tests, with 3 ignored and
zero failures. The count applies to the Track 1 worktree, which included the
uncommitted Phase 5 entity candidate. [Spark owner report][owner].

## Remaining scope

P06-B2 parks live EMR pending compatible runtime evidence, infrastructure and C13
approval. See the [runtime risk record][runtime] and [human decisions][decisions].
P04-B11 remains unresolved, and P05-B7 remains parked after five repairs.
See the [Phase 4 report][phase4] and [Phase 5 finding][phase5-finding].
The Phase 5 candidate source and tests remain uncommitted and unaccepted.

P06-B1 parks the separate P06-M6A documentation review. Its reviewer reported:

> P06-M6A remains BLOCKED-ON after the guard-ownership denial.

The exact blocked command and underlying stderr remain unavailable.
Its records and report remain separate worktree drafts.
[Deferred finding](deferred.md) records P06-D1.

[build]: ../inbox/20261123T163422Z-build-engineer-P06-T1.md
[producer]: ../inbox/20261123T172437Z-spark-engineer-P06-T2.md
[replay]: ../inbox/20261123T172210Z-test-engineer-P06-T3-addendum.md
[owner]: ../inbox/20261123T174913Z-spark-engineer-P06-T5.md
[validation]: ../inbox/20261123T174913Z-spark-engineer-P06-T5-validation.md
[tests]: ../inbox/20261123T174910Z-test-engineer-P06-T6.md
[known-graph]: ../../../tests/end-to-end/spark-known-graph.md
[export]: ../../../modules/spark/EXPORT.md
[prior-gate]: ../phase-05/gate-packet-codex-current.md
[phase4]: ../phase-04/phase-report-codex.md
[phase5-finding]: ../phase-05/run-log-codex-p05-b7.md
[runtime]: ../phase-02/step-08-spark-engineer-report.md
[decisions]: ../human-decisions-2026-11-23.md
