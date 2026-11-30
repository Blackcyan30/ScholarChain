# Group 4: abstention quality by mode

Data class: **offline replay fixture**

OFFLINE REPLAY FIXTURE: synthetic rows that test the generator; not a measurement of the deployed system.

| Mode | POSTs | OK | Expected non-answer cases | Abstained | n | Correct abstention rate | 95% CI | False abstentions | n answerable | False abstention rate | 95% CI  |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| graph-only | 30 | 30 | 6 | 6 | 6 | 1.0000 | [0.6097, 1.0000] | 1 | 24 | 0.0417 | [0.0074, 0.2024] |
| vector-only | 30 | 30 | 6 | 5 | 6 | 0.8333 | [0.4365, 0.9699] | 0 | 24 | 0.0000 | [0.0000, 0.1380] |
| fused | 30 | 29 | 5 | 5 | 5 | 1.0000 | [0.5655, 1.0000] | 0 | 24 | 0.0000 | [0.0000, 0.1380] |

- Failed POSTs are excluded here and counted in the POSTs column.
- Inputs: `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/e-run`, `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/reviewed`, `/Users/talha/dev/ScholarChain-t1/modules/rag/evaluation/collaboration-v1.json`
