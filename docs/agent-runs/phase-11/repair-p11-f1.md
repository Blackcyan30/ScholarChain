# Phase 11 first repair checkpoint

P11-T1 landed at `d1ba512` after 1,409 passes and three ignores.
The recorded matrix covers 21 categories and 16 required inventory items.
It marks partial coverage and gaps. [Test report][tests], [coverage matrix][coverage].

The full P11-R1 source review returned REQUEST_CHANGES.
The hook-denied optional package probe remains parked.
The subsequent static review used the existing package evidence.

## P11-F1 embedding lineage

The earlier export path omitted the object metadata required by the storage reader.
A 36-work profile and 38-run shard exceeded the S3 inline metadata allowance.
An extra index field also violated the exact v1 row contract. [Spark report][spark-r0].

- Storage companion reads landed at `02ee268`.
  The reader keeps ordered inline lineage or validates the digest-bound same-key
  companion, with a 1 MiB bound.
  The Unicode follow-up rejected malformed `\u004G` in both formats and passed 17/17
  focused tests. [Storage report][storage], [Unicode follow-up][storage-followup].
- Spark companion publication landed at `0042e32`.
  Local fixtures preserved all 36 work IDs in each profile and all 38 run IDs in
  the shard. The v1 index keeps exactly `path` and `sha256` per row.
  Fresh scoped C22 approved the producer and confirmed its contract with the reader.
  [Spark repair][spark-r1].
- The worktree queue on Spark 4.1.3 passed 25 Spark tests, assembly, and the full check
  with 1,424 passes and three ignores. [Pinned worktree verification][pin].
  The C22 verdict uses local fixtures and static reads.
  EMR and S3 behavior remain unverified.

## Open findings and follow-up

- P11-F2 comes next. Spark and RAG own separate graph membership scopes.
  The source review found that topic and institution vertices retain upstream run IDs
  while the Neptune browser filters by the selected export run.
- The storage follow-up's first aggregate passed 1,420, ignored three, and failed one.
  `QueryRoutesSuite.scala:165` failed while waiting for the commit latch at line 788.
  The retry passed 1,421 with three ignored and `QueryRoutesSuite` passed 24/24.
  The later 1,424-pass aggregate also passed that suite.
  Service and test follow-up remain open. [Rerun][storage-followup].
- The full review also left production query, graph, and worker bindings open.
  Neptune load sealing, enriched Spark release wiring, live embedding ingestion,
  graded elasticity evidence, and safe cleanup remain open.
  The next phase record should carry the remaining findings and the priced AWS plan.

[tests]: ../inbox/20261124T131600Z-test-engineer-P11-T1.md
[coverage]: ../inbox/20261124T131600Z-test-engineer-P11-T1-coverage.md
[spark-r0]: ../inbox/20261124T134015Z-spark-engineer-P11-F1.md
[storage]: ../inbox/20261124T135602Z-storage-engineer-P11-F1-R1a.md
[storage-followup]: ../inbox/20261124T140930Z-storage-engineer-P11-F1-R1a-addendum.md
[spark-r1]: ../inbox/20261124T142452Z-spark-engineer-P11-F1-R1b.md
[pin]: ../phase-06/spark-4.1.3-pin.md
