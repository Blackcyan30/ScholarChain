# Phase 9 work order: runtime collaboration analysis

Run Phase 9 on Codex in `ScholarChain-t2` on `track-2` after the Phase 7/8 checkpoint.
Follow the [November 23 decisions](../human-decisions-2026-11-23.md).
The [assignment](../../spec/assignment.md), lines 1484-1574, defines the scope.
Also read the runtime workflow (2350-2387), example (2580-2628) and relevant tests
(3088-3110).
Phase 9 covers the 2.0-point runtime rubric category.

## Work groups

1. P09-T1, rag-engineer: typed planning, identity resolution, metrics and communities.
   Implement lines 1501-1516, 1523-1525 and 1564.
   Prove the allowlist and identity-abstention gates at 1568-1569.
   Use core QueryPlan and typed read ports over existing records; preserve exact run,
   policy, window, source and confidence data and deterministic ranking ties.
2. P09-T2, rag-engineer: bounded paths, semantic retrieval and evidence assembly.
   Implement lines 1518-1521 and 1527-1534.
   Prove safe query construction and path citations at 1568 and 1570.
   Use fixed Neptune templates, bind typed values and preserve support for every hop.
   Reuse Phase 8 semantic retrieval and keep its provenance and context scope.
3. P09-T3, rag-engineer: synthesis, verification, workflow and audit.
   Implement lines 1536-1558 and prove gates at 1570-1572.
   Use versioned, bounded structured model I/O and an authoritative claim verifier.
   Persist the observable derivation and only render supported claims as facts.
4. P09-T4, test-engineer: bounded benchmark queries and cross-stage controls.
   Implement the benchmark at 1560-1561 and test the control gates at 1568-1573.
   Use documented public APIs, test fixtures and separately report deterministic graph
   and semantic retrieval outcomes, including insufficient evidence.

Use additions in `modules/rag`, `prompts` and their owned tests.
Use the existing storage APIs where possible and keep Track 1's compatibility scope
untouched.
If a shared change is required, route it as a small additive change and list it in
Track 2 status.
Exercise registered stage inputs and outputs on bounded local fixtures and use existing
production clients behind typed ports for the eventual cloud composition.
Live AWS steps require separate explicit approval.
The synthesis path needs a real model adapter for later deployment and controlled test
inputs for offline verification.

Each owner starts with a failing gate test and reports its result before the green run.
Run the focused tests and one sourced `sbt -Dsbt.task.cpus=1 check` under the shared
lock at the end of the work order.
Each fresh reviewer maps the named lines to PASS or FAIL and probes edge cases.
Apply the fix-now criteria, record the others for Phase 11, and commit approved work
on `track-2` only.
Finish with review APPROVE at 1574 and a phase report covering 1561.
Continue to Phase 10 and record one combined human gate after Phase 10.
