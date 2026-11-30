# P15-T18 diffs (unified, -U2)

Companion of `20261130T120000Z-experiment-engineer-P15-T18.md`.
Reproduce with `git diff -U2 -- experiments/phase15-course` in the track-1 worktree.

```diff
--- approved-draft/p15-ingest-100k-1.json
-    "maxChunks": 11000,
+    "maxChunks": 10500,
-      "targetPerTask": 4,
+      "targetPerTask": 1,

--- c-embedding-backlog.json
-    "backlog_target_messages_per_task": 4,
+    "backlog_target_messages_per_task": 1,
-    "titan_requests_per_minute": 60,
+    "titan_requests_per_minute": 54,
-    "runtime_worker_backlog_target = 4 and runtime_worker_backlog_counts_in_flight = true in the applied plan",
-    "send rule: 16 messages exceed the target 4 x 2 workers",
+    "runtime_worker_backlog_target = 1 and runtime_worker_backlog_counts_in_flight = true in the applied plan",
+    "send rule: 16 messages exceed the target 1 x 2 workers",

--- validate_drafts.py
-        scale_on="SQS backlog per running task", backlog_target_messages_per_task=4,
+        scale_on="SQS backlog per running task", backlog_target_messages_per_task=1,
-        expected_first_writes=10000, titan_requests_per_minute=60,
+        expected_first_writes=10000, titan_requests_per_minute=54,

--- test_validate_drafts.py
-                          configuration["backlog_target_messages_per_task"]), (16, 4))
+                          configuration["backlog_target_messages_per_task"]), (16, 1))

--- README.md
+ banner: B and F CUT 2026-11-30; cap 10,500, target 1, 2 x 27 rpm
- | [B] ... | / | [F] ... |  -> marked (CUT)
- target 4 per task -> target 1 per task
- 60 requests a minute / 10,000 s -> 54 requests a minute (2 workers x 27) / 11,111 s
- runtime_worker_backlog_target = 4 -> = 1; 4 x 2 workers -> 1 x 2 workers
```

`approved-draft/p15-spark-100k-1.json` is unchanged: it has no chunk-cap or rate field.
The Spark cap `max_vector_documents` lives in Terraform `bounded_pipeline.spark`
(infra-engineer; `course.tfvars.example` line 100 still shows 11000).
