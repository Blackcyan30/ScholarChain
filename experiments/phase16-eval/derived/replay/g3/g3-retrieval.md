# Group 3: retrieval quality by mode

Data class: **offline replay fixture**

OFFLINE REPLAY FIXTURE: synthetic rows that test the generator; not a measurement of the deployed system.

| Mode | Cases scored | mrr | mrr 95% CI | recall@1 | recall@1 95% CI | precision@1 | precision@1 95% CI | ndcg@1 | ndcg@1 95% CI | recall@3 | recall@3 95% CI | precision@3 | precision@3 95% CI | ndcg@3 | ndcg@3 95% CI | recall@5 | recall@5 95% CI | precision@5 | precision@5 95% CI | ndcg@5 | ndcg@5 95% CI | recall@10 | recall@10 95% CI | precision@10 | precision@10 95% CI | ndcg@10 | ndcg@10 95% CI |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| graph-only | 24 | 0.9583 | [0.8750, 1.0000] | 0.4944 | [0.3833, 0.6111] | 0.9583 | [0.8750, 1.0000] | 0.9583 | [0.8750, 1.0000] | 0.8583 | [0.7479, 0.9479] | 0.6806 | [0.5556, 0.8056] | 0.9106 | [0.8117, 0.9839] | 0.8993 | [0.7951, 0.9792] | 0.4500 | [0.3500, 0.5583] | 0.9036 | [0.8072, 0.9783] | 0.9062 | [0.8021, 0.9896] | 0.2292 | [0.1792, 0.2875] | 0.9036 | [0.8072, 0.9783] |
| vector-only | 24 | 0.7500 | [0.6458, 0.8542] | 0.2604 | [0.1458, 0.3889] | 0.5000 | [0.2917, 0.7083] | 0.5000 | [0.2917, 0.7083] | 0.8535 | [0.7708, 0.9264] | 0.6389 | [0.5556, 0.7222] | 0.7796 | [0.6922, 0.8630] | 0.9847 | [0.9611, 1.0000] | 0.4833 | [0.4000, 0.5750] | 0.8367 | [0.7673, 0.9018] | 1.0000 | [1.0000, 1.0000] | 0.2500 | [0.2042, 0.3083] | 0.8417 | [0.7719, 0.9044] |
| fused | 24 | 1.0000 | [1.0000, 1.0000] | 0.5153 | [0.4125, 0.6285] | 1.0000 | [1.0000, 1.0000] | 1.0000 | [1.0000, 1.0000] | 0.9417 | [0.8792, 0.9896] | 0.7639 | [0.6667, 0.8472] | 1.0000 | [1.0000, 1.0000] | 0.9931 | [0.9792, 1.0000] | 0.5083 | [0.4250, 0.6000] | 1.0000 | [1.0000, 1.0000] | 1.0000 | [1.0000, 1.0000] | 0.2583 | [0.2125, 0.3125] | 1.0000 | [1.0000, 1.0000] |

- Benchmark scholarchain-collaboration-v1, sha256 63ba864ea3cf97cdc2e923cb17e71d793af22410e0942db644bcd65730b20759.
- K values: 1, 3, 5, 10
- Bootstrap over scored cases; one run per case and mode, so the interval shows case-sampling variability only, not run-to-run variability.
- Inputs: `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/e-run`, `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/reviewed`, `/Users/talha/dev/ScholarChain-t1/modules/rag/evaluation/collaboration-v1.json`
