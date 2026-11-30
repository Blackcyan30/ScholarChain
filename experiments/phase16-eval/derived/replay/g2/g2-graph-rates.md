# Group 2: graph integrity, duplicates and support

Data class: **offline replay fixture**

OFFLINE REPLAY FIXTURE: synthetic rows that test the generator; not a measurement of the deployed system.

| Measure | Count | Of | Rate | 95% CI | Basis |
| --- | --- | --- | --- | --- | --- |
| Edges with a dangling endpoint or support work | 1 | 5 | 0.2000 | [0.0362, 0.6245] | referential integrity; lower is better |
| Dangling endpoints | 1 | 5 | 0.2000 | [0.0362, 0.6245] | edges |
| Dangling support works | 1 | 5 | 0.2000 | [0.0362, 0.6245] | support references |
| Works listing an unknown author | 0 | 5 | 0.0000 | [0.0000, 0.4345] | author references |
| Duplicate researcher nodes | 1 | 7 | 0.1429 | [0.0257, 0.5131] | nodes beyond the first per canonical_key |
| Duplicate coauthor edges | 1 | 5 | 0.2000 | [0.0362, 0.6245] | edges beyond the first per unordered pair and window |
| Orphan researchers | 2 | 7 | 0.2857 | [0.0822, 0.6411] | no authored work and no edge |
| Works without authors | 1 | 3 | 0.3333 | [0.0615, 0.7923] | orphan works |
| Coauthor-edge support rate | 3 | 5 | 0.6000 | [0.2307, 0.8824] | higher is better |
| Provenance audit supported (edge) | 4 | 5 | 0.8000 | [0.3755, 0.9638] | sampled audit; higher is better |
| Provenance audit supported (work) | 5 | 5 | 1.0000 | [0.5655, 1.0000] | sampled audit; higher is better |
| Provenance audit supported (all) | 9 | 10 | 0.9000 | [0.5958, 0.9821] | sampled audit; higher is better |

- Benchmark scholarchain-collaboration-v1, sha256 63ba864ea3cf97cdc2e923cb17e71d793af22410e0942db644bcd65730b20759.
- Known small-graph checks: 22 of 24 pass; FAIL and MISSING rows stay in the table.
- Inputs: `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/graph`, `/Users/talha/dev/ScholarChain-t1/modules/rag/evaluation/collaboration-v1.json`
