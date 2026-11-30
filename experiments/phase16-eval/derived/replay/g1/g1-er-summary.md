# Group 1: entity resolution quality

Data class: **offline replay fixture**

OFFLINE REPLAY FIXTURE: synthetic rows that test the generator; not a measurement of the deployed system.

| Slice | Labeled pairs | TP | FP | FN | TN | Precision | Precision 95% CI | Recall | Recall 95% CI | F1 | Coverage | Unresolved rate | Unresolved 95% CI |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| all | 18 | 9 | 1 | 2 | 6 | 0.9000 | [0.5958, 0.9821] | 0.8182 | [0.5230, 0.9486] | 0.8571 | 0.9444 | 0.1111 | [0.0310, 0.3280] |
| RESEARCHER | 13 | 7 | 1 | 2 | 3 | 0.8750 | [0.5291, 0.9776] | 0.7778 | [0.4526, 0.9368] | 0.8235 | 1.0000 | 0.1538 | [0.0433, 0.4224] |
| WORK | 5 | 2 | 0 | 0 | 3 | 1.0000 | [0.3424, 1.0000] | 1.0000 | [0.3424, 1.0000] | 1.0000 | 0.8000 | 0.0000 | [0.0000, 0.4345] |

- 18 gold pairs, 17 predicted, 1 predictions outside the gold set (ignored).
- Inputs: `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/er`
