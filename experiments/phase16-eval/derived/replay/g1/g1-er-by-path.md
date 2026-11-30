# Group 1: entity resolution by matching path

Data class: **offline replay fixture**

OFFLINE REPLAY FIXTURE: synthetic rows that test the generator; not a measurement of the deployed system.

| Path | Pairs routed | Accepted | TP | FP | Precision | Precision 95% CI | Share of all same-entity pairs recovered | Unresolved | Rejected |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| EXACT_ID | 4 | 4 | 4 | 0 | 1.0000 | [0.5101, 1.0000] | 0.3636 | 0 | 0 |
| DETERMINISTIC_BIBLIOGRAPHIC | 4 | 2 | 2 | 0 | 1.0000 | [0.3424, 1.0000] | 0.1818 | 0 | 2 |
| PROBABILISTIC | 7 | 4 | 3 | 1 | 0.7500 | [0.3006, 0.9544] | 0.2727 | 0 | 3 |
| LLM_ADJUDICATED | 2 | 0 | 0 | 0 | - | - | 0.0000 | 2 | 0 |

- Inputs: `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/er`
