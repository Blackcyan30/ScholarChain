# P09-B2 local check receipt

## Historical C20 snapshot

The November 23, 2026 shared run used the pinned toolchain and the C20 lock.
The startup owner reported this invocation and a successful assembly.

```sh
sbt -Dsbt.task.cpus=1 check 'services/assembly'
```

The `markTestRun` stream reported `10 project test runs passed` and updated
`.claude/.last-test-run` at 20:32:09 CST.
P09-M8 read the marker, task stream and 58 same-generation JUnit reports.
It aggregated 1,253 passes and six skips with zero failures and zero errors.
The snapshot included the reviewed Phase 9 changes and the then-uncommitted
P10-T7 evidence and explain startup draft.
The values describe that combined worktree snapshot before the Phase 9 commits.
[Startup invocation][startup], [P09-M8 readback][readback], [C20][decisions].

| Test group | Suites | Passed | Skipped |
| --- | ---: | ---: | ---: |
| Adversarial | 2 | 14 | 0 |
| Contracts | 14 | 767 | 2 |
| Core | 13 | 125 | 0 |
| Entity resolution | 4 | 34 | 1 |
| Hadoop | 9 | 79 | 2 |
| RAG | 4 | 102 | 0 |
| Services | 4 | 53 | 0 |
| Storage | 8 | 79 | 1 |
| Total | 58 | 1,253 | 6 |

The planner's 49-test XML and the public benchmark's eight-test XML recorded zero
failures, errors and skips in that generation.
The separate P09-B2 owner report records the red reproduction and both green checks.
The fresh reviewer approved the repair without running an independent suite.
[Planner owner report][repair], [verbatim review](review-01-report.md).

## Focused replay on a clean checkout

Use a clean checkout at `9e4f5f76cff3189633e69350f3d901506c54b0bc`.
Run from the repository root after the shared C20 check slot becomes available.
The historical focused counts to compare are 49 planner and eight benchmark passes.
The following block is a replay recipe for the focused suites.
P09-M8 checked its shell syntax.
[Planner owner report][repair], [C20 lock policy][decisions].

```sh
(
  source toolchain/env.sh || exit 1
  until mkdir /tmp/scholarchain-sbt.lock 2>/dev/null
  do
    sleep 30
  done
  trap 'rmdir /tmp/scholarchain-sbt.lock' EXIT
  sbt -Dsbt.task.cpus=1 \
    'rag/testOnly *PlanningSuite' \
    'contractTests/testOnly *RuntimeBenchmarkContractSuite'
)
```

[decisions]: ../human-decisions-2026-11-23.md
[readback]: ../inbox/20261124T025859Z-documentation-engineer-P09-M8.md
[repair]: ../inbox/20261124T022248Z-rag-engineer-P09-B2.md
[startup]: ../inbox/20261124T023331Z-service-engineer-P10-T7.md
