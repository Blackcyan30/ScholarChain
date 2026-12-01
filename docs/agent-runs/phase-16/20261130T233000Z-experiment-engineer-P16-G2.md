HARNESS: claude-code
MODEL: Sonnet 5.5 (standard tier, per work order)

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P16-G2
FILES CREATED: experiments/p15-ingest-100k-2/raw/ (6 runner files copied, scaling-activities.json, ecs-worker-service.json, cost-explorer-2026-11-30.json); experiments/phase16-eval/ingestion_live.py; experiments/phase16-eval/derived/live/ingestion/ingestion-runs.{md,csv}
FILES MODIFIED: experiments/phase16-eval/derived/live/SLOTS.md, INDEX.md
COMMANDS RUN: cp -p and diff -r of REL run dirs; aws application-autoscaling describe-scaling-activities; aws ecs describe-services; aws ce get-cost-and-usage (all read-only); python3 -B ingestion_live.py
TEST RESULTS: diff -r REL vs run 1 raw - identical (already copied); diff -r run 2 - identical; python3 -B ingestion_live.py twice - same output, pass
VALIDATION RESULTS: see SLOTS.md. Run 1: 6,760 first writes, 1.031 vec/s (6,556 s), scale-out 20:24:10Z / 20:27:55Z (4 tasks), runner DEADLINE. Run 2: 2,696 first writes, 1.523 vec/s (1.82 from first worker to drain 23:00:44Z), scale-out 22:36:03Z / 22:39:51Z. Total 10,500 (3,500 x 3). Autoscaling scale-in 4 to 0 at 23:19:22Z, 23:22:22Z, 23:25:22Z, 23:28:22Z. Dead letters 0. Cost: Cost Explorer returns -0.0000000262 USD, unusable; estimate from signed limits 1.95 + 0.54 = 2.49 USD ceiling.
ASSUMPTIONS: throughput is firstWrites over stated windows (no per-write timestamps exist); CST = UTC - 6.
RISKS: run 1 "scale-in" at 21:54:09Z is an ECS redeploy (4 stopped, 4 started), not autoscaling; the 22:28:40Z stop of 4 tasks has no scaling activity and an unknown cause. Run 1 was also DEADLINE. D and E not run, B and F cut. g6 not resealed. No resources launched.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: orchestrator reseals g6 at the freeze
