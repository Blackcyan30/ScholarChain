# Group 5: scaling delay and recovery time

Data class: **offline replay fixture**

OFFLINE REPLAY FIXTURE: synthetic rows that test the generator; not a measurement of the deployed system.

| Resource | Event | Start (UTC) | Target running | Seconds |
| --- | --- | --- | --- | --- |
| query-service | scale out | 2026-11-30T10:00:00Z | 2 | 90.0000 |
| query-service | scale in | 2026-11-30T10:10:00Z | 1 | not reached |
| worker | recovery | 2026-11-30T10:20:00Z | - | 45.0000 |

- Inputs: `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/d-run-1`, `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/d-run-2`, `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/ops`
