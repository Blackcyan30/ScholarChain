# Phase 16 live slots

Filled 2026-11-30 from runner evidence copied unchanged to `experiments/p15-ingest-100k-1/raw/`
and `experiments/p15-ingest-100k-2/raw/`.
Table derived by `experiments/phase16-eval/ingestion_live.py`: `ingestion/ingestion-runs.md`.
Times are UTC (CST = UTC - 6).
Commit under test `8aa7b9e9c6c8fc7b1c893b5961eb7958c3ed3f1a`, us-east-2.

## Ingestion (filled)

| Slot | Value | Run ID |
| --- | --- | --- |
| vector count | 10,500 total: 3,500 each in researcher-profile-v1, collaboration-path-v1, collaboration-community-v1 (paper-abstract-v1 and topic-institution-summary-v1 = 0) | p15-ingest-100k-1 then p15-ingest-100k-2 |
| run 1 | 6,760 of 10,500 on one Region (2,263 profile, 2,231 path, 2,266 community). AWS account verification blocked us-east-1 and us-west-2 until about 15:50 CST. Runner status DEADLINE (6,600 s cap) | p15-ingest-100k-1 |
| run 2 (top-up, 3 Regions) | 2,696 first writes (7,804 before, 10,500 after). Runner status DEADLINE only because scale-in was not observed inside its 1,800 s cap; the queue drained at 23:00:44Z | p15-ingest-100k-2 |
| throughput, run 1 | 1.031 vectors/s average, 6,760 over 6,556 s (enqueue 20:20:26Z to last queue sample 22:09:42Z); not drained, so a lower bound on worker speed | p15-ingest-100k-1 |
| throughput, run 2 | 1.523 vectors/s over 1,770 s (enqueue to last sample); 1.82 vectors/s from first worker running (22:36:03Z) to drain | p15-ingest-100k-2 |
| scale-out, run 1 | 0 to 1 task 20:24:10Z, 2 at 20:25:14Z, 4 at 20:27:55Z (wake-from-zero alarm 14:23:30 and 14:24:30 CST, then AlarmHigh 14:27:13 CST) | p15-ingest-100k-1 |
| scale-out, run 2 | 0 to 1 task 22:36:03Z, 2 at 22:37:08Z, 4 at 22:39:51Z (wake-from-zero 16:35:30 and 16:36:30 CST, AlarmHigh 16:39:13 CST) | p15-ingest-100k-2 |
| scale-in (Application Auto Scaling) | After run 2: AlarmLow scaled 4 to 0, one task each at 23:19:22Z, 23:22:22Z, 23:25:22Z, 23:28:22Z; ECS stopped tasks 23:19:29Z, 23:22:24Z, 23:25:29Z, 23:28:23Z; desired 0 running 0 at read time | p15-ingest-100k-2 |
| scale-in note, run 1 | Runner recorded running 0 at 21:54:09Z, but ECS shows 4 tasks stopped and 4 started 42 s later in a service deployment (ecs-svc/9619454865373006699, completed 15:58:39 CST); no scaling activity exists, so it is not an autoscaling scale-in. 4 tasks were stopped at 22:28:40Z with no scaling activity; the cause is not in this evidence | p15-ingest-100k-1 |
| dead letters | 0 (workers.maxDeadLetter 0 and deadLetterVisible 0 in every queue sample, both runs) | both |

Raw: `scaling-activities.json` (14 activities) and `ecs-worker-service.json` (37 events) in
`experiments/p15-ingest-100k-2/raw/`; they cover the whole day and both runs.

## Cost

Cost Explorer is readable but returns -0.0000000262 USD for 2026-11-30 (billing lag or
credits), so it is no estimate (`experiments/p15-ingest-100k-2/raw/cost-explorer-2026-11-30.json`).
Estimate from signed limits: ceiling 1.95 USD (run 1) + 0.54 USD (run 2) = 2.49 USD.
Actual spend is not measured.

## Experiments

| Experiment | Status |
| --- | --- |
| A ingestion | observed, runs 1 and 2 above |
| B | cut |
| C autoscaling | observed from runs 1 and 2 (scale-out both runs, scale-in after run 2) |
| D query load | NOT RUN today (time; the human's decision) |
| E retrieval modes | NOT RUN today (time; the human's decision) |
| F | cut |

## Other slots (unchanged, still open)

| Slot | Status |
| --- | --- |
| g1 entity resolution on 100k | TODO(live) |
| g2 record-level checks | TODO(live) |
| E graph-path and community modes | n/a (live query is metrics-only replay) |
| g6 seal | not resealed here; the orchestrator reseals at the freeze |
