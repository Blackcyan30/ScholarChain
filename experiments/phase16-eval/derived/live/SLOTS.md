# Phase 16 live slots (not yet measured)

Nothing below is a number.
Each slot is filled only by a later run through `regenerate_all.py --config inputs.live.json`
after the raw directory is sealed with `seal.py`.

| Slot | Table | Source needed | Run ID |
| --- | --- | --- | --- |
| TODO(live): ingestion throughput | ingestion | ingestion worker raw (vectors per second) | TODO(live): run ID |
| TODO(live): vector count | ingestion | S3 Vectors count read after the ingestion run | TODO(live): run ID |
| TODO(live): worker scaling events | ingestion | ECS scale-out and scale-in events, ops dir | TODO(live): run ID |
| TODO(live): experiment D query latency (p50, p95, p99), throughput, errors | g5 | D raw dir and ops dir | TODO(live): D run ID |
| TODO(live): experiment E retrieval modes (vector, keyword, hybrid) | g3, g4 | E raw dir plus reviewed selectors and claim judgments | TODO(live): E run ID |
| TODO(live): experiment E graph-path mode | g3 | not available live today (live query is metrics-only replay; no paths) | n/a |
| TODO(live): experiment E community mode | g3 | not available live today (live query is metrics-only replay; no communities) | n/a |
| TODO(live): g1 entity resolution on 100k | g1 | er-eval gold and predictions of the integrated run | TODO(live): run ID |
| TODO(live): g2 record-level checks (duplicates, orphans, edge support, known results, provenance audit) | g2 | graph-export of the integrated run | TODO(live): run ID |
| TODO(live): actual cost | g5 | costs.json from billing of the runs | TODO(live): run IDs |
