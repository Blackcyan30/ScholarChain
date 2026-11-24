# Phase 9 retrieval and evidence checkpoint

## P09-T2 scoped review

The first focused run passed 17 tests, and the shared full check was then blocked by
the P09-T1 failures and write denial.
[P09-T2 initial report](../inbox/20261123T133408Z-rag-engineer-P09-T2.md).
The human then unparked P09-B1 and authorized a typed `rag-engineer` rerun for P09-T1.
[Track 2 decision](../../../STATUS.md#track-2).

The human approved the Unicode repair with this work order.

```text
Approved: a fresh agent_type rag-engineer on its agent file's model (Sol high) does
  this repair, told to take a different approach, with the reviewer's blank-excerpt
  reproduction as its first failing test.
```

The repair rounds established these local retrieval and evidence behaviors.

- Semantic items retain source document provenance, with query observations recorded
  separately.
- Path IDs remain stable across result pages.
- Authoritative work support is exact at the 100/101 boundary, retaining the first
  100 canonical work IDs while preserving the exact edge counts.
- A deduplicated semantic chunk can retain its per-selection vector observations.
- A clipped semantic excerpt must contain meaningful text before it can take a slot.

The fifth-round test failed on U+034F before the fix.
The final focused rerun passed 29 of 29 tests across the retrieval and semantic suites,
with 20 retrieval tests and nine semantic tests.
[P09-T2 repair report](../inbox/20261123T141842Z-rag-engineer-P09-T2.md).

The orchestrator supplied these fifth-round reviewer validation results.

> APPROVE for the scoped code review.
> Prior finding CLOSED.
> U+034F, U+FE0F and U+E0100 are excluded before evidence assembly at cap 1.
> Independent validation matched all 4,174 Unicode 17.0.0 code points and 43 fixture
> endpoints.
> Seven probes passed, including mixed blanks and controls, foreign text and
> supplementary characters.
> Retained excerpts preserve text and scores.
> Scoped 1527–1534 PASS.
> Scoped 1570 PASS because the path and hop citations still resolve under the one-slot
> evidence budget.

## Shared check and next work

The previous combined full check exited 0 at 08:13:52 CST on November 23, 2026.
It covered 10 project test runs, including 56 RAG tests on that snapshot.
[Combined check receipt summary](../inbox/20261123T141410Z-rag-engineer-P09-T1.md).
The referenced local log is `/tmp/scholarchain-phase09-check.srzUbE`.
A fresh full check under the C12/C20 lock remains pending after later source changes.
[Shared check rules](../human-decisions-2026-11-23.md).

P09-T1 and P09-T3 repairs and re-reviews remain open.
[P09-T1 rerun](../inbox/20261123T141410Z-rag-engineer-P09-T1.md),
[P09-T3 initial report](../inbox/20261123T141306Z-rag-engineer-P09-T3.md).
P09-T4 uses the [RAG public API](../../../modules/rag/MODULE.md#phase-9-runtime-contracts)
for the independent benchmark and cross-stage controls.

## Validation limits

The scoped approval used local fixtures.
Live Neptune, vector and Bedrock verification and the real Phase 6 producer artifact
remain outstanding.
Semantic passages provide descriptive context with source citations.
Exact graph claims require deterministic evidence.
Phase 10 must package the canonical synthesis prompt and claim schema for deployment.
[Phase 9 work order](prompt.md),
[Phase 8 gate decision](../phase-08/gate-decision-2026-11-23.md).
