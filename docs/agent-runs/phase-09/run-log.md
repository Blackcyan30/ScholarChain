# Phase 9 planner and workflow milestone, 2026-11-23

P09-M6 records the current local group under the [Phase 9 work order](prompt.md).
The orchestrator supplied the scoped review decisions below.
The original agent reports and earlier phase records remain in place under C9.
[November 23 decisions](../human-decisions-2026-11-23.md).

## P09-B1 closed

The initial P09-T1 [report][t1-denial] records the untyped-spawn denial.
The human issued this override, previously quoted in Track 2 status.

```text
P09-B1 is not an access problem: the denial says "default may not write", the old
  untyped-spawn block from before C2 final. Unpark it and rerun P09-T1 with agent_type
  rag-engineer; no human action is needed.
```

The [typed rag-engineer rerun][t1-typed] fulfilled the override.
Model-floor commit `3888f54` entered `track-2` in merge `4807b86`.
[Routing history](routing-history-2026-11-23.md).

## P09-B2

P09-T1 remains `REQUEST_CHANGES` after five repairs.
The original mixed natural rankings finding closed in both clause orders.
It covered a natural EPFL bridge ranking and a separate global distinct-coauthor ranking.
The focused planner XML recorded 45 tests with zero failures, errors or skips.
[Test XML directory][test-xml], [natural-ranking cases][planner-tests].

The final review reproduced a mixed natural and structured request.

```scala
question = "Show the strongest bridges at EPFL"
analysis = QueryAnalysis(rankingMetric = Some(DistinctCoauthorCount))
constraints = QueryConstraints()
```

At [QueryPlanner.scala:116][scope-source], any natural ranking bypasses the structured
ranking scope in the comparison.
As a result, the plan narrows the structured global breadth ranking to EPFL.
Assignment line 1504 failed in review.
The exact assignment example and gate 1568 passed.
[Assignment][spec], [exact example regression][planner-tests].

P09-B2 is parked with rag-engineer under C4 because the five-round cap was reached.
The orchestrator requested one narrow exception from the human and awaits approval.
After approval, repair the mixed natural and structured scope comparison and obtain
a fresh review against the failing reproduction and previously passing cases.
Hold the P09-T1 and dependent Phase 9 commits until planner acceptance.
Continue independent local work while the decision is pending.

## Retrieval, workflow and benchmark

P09-T2 retained its earlier scoped `APPROVE` and 29 passing focused tests.
[Retrieval evidence](retrieval-evidence.md).

P09-T3 received `APPROVE` in its fourth independent re-review.
The review closed the stored bridge tie and optional coverage findings.
Assignment gates 1570 through 1572 passed in the P09-T3 scope.
The grounded answer XML recorded 24 tests with zero failures, errors or skips.
[Initial owner report][t3-report], [test XML directory][test-xml].

The earlier P09-T4 local benchmark passed all eight fixture cases.
The test-engineer is tightening the exact descriptive excerpt assertion.
The updated assertion was awaiting re-review at this checkpoint.
[Benchmark report][t4-report], [benchmark suite][benchmark-suite].

## Shared check snapshot

The orchestrator ran `sbt -Dsbt.task.cpus=1 check` with the C12/C20 shared lock.
The run exited 0 at 09:00:15 CST, before the latest P09-T4 assertion edits.
It logged 1,180 passed and six ignored across 10 project test runs, with 98 RAG passes.
The local raw log is `/tmp/scholarchain-phase09-check.Qr00IG`.
The completion marker records 10 passing project test runs.
These are the summary lines from that log.

```text
[info] Passed: Total 125, Failed 0, Errors 0, Passed 125
[info] Passed: Total 73, Failed 0, Errors 0, Passed 73, Ignored 1
[info] Passed: Total 34, Failed 0, Errors 0, Passed 34, Ignored 1
[info] Passed: Total 98, Failed 0, Errors 0, Passed 98
[info] Passed: Total 757, Failed 0, Errors 0, Passed 757, Ignored 2
[info] Passed: Total 14, Failed 0, Errors 0, Passed 14
[info] Passed: Total 79, Failed 0, Errors 0, Passed 79, Ignored 2
[success] Total time: 23 s, completed Nov 23, 2026, 9:00:15 AM
```

Phase 9 remains open and its source and test drafts are uncommitted.
Continue the independent benchmark check and review, then run the applicable shared
check under the lock after the final source or test changes.
The [Track 2 status](../../../STATUS.md#track-2) carries the combined gate direction.

[t1-denial]: ../inbox/20261123T131800Z-rag-engineer-P09-T1.md
[t1-typed]: ../inbox/20261123T141410Z-rag-engineer-P09-T1.md
[t3-report]: ../inbox/20261123T141306Z-rag-engineer-P09-T3.md
[t4-report]: ../inbox/20261123T144855Z-test-engineer-P09-T4.md
[spec]: ../../spec/assignment.md#L1504
[scope-source]:
  ../../../modules/rag/src/main/scala/scholarchain/rag/runtime/QueryPlanner.scala#L116
[planner-tests]:
  ../../../tests/module-unit/rag/scholarchain/rag/runtime/PlanningSuite.scala
[benchmark-suite]:
  ../../../tests/contracts/scholarchain/contracts/RuntimeBenchmarkContractSuite.scala
[test-xml]: ../../../modules/rag/target/test-reports/
