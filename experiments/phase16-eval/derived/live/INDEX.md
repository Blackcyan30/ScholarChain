# Phase 16 tables, status

| Table | Path | Class |
| --- | --- | --- |
| g1 entity resolution | `experiments/phase16-eval/derived/replay/g1/` | offline replay fixture |
| g2 graph correctness, record level | `experiments/phase16-eval/derived/replay/g2/` | offline replay fixture |
| g2 graph size and integrity, counters | `experiments/phase16-eval/derived/live/g2-counters/` | live 100k (hadoop runner-accepted; spark S3 readback by experiment-engineer, not runner-accepted) |
| g3 retrieval | `experiments/phase16-eval/derived/replay/g3/` | offline replay fixture |
| g4 answer quality | `experiments/phase16-eval/derived/replay/g4/` | offline replay fixture |
| g5 performance | `experiments/phase16-eval/derived/replay/g5/` | offline replay fixture (live is a slot) |
| g6 factory | `experiments/phase16-eval/derived/live/g6/` | live, snapshot of docs/agent-runs sealed 2026-11-30 |
| ingestion (runs 1 and 2) | `experiments/phase16-eval/derived/live/ingestion/` | live, runner evidence |
| D, E, cost | `SLOTS.md` | D and E not run, cost from signed limits |
