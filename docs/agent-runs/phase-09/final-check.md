# Phase 9 final local check

The test-engineer observed exit zero before Phase 10 work on November 23, 2026.
The orchestrator supplied console receipt `0a9e1f` and confirmed the resulting marker.
The successful run automatically removed its temporary raw sbt log.
The invocation used the toolchain and the shared C20 lock.
[C20](../human-decisions-2026-11-23.md), [check definition](../../../build.sbt).

```sh
source toolchain/env.sh
sbt -Dsbt.task.cpus=1 check
```

The marker and its task stream carry the same modification time, 09:05:38 CST.
The task stream recorded 10 project test runs.
The 52 JUnit suites from this check report 1,186 tests including six skips,
which yields 1,180 passed, with zero failures and zero errors.
The contract test stream independently recorded 757 passes and two ignored.
The older `AwsStorageIntegrationSuite` XML was excluded from this generation.

| Local test group | Suites | Passed | Skipped | Failures | Errors |
|---|---:|---:|---:|---:|---:|
| Adversarial | 2 | 14 | 0 | 0 | 0 |
| Contracts | 13 | 757 | 2 | 0 | 0 |
| Core | 13 | 125 | 0 | 0 | 0 |
| Entity resolution | 4 | 34 | 1 | 0 | 0 |
| Hadoop | 9 | 79 | 2 | 0 | 0 |
| RAG | 4 | 98 | 0 | 0 | 0 |
| Storage | 7 | 73 | 1 | 0 | 0 |
| Total | 52 | 1,180 | 6 | 0 | 0 |

The table derives from the JUnit files in the workspace matching this run's marker.
The paths below are local build output and may be replaced by later checks.

- Marker and task stream.
  [.last-test-run][marker], [markTestRun output][check-stream].
- JUnit directories.
  [Adversarial][adversarial], [contracts][contracts], [core][core],
  [entity resolution][entity], [Hadoop][hadoop], [RAG][rag], [storage][storage].
- Contracts sbt stream. [Test output][contract-stream].

The benchmark JUnit from the full check is timestamped 09:05:16 CST and records
eight tests with zero failures, errors or skips.
The file is `TEST-scholarchain.contracts.RuntimeBenchmarkContractSuite.xml`.
[Benchmark JUnit directory][contracts], [focused assertion repair][t4-addendum].
The SHA-256 of that JUnit XML at readback was
`147d43de164d1d96518f76f4e2648f2d9ae76bbb703153cbf8518886b00d09b9`.

[marker]: ../../../.claude/.last-test-run
[check-stream]: ../../../target/streams/_global/markTestRun/_global/streams/out
[contract-stream]: ../../../target/tests/contracts/streams/test/test/_global/streams/out
[adversarial]: ../../../target/tests/adversarial/test-reports/
[contracts]: ../../../target/tests/contracts/test-reports/
[core]: ../../../modules/core/target/test-reports/
[entity]: ../../../modules/entity-resolution/target/test-reports/
[hadoop]: ../../../modules/hadoop/target/test-reports/
[rag]: ../../../modules/rag/target/test-reports/
[storage]: ../../../modules/storage/target/test-reports/
[t4-addendum]: ../inbox/20261123T150418Z-test-engineer-P09-T4-addendum.md
