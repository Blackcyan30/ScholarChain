# Group 5: throughput, latency and errors by load level

Data class: **offline replay fixture**

OFFLINE REPLAY FIXTURE: synthetic rows that test the generator; not a measurement of the deployed system.

| Clients | Runs | Sent | OK | Errors | Error rate | Throughput OK/s (mean over runs) | Throughput 95% t CI | p50 ms (OK, mean over runs) | p95 ms (OK, mean over runs) | p99 ms (OK, mean over runs) | All levels complete |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | 2 | 20 | 20 | 0 | 0.0000 | 4.5833 | [-0.7106, 9.8773] | 118.5000 | 157.0000 | 157.0000 | true |
| 10 | 2 | 40 | 39 | 1 | 0.0250 | 8.9583 | [-4.2769, 22.1936] | 205.5000 | 274.5000 | 278.0000 | true |

- Runs: d-run-1, d-run-2.
- Each run's percentiles are nearest-rank over its own HTTP 200 rows; the table shows their mean over runs.
- Latency percentiles are nearest-rank over HTTP 200 responses; the error rate counts every sent request, timeouts included, and pending 202s apart.
- With one run per level there is no run-to-run interval; the interval needs two or more runs.
- Inputs: `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/d-run-1`, `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/d-run-2`, `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/ops`
