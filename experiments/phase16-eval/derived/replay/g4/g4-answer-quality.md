# Group 4: claim-level answer quality by mode

Data class: **offline replay fixture**

OFFLINE REPLAY FIXTURE: synthetic rows that test the generator; not a measurement of the deployed system.

| Mode | Claims judged | Claim support rate: true | n | rate | 95% CI | Edge validity: true | n | rate | 95% CI | Path validity: true | n | rate | 95% CI | Supporting-publication validity: true | n | rate | 95% CI | Identifier accuracy: true | n | rate | 95% CI | Number accuracy: true | n | rate | 95% CI | Contradiction rate: true | n | rate | 95% CI |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| graph-only | 57 | 57 | 57 | 1.0000 | [0.9369, 1.0000] | 20 | 20 | 1.0000 | [0.8389, 1.0000] | 1 | 1 | 1.0000 | [0.2065, 1.0000] | 15 | 15 | 1.0000 | [0.7961, 1.0000] | 57 | 57 | 1.0000 | [0.9369, 1.0000] | 19 | 24 | 0.7917 | [0.5953, 0.9076] | 0 | 57 | 0.0000 | [0.0000, 0.0631] |
| vector-only | 73 | 65 | 73 | 0.8904 | [0.7984, 0.9434] | 20 | 21 | 0.9524 | [0.7733, 0.9915] | 1 | 1 | 1.0000 | [0.2065, 1.0000] | 17 | 17 | 1.0000 | [0.8157, 1.0000] | 72 | 72 | 1.0000 | [0.9493, 1.0000] | 19 | 24 | 0.7917 | [0.5953, 0.9076] | 4 | 73 | 0.0548 | [0.0215, 0.1326] |
| fused | 62 | 62 | 62 | 1.0000 | [0.9417, 1.0000] | 21 | 21 | 1.0000 | [0.8454, 1.0000] | 1 | 1 | 1.0000 | [0.2065, 1.0000] | 17 | 17 | 1.0000 | [0.8157, 1.0000] | 62 | 62 | 1.0000 | [0.9417, 1.0000] | 19 | 24 | 0.7917 | [0.5953, 0.9076] | 0 | 62 | 0.0000 | [0.0000, 0.0583] |
| all | 192 | 184 | 192 | 0.9583 | [0.9199, 0.9787] | 61 | 62 | 0.9839 | [0.9141, 0.9971] | 3 | 3 | 1.0000 | [0.4385, 1.0000] | 49 | 49 | 1.0000 | [0.9273, 1.0000] | 191 | 191 | 1.0000 | [0.9803, 1.0000] | 57 | 72 | 0.7917 | [0.6843, 0.8695] | 4 | 192 | 0.0208 | [0.0081, 0.0523] |

- Benchmark scholarchain-collaboration-v1, sha256 63ba864ea3cf97cdc2e923cb17e71d793af22410e0942db644bcd65730b20759.
- Null judgments (not applicable) are left out of each rate's n.
- Contradiction rate is contradicted claims over judged claims; lower is better.
- Inputs: `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/e-run`, `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/reviewed`, `/Users/talha/dev/ScholarChain-t1/modules/rag/evaluation/collaboration-v1.json`
