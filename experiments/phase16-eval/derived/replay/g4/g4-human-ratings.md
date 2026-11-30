# Group 4: human usefulness and clarity ratings (1-5)

Data class: **offline replay fixture**

OFFLINE REPLAY FIXTURE: synthetic rows that test the generator; not a measurement of the deployed system.

| Mode | Dimension | Ratings | Mean | 95% bootstrap CI |
| --- | --- | --- | --- | --- |
| graph-only | usefulness | 30 | 4.0000 | [3.7333, 4.3000] |
| graph-only | clarity | 30 | 4.0000 | [3.7333, 4.3000] |
| vector-only | usefulness | 30 | 4.0000 | [3.7333, 4.3000] |
| vector-only | clarity | 30 | 4.0000 | [3.7333, 4.3000] |
| fused | usefulness | 29 | 4.0000 | [3.6897, 4.2759] |
| fused | clarity | 29 | 3.9655 | [3.6552, 4.2414] |

- Ratings come from the supplied rubric file; no rating is invented.
- Inputs: `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/e-run`, `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/reviewed`, `/Users/talha/dev/ScholarChain-t1/modules/rag/evaluation/collaboration-v1.json`
