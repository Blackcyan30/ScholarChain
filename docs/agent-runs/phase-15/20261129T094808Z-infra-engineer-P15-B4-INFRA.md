HARNESS: claude-code
MODEL: Sonnet 5.5 (claude-sonnet-5-5), default effort

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P15-B4-INFRA (offline, no plan against AWS, no commit)
FILES CREATED: infra/terraform/environments/course/tests/runtime_scaling.tftest.hcl
FILES MODIFIED: infra/terraform/environments/course/{runtime.tf,runtime_variables.tf,observability.tf}, infra/terraform/execution.md, scripts/tests/test_runtime_dashboards.py
COMMANDS RUN: terraform fmt, init -backend=false, validate, test; python unittest discover (scripts/tests)
TEST RESULTS:
- SC_TERRAFORM=... SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests - OK, 368 run, 3 skipped
- terraform -chdir=course test - pass, 8 passed (1 new)
VALIDATION RESULTS:
- Stateful replacements: none. No saved plan made, so no SHA-256 or add/change/destroy counts.
- terraform fmt -check -recursive infra/terraform - pass; course validate - pass
- Bounds: query 1-3, graph 1-2, worker 0-2, evidence 0-1; render 0-0 unless count > 0 in a stop-timed window or retired. Stop action zeroes both bounds, so policies cannot outlive the window.
- Policies: CPU 60 percent (query, graph); worker backlog 100 per running task (metric math m1 / m2); one-task wake alarm for an empty fleet. Scale-out 60 s, scale-in 120 s.
- Alarm: graph-retrieval-p95 on ScholarChain/Neptune QueryDurationMs (emitted by NeptuneQueryMetrics.scala), 2000 ms, 2 of 3 periods. Dashboards: elasticity 33 of 50 metrics, 3 dashboards.
ASSUMPTIONS: Inactive roles get max 0 (was 1), and worker needs desired count 1 at window start. The existing ECS task status widget already carries desired and running per role.
RISKS:
- Gap, owner infra-engineer follow-up: course_cleanup.py and course_cleanup_cli.py do not allowlist the new aws_appautoscaling_policy.runtime_cpu, runtime_backlog, runtime_wake or aws_cloudwatch_metric_alarm.runtime_wake. Full cleanup would refuse them. I did not touch them, nor window_teardown.py.
- Gap, owner service-engineer: the dashboard and the query-errors alarm use ScholarChain VectorQueryDurationMs and ApiErrors, which no code emits. Vector latency evidence has no source.
- Scale-in can stop a worker mid-message; messages return after the visibility timeout.
- Cost: about $0.60 per month for the policy alarms while the runtime exists, plus at most 7 ARM tasks.
MANUAL ACTION REQUIRED: none yet. Any later plan needs its SHA-256 and cost signed in human-gate.md.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: review, then the cleanup allowlist follow-up before a live plan.
