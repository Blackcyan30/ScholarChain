# Phase 9 report: runtime collaboration analysis

The local work closed with scoped approval for retrieval and evidence (P09-T2),
synthesis, verification and audit (P09-T3), and the fixture benchmark (P09-T4).
The final pre-Phase 10 check exited zero with 1,180 passing tests and six skips.
[Final check receipt](final-check.md).

P09-T1 still has one correctness finding after the five-repair cap.
The exact mixed-scope request, failure at assignment line 1504 and optional extra
repair are recorded under [P09-B2](run-log.md#p09-b2).
Overall APPROVE at line 1574 is withheld, and dependent commits are held.
The Phase 9 runtime and benchmark drafts are uncommitted.
The local phase close precedes the combined Phase 9/10 human gate.
[Work order](prompt.md), [Phase 10 kickoff](../phase-10/run-log.md).

## Runtime controls and review

- The typed plan selects from an enum allowlist and resolves all required seeds.
  The operations cover identity resolution, researcher and bridge rankings, maximum
  team size, direct coauthors, shortest paths, components, community and temporal
  comparisons, topic and institution filters, and semantic explanation.
  An ambiguous or incomplete identity produces abstention before graph retrieval.
  [Allowlist][operations], [RAG contracts][rag], [benchmark][t4].
- Neptune uses fixed direct and bounded path patterns with typed identity and scope
  parameters and validated integer bounds for depth, result count and timeout.
  Each retained hop carries edge data and citations to its supporting works.
  P09-T2 scoped APPROVE covers 29 passing focused tests.
  [Path templates][templates], [retrieval evidence](retrieval-evidence.md).
- `answer-synthesis-v1` and `answer-claims-v1` define bounded structured model I/O.
  Verification checks evidence against the deterministic facts or descriptive source.
  Unsupported, altered or insufficient evidence leads to removal or abstention as
  applicable, and the workflow can report a partial ranking or comparison.
  A singular superlative checks the stored tied leaders within the read bound.
  Omitted tied leaders or unknown bridge or coreness coverage can make it partial.
  The audit persists plan, run and model versions, citations, observable stages,
  verification, latency and an answer hash.
  P09-T3 scoped APPROVE covers 24 passing focused tests and gates 1570-1572.
  [Prompt][prompt], [schema][schema], [workflow][workflow], [review record](run-log.md).

## Independent benchmark

P09-T4 scoped APPROVE covers eight final fixture cases and gates 1568-1573.
The orchestrator supplied the scoped verdict after the excerpt assertion repair.
[Original benchmark][t4], [repair and rerun][t4-addendum], [final check](final-check.md).

- **Deterministic graph.** Verified exact distinct coauthor counts `3, 1, 1, 1, 0`,
  ordered C-B-A with two hop and three work citations, no path for A-E within the
  selected bound, and abstentions for ambiguous identity and an empty cohort.
  [Benchmark][t4].
- **Vector retrieval.** `paper-abstract-v1` retrieved two relevant results out of
  three and covered both labeled relevant results, with fixture distances of 0.25,
  0.50 and 0.75, exact source pointers and stale-model exclusion.
  [Benchmark][t4].
- **Fusion and audit.** A disallowed model field caused a bounded retry, an altered
  count was conflicting, and a vector-only edge was unsupported.
  The audit recorded the two verified claims and partial result with readback.
  Re-review confirmed the rendered excerpt was a single fixed 83-code-point source
  literal and that every rendered claim carried its own citations.
  [Benchmark][t4], [repair and rerun][t4-addendum], [suite][suite].

The benchmark used bounded fixtures and a scripted model.
Live Neptune, vector and Bedrock verification and the real Phase 6 producer artifact
remain open, and Phase 10 owns prompt and schema packaging.
[Track status][status], [RAG contracts][rag],
[Phase 10 work order](../phase-10/prompt.md).

## Agent reports in timestamp order

C9 preserves the original reports at their inbox paths.
Each status below is the agent report status for its recorded snapshot.

1. P09-T1 rag-engineer, BLOCKED-ON. [Initial report][t1-denial].
2. P09-T2 rag-engineer, BLOCKED-ON. [Initial report][t2-initial].
3. P09-M2-C2 documentation-engineer, COMPLETE. [Model update][m2].
4. P09-M2-C2 documentation-engineer, BLOCKED-ON. [Addendum][m2-addendum].
5. P09-M3 documentation-engineer, COMPLETE. [Routing record][m3].
6. P09-M4 documentation-engineer, COMPLETE. [Checkpoint][m4].
7. P09-M4 documentation-engineer, COMPLETE. [Correction][m4-addendum].
8. P09-T3 rag-engineer, COMPLETE. [Initial implementation][t3].
9. P09-T1 rag-engineer, COMPLETE. [Typed rerun][t1-rerun].
10. P09-T2 rag-engineer, COMPLETE. [Unicode repair][t2-final].
11. P09-M5 documentation-engineer, COMPLETE. [Retrieval checkpoint][m5].
12. P09-T4 test-engineer, COMPLETE. [Benchmark][t4].
13. P09-T4 test-engineer, COMPLETE. [Assertion repair][t4-addendum].
14. P09-M6 documentation-engineer, COMPLETE. [Planner and workflow checkpoint][m6].
15. P09-M7 documentation-engineer, COMPLETE. [Phase close and kickoff][m7].

Review summaries and earlier checkpoints are in the [run log](run-log.md) and
[retrieval evidence](retrieval-evidence.md).
[Routing history](routing-history-2026-11-23.md), [versions](versions.md),
[status history](status-history.md).

[operations]: ../../../modules/core/src/main/scala/scholarchain/core/model/Enums.scala
[rag]: ../../../modules/rag/MODULE.md#phase-9-runtime-contracts
[status]: ../../../STATUS.md#track-2
[prompt]: ../../../prompts/runtime/answer-synthesis-v1.txt
[schema]: ../../../prompts/schemas/answer-claims-v1.json
[templates]:
  ../../../modules/rag/src/main/scala/scholarchain/rag/runtime/NeptunePathReader.scala
[workflow]:
  ../../../modules/rag/src/main/scala/scholarchain/rag/runtime/QueryWorkflow.scala
[suite]:
  ../../../tests/contracts/scholarchain/contracts/RuntimeBenchmarkContractSuite.scala
[t1-denial]: ../inbox/20261123T131800Z-rag-engineer-P09-T1.md
[t2-initial]: ../inbox/20261123T133408Z-rag-engineer-P09-T2.md
[m2]: ../inbox/20261123T133734Z-documentation-engineer-P09-M2-C2.md
[m2-addendum]: ../inbox/20261123T133807Z-documentation-engineer-P09-M2-C2-addendum.md
[m3]: ../inbox/20261123T135435Z-documentation-engineer-P09-M3.md
[m4]: ../inbox/20261123T140054Z-documentation-engineer-P09-M4.md
[m4-addendum]: ../inbox/20261123T140152Z-documentation-engineer-P09-M4-addendum.md
[t3]: ../inbox/20261123T141306Z-rag-engineer-P09-T3.md
[t1-rerun]: ../inbox/20261123T141410Z-rag-engineer-P09-T1.md
[t2-final]: ../inbox/20261123T141842Z-rag-engineer-P09-T2.md
[m5]: ../inbox/20261123T142720Z-documentation-engineer-P09-M5.md
[t4]: ../inbox/20261123T144855Z-test-engineer-P09-T4.md
[t4-addendum]: ../inbox/20261123T150418Z-test-engineer-P09-T4-addendum.md
[m6]: ../inbox/20261123T150605Z-documentation-engineer-P09-M6.md
[m7]: ../inbox/20261123T151227Z-documentation-engineer-P09-M7.md
