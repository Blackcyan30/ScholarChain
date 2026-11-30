# Group 2: known small-graph checks

Data class: **offline replay fixture**

OFFLINE REPLAY FIXTURE: synthetic rows that test the generator; not a measurement of the deployed system.

| Case | Category | Disposition | Result |
| --- | --- | --- | --- |
| SCB-01 | coauthor-breadth | ANSWER | PASS |
| SCB-02 | coauthor-breadth | ANSWER | PASS |
| SCB-03 | coauthor-breadth | ANSWER | PASS |
| SCB-04 | team-size | ANSWER | PASS |
| SCB-05 | maximum-team | ANSWER | PASS |
| SCB-06 | maximum-team | ANSWER | MISSING |
| SCB-07 | direct-collaboration | ANSWER | PASS |
| SCB-08 | direct-collaboration | ANSWER | FAIL |
| SCB-09 | direct-collaboration | ANSWER | PASS |
| SCB-10 | shortest-path | ANSWER | PASS |
| SCB-11 | shortest-path | BOUNDED_NO_MATCH | PASS |
| SCB-12 | shortest-path | BOUNDED_NO_MATCH | PASS |
| SCB-13 | connected-component | ANSWER | PASS |
| SCB-14 | connected-component | ANSWER | PASS |
| SCB-15 | community | ANSWER | PASS |
| SCB-16 | community | ANSWER | PASS |
| SCB-17 | community | ANSWER | PASS |
| SCB-18 | bridge | ANSWER | PASS |
| SCB-19 | bridge | ANSWER | PASS |
| SCB-20 | temporal | ANSWER | PASS |
| SCB-21 | temporal | ANSWER | PASS |
| SCB-22 | temporal | ANSWER | PASS |
| SCB-28 | topic | ABSTAIN | PASS |
| SCB-30 | institution | ABSTAIN | PASS |

- Inputs: `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/graph`, `/Users/talha/dev/ScholarChain-t1/modules/rag/evaluation/collaboration-v1.json`
