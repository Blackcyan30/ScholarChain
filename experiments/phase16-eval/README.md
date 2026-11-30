# Phase 16 evaluation generators

Each generator reads frozen raw inputs by path, refuses an input that differs from its
seal, and writes a Markdown table and a CSV.
Tables built from `fixtures/replay/` are labelled "offline replay fixture" and measure
nothing about the deployed system.

| Group | Script | Inputs |
| --- | --- | --- |
| 3 retrieval | `g3_retrieval.py` | E raw dir, reviewed `selectors.jsonl`, benchmark |
| 4 answers | `g4_answer_quality.py` | E raw dir, reviewed `claim-judgments.jsonl`, optional `ratings.jsonl` |
| 1 entity resolution | `g1_entity_resolution.py` | `gold.jsonl`, `predictions.jsonl` |
| 2 graph | `g2_graph_correctness.py` | graph export files, `known-results.jsonl`, `provenance-audit.jsonl` |
| 5 performance | `g5_performance.py` | D raw dirs, optional `capacity.jsonl` and `costs.json` |
| 6 factory | `g6_factory.py` | `docs/agent-runs` tree and its seal |
| 7 reproducibility | `regenerate_all.py` | a config: `inputs.replay.json` or `inputs.live.json` |

```sh
python3 -B experiments/phase16-eval/regenerate_all.py --config inputs.replay.json
python3 -B experiments/phase16-eval/regenerate_all.py --config inputs.replay.json --check
python3 -B -m unittest discover -s experiments/phase16-eval/tests
```

Seal a new raw input with `seal.py` (it never edits the raw files and never overwrites a
seal).
Fill every `<PLACEHOLDER>` in `inputs.live.json` at the freeze; the runner refuses
placeholders.
The input formats and counting rules are in each script's docstring.
