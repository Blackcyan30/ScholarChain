# Phase 11 local checkpoint

Codex on `track-1` reviewed source `fd2a72d3301f0c67e23e8f58a2ff71217733790d`.
The full C22 checkpoint disposition is **REQUEST_CHANGES**.
The six repair commits below passed scoped C22 reviews and landed independently.
Live cloud work awaits its own approval. [Gate packet][gate].

## Test and review evidence

- P11-T1 landed at `d1ba512` with 1,409 tests passed and three ignored.
  The coverage matrix records 21 assignment categories and 16 inventory items, with
  partial coverage and gaps called out. [Test report][test], [coverage matrix][matrix].
- P11-F1 at `02ee268` and `0042e32` binds ordered embedding lineage to inline
  metadata or a bounded digest-checked companion at the same object key.
  The local export proved 36 work IDs and 38 source run IDs, with exact v1 index
  fields. [First repair checkpoint and evidence][f1].
- P11-F2 at `3342564` and `652747c` separates export membership from source
  provenance and scopes Neptune reads to the graph export.
  [Spark evidence][f2a], [RAG reproduction, repair and tests][f2b].
- P11-F3 at `4e29388` repairs a test latch that held the monitor while waiting for a
  write to finish.
  The full queued check passed 1,429 tests with three ignored and zero failures.
  All 24 query route tests and 66 service tests passed. [Service rerun][f3].
- P11-F4 at `fd2a72d` locally verifies the bounded release staging interface.
  All 105 offline script tests passed, including 22 staging tests.
  Tests cover the final-PUT timeout and duplicate or overlapping attempt protection.
  The release dry run still needs a human-created clean checkout. [Infra evidence][f4].
- The separate Spark pin `9b0c00a` passed 19 focused and 1,418 aggregate tests, with
  three ignored.
  Its 10,936,197-byte JAR matched the retained preview byte for byte.
  SHA-256 `74a923768c7e342268adf79d71d2809359dd2def35e13aa2bc7d47523188312f`.
  The 1,424-pass worktree run included the pending producer repair and had a different
  assembly hash. [Spark pin and exact package evidence][pin].

## Carried findings

| Owner | Severity | C22 finding |
| --- | --- | --- |
| infra-engineer | MAJOR | Legacy enriched launch selects EMR 7.14.0. |
| storage-engineer | MAJOR | A Neptune loader prefix can include extra unindexed CSV. |
| service-engineer | MAJOR | Query, graph and worker package probes exit 1. |
| infra-engineer | MAJOR | General cleanup lacks safe dispatch and inventory checks. |

- The legacy Spark route needs compatible release wiring and a managed proof.
  The distinct `hadoop-j09` path selects only Hadoop. [Workflow definition][workflow].
- The Neptune loader needs exact-prefix sealing and typed graph evidence before
  enabling managed graph loading. [Loader][loader], [Phase 7 follow-up][graph].
- Query and graph lacked production bindings and the image had no worker binding
  in the earlier isolated, literal `env -i` package probes.
  The accepted P10-T7 evidence and explain route repair landed at `3741eb3`.
  Package-level managed composition remains open. [Service bindings][bindings],
  [Phase 5 acceptance addendum with P10-T7 scope][p10].
- P12-B3 general cleanup remains parked after the critical grading-archive deletion
  finding in the cleanup draft.
  Safe authorization, dispatch, protected-resource guards, and before/after
  inventories are open. [Operations record][ops].
- The experiment launch wrapper is preflight-only.
  Live vector ingestion, measured elasticity and cloud integration are open.
  [Experiment launch wrapper][experiment], [vector experiment record][vector].

## Parked local probes

P11-B1 is the rejected optional package probe from P11-R1.
The reviewer reported this denial, with line breaks added for display.

> Blocked by guard-ownership hook: this command cannot be checked (a command word from
> a variable or substitution, a shell alias, xargs or unparsable quoting); run the
> plain command in your own worktree (AGENTS.md, hard rule 8 and Two-track mode;
> docs/agents.md section 4, two-track amendment). A denied action is a stop
> (AGENTS.md, Hard rules): report BLOCKED-ON with this message verbatim and stop;
> never reach the same result through another tool (a shell redirect, tee, cp, mv,
> a script or another agent).

The denied command included a shell substitution for the Java executable and a
variable component name.
The fresh review used static sources and prior independent package evidence.
The denied probe remained unexecuted.

P11-B2 is the exact-release Hadoop staging dry run, parked with the human as owner.
The worktree creation tool returned this denial, with line breaks added for display.

> Command blocked by PreToolUse hook: Blocked by guard-ownership hook: only the human
> adds, moves or removes worktrees; agents run git worktree list only (AGENTS.md,
> hard rule 8 and Two-track mode; docs/agents.md section 4, two-track amendment).
> A denied action is a stop (AGENTS.md, Hard rules): report BLOCKED-ON with this
> message verbatim and stop; never reach the same result through another tool (a shell
> redirect, tee, cp, mv, a script or another agent).. Command: git worktree add
> --detach target/c24-hadoop-stage-proof fd2a72d3301f0c67e23e8f58a2ff71217733790d

The denied invocation was parked.
The clean candidate checkout, exact-package manifest and staged-object readback are
absent. [Independent Hadoop proposal][plan].

[test]: ../inbox/20261124T131600Z-test-engineer-P11-T1.md
[matrix]: ../inbox/20261124T131600Z-test-engineer-P11-T1-coverage.md
[f1]: repair-p11-f1.md
[f2a]: ../inbox/20261124T150233Z-spark-engineer-P11-F2a.md
[f2b]: ../inbox/20261124T152510Z-rag-engineer-P11-F2b.md
[f3]: ../inbox/20261124T153717Z-service-engineer-P11-F3-addendum.md
[f4]: ../inbox/20261124T161116Z-infra-engineer-P11-F4-R3.md
[pin]: ../phase-06/spark-4.1.3-pin.md
[p10]: ../phase-05/phase-report-c24-acceptance-addendum.md
[workflow]: ../../../infra/terraform/environments/course/workflow.tf
[graph]: ../phase-07/follow-up-p07-b5-2026-11-23.md
[loader]:
 ../../../modules/storage/src/main/scala/scholarchain/storage/neptune/Neptune.scala
[bindings]:
../../../modules/services/src/main/scala/scholarchain/services/runtime/ServiceConfig.scala
[ops]: ../phase-12/operations-local.md
[experiment]: ../../../scripts/run-experiment.sh
[vector]: ../../../experiments/phase15-vector-ingestion/README.md
[gate]: gate-packet.md
[plan]: aws-hadoop-plan.md
