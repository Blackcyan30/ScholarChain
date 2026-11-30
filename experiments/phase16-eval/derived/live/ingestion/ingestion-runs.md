# Ingestion runs (live, us-east-2)

| field | p15-ingest-100k-1 | p15-ingest-100k-2 |
| --- | --- | --- |
| runner_status | DEADLINE | DEADLINE |
| started | 2026-11-30T20:20:15Z | 2026-11-30T22:31:34Z |
| ended | 2026-11-30T22:09:49Z | 2026-11-30T23:01:25Z |
| first_writes | 6760 | 2696 |
| vectors_before | 0 | 7804 |
| vectors_after | 6760 | 10500 |
| per_index_after | collaboration-community-v1=2266; collaboration-path-v1=2231; researcher-profile-v1=2263 | collaboration-community-v1=3500; collaboration-path-v1=3500; researcher-profile-v1=3500 |
| vec_per_s_enqueue_to_last_sample | 1.031 | 1.523 |
| window_s | 6556 | 1770 |
| scale_out_1st_task_at | 2026-11-30T20:24:10Z | 2026-11-30T22:36:03Z |
| scale_out_to_4_at | 2026-11-30T20:27:55Z | 2026-11-30T22:39:51Z |
| max_running | 4 | 4 |
| max_dead_letter | 0 | 0 |
| max_queue_dlq_visible | 0 | 0 |
| runner_scale_in | 2026-11-30T21:54:09Z | none |
| drained_at | not drained | 2026-11-30T23:00:44Z |
| vec_per_s_first_worker_to_drain | n/a | 1.82 |
| approved_limit_usd | 1.95 | 0.54 |
