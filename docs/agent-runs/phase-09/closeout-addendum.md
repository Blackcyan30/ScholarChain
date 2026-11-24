# Phase 9 closeout addendum

P09-M8 records the completed local Phase 9 scope on `track-2`.
It supersedes the planner hold and uncommitted-source status in the
[earlier phase report](phase-report.md) and [run log](run-log.md).
The earlier benchmark and retrieval evidence remain applicable to their scopes.
The Phase 9 source commits await the human merge to `main`.
[Session handoff][handoff], [Phase 9 work order](prompt.md).

## Reviewed local commits

| Task | Track 2 commit | Evidence |
| --- | --- | --- |
| P09-T1 planner and P09-B2 repair | `5dd2d1d` | [Review][review], [repair][repair] |
| P09-T2 bounded retrieval and evidence | `d547bd3` | [Retrieval][retrieval] |
| P09-T3 synthesis, verification and audit | `ddc269f` | [Workflow review][workflow] |
| P09-T4 independent fixture benchmark | `9e4f5f7` | [Benchmark][benchmark] |

The commit sequence was verified in the local Git history.
`main` was at `ea70a7d`, where the human added the Phase 7 and 8 local gate records.
Those records accept `14dd5e152b1a4dd5fc8656b0397a69b5fdb38a3b`.
The human previously ratified C21 on `main` at `8b06f54`.
[Local Phase 7/8 decision][phase78], [C21 record][decisions].

```sh
git show ea70a7d:docs/agent-runs/phase-07/human-gate.md
git show ea70a7d:docs/agent-runs/phase-08/human-gate.md
```

## P09-B2

The human authorized one narrowly scoped attempt after five prior repairs.
The exact review case paired an EPFL bridge ranking with a typed global
distinct-coauthor ranking.
The previous planner applied the EPFL scope to both.
The repaired planner includes the typed ranking in the shared scope comparison.
It returns `Unsupported` when the two scopes differ and accepts equivalent scopes.
[Human approval][approval], [reproduction][repro], [committed planner][planner].

The planner reproduction failed before the fix with 45 passes and one failure.
After the fix, the recorded check had 49 planner passes and eight public benchmark
passes, with zero failures in both suites.
Fresh review approved the scoped repair.
The owner report's pending full-check note describes the earlier repair snapshot.
[Owner test report][repair], [fresh review][review].

The November 23 C20 worktree snapshot recorded 10 passing projects at 20:32:09 CST.
Its 58 JUnit suites reported 1,253 passes and six skips, with zero failures and errors.
The snapshot included the uncommitted P10-T7 evidence and explain startup draft.
The [earlier 1,180-pass receipt](final-check.md) precedes this planner repair.
[Historical receipt and clean checkout replay][check].

## Remaining prerequisites

- The public benchmark exercised eight bounded fixture cases with a scripted model.
  The final graded benchmark question set and integrated evaluation remain open.
  The assignment lists at least 30 questions under recommended minimums.
  A smaller final scale needs instructor approval and a written explanation.
  [Fixture evidence][benchmark], [assignment scope][benchmark-scope].
- Track 1 verified local producer-to-consumer compatibility under P08-B9.
  The Phase 6 v3 replay used bounded Spark output and offline consumers.
  The live S3 handoff proof remains open with Track 1.
  Read the replay report from its pinned commit on `main` using the commands below.
  [Ownership and decision][phase78].

```sh
phase6_commit=2bdbd9ab3984fa8229d7f651fc4d980f6d08495d
git show "${phase6_commit}:docs/agent-runs/phase-06/phase-report.md"
```

## Live runtime prerequisites

- Live Neptune needs the sealed graph export and typed path support under P07-B5.
  The offline submission ledger exists and verified graph activation remains open.
  Live Bedrock and S3 Vectors checks also remain open.
  Each live action needs its own approved C13 scope and cost bound.
  [Ledger prerequisites][ledger], [Phase 7/8 decision][phase78], [C13][decisions].

## Phase 10 handoff

- P10-B1 is resolved by the human's accepted trace ID scope.
  Application-generated errors that reach the dispatcher include request and trace IDs.
  The pinned JDK rejects duplicate or conflicting framing before creating an
  `HttpExchange` and can return a native HTTP 400 without application trace IDs.
  [Approval][approval], [HTTP boundary][http].
- P10-T7 evidence and explain startup is in repair following fresh review.
  The service owner is addressing safe SDK logging, typed timeout and retry behavior,
  and a dependency circuit breaker.
  The earlier startup suite and assembly are historical checks of that draft.
  The packaged DynamoDB loopback proof remains parked for the human under C9.
  The owner report records the exact denial and confirms the probe never ran.
  [Startup draft report][startup], [C9][decisions].
- P10-T8 is test-first work on the scoped Neptune node reader under C20.
  It covers the approved tenant and graph run, bound parameters, timeout, and
  rejection of out-of-scope rows.
  Production query and worker composition stays open.
  [Session handoff][handoff], [Phase 10 local report][phase10], [C20][decisions].
- P10-T4 already packaged the canonical prompt and schemas into the RAG thin jar.
  [Classpath verification][packaging].

The [prior session handoff][handoff] and [offline Phase 12 report][phase12] retain
the earlier worktree and gate context.

[approval]: ../inbox/20261124T021905Z-documentation-engineer-P09-P10-gate-approvals.md
[benchmark]: phase-report.md#independent-benchmark
[benchmark-scope]: ../../spec/assignment.md#required-dataset-scope
[check]: p09-b2-check-receipt.md
[decisions]: ../human-decisions-2026-11-23.md
[handoff]: ../inbox/20261124T023906Z-documentation-engineer-track2-session-handoff.md
[http]: ../phase-10/http-foundation.md#p10-b1
[ledger]: ../phase-07/follow-up-p07-b5-2026-11-23.md
[packaging]: ../phase-10/query-jobs-and-assets.md#p10-t4-prompt-asset-packaging
[phase78]: ../phase-08/gate-decision-2026-11-23.md
[phase10]: ../phase-10/phase-report.md
[phase12]: ../phase-12/phase-report.md
[planner]:
  ../../../modules/rag/src/main/scala/scholarchain/rag/runtime/QueryPlanner.scala
[repair]: ../inbox/20261124T022248Z-rag-engineer-P09-B2.md
[repro]: run-log.md#p09-b2
[retrieval]: retrieval-evidence.md
[review]: review-01-report.md
[startup]: ../inbox/20261124T023331Z-service-engineer-P10-T7.md
[workflow]: run-log.md#retrieval-workflow-and-benchmark
