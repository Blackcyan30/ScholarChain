HARNESS: claude-code
MODEL: Sonnet 5.5 (standard tier, per work order)
STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P16-T1
FILES CREATED: experiments/phase16-eval/ (common.py, g1..g6 scripts, seal.py, regenerate_all.py, make_fixtures.py, inputs.replay.json, inputs.live.json, README.md, fixtures/replay/, derived/replay/, tests/)
FILES MODIFIED: none
COMMANDS RUN: python3 -B make_fixtures.py; python3 -B regenerate_all.py --config inputs.replay.json (and --check); unittest discover
TEST RESULTS: python3 -B -m unittest discover -s experiments/phase16-eval/tests - pass (Ran 29 tests, OK)
VALIDATION RESULTS: regenerate_all.py --config inputs.replay.json --check - pass, all six groups match; inputs.live.json - refused (exit 2) while placeholders remain, writes nothing; ast parse of every script - pass
ASSUMPTIONS: Live input shapes for groups 1, 2, 4, 5 extras and the G3 selector map are my definitions (script docstrings); live exporters must produce them. Live paths in inputs.live.json (er-eval, graph-export, ops subfolders) are guesses.
RISKS: All tables are offline replay fixture output; no live numbers. G6 counts are regex definitions (mentions are upper bounds), human-rewrite count is not derivable. Group 7's clean-checkout build and deploy-from-plan items are not scripted. No cloud, no cost.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Raw freeze; seal inputs with seal.py, fill inputs.live.json, run regenerate_all.py.

Scripts, inputs (replay) and live raw path read later (under experiments/phase16-eval/):
- g3_retrieval.py: fixtures/replay/e-run, reviewed; live: E raw dir plus reviewed/<run>/selectors.jsonl
- g4_answer_quality.py: same; live: reviewed/<run>/claim-judgments.jsonl, ratings.jsonl
- g1_entity_resolution.py: fixtures/replay/er; live: integrated run raw er-eval (gold + predictions)
- g2_graph_correctness.py: fixtures/replay/graph; live: integrated run raw graph-export
- g5_performance.py: fixtures/replay/d-run-1, d-run-2, ops; live: D raw dirs plus ops (capacity.jsonl, costs.json)
- g6_factory.py: fixtures/replay/agent-runs; live: docs/agent-runs with seals/g6-agent-runs.json
