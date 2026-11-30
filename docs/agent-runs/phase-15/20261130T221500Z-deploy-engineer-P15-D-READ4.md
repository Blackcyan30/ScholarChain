HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: COMPLETE
OWNER: deploy-engineer
WORK ORDER: P15-D-READ4, a read-only state check after the Z3 release.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: read-only `aws ecs` describe-task-definition, list-task-definitions,
describe-services, list-tasks and describe-tasks; `aws elbv2` describe-target-health and
describe-target-groups; `aws logs get-log-events`.
TEST RESULTS: none
VALIDATION RESULTS:
- Read at 20:10 to 20:11Z.
- Loader: the latest ACTIVE revision is
  `arn:aws:ecs:us-east-2:762197749394:task-definition/scholarchain-course-neptune-loader:3`.
  Its image is `...scholarchain-course-runtime@sha256:b49eba9e502a21a4ca1592139ad12fb63413441eda88a7db710b964e67ba8413`
  (confirmed).
- query: 1/1, `COMPLETED`, `:3`, image b49eba9e, target 10.72.25.244 `healthy`.
- evidence: 1/1, `COMPLETED`, `:3`, target 10.72.31.19 `healthy`.
- worker: 1/1, `COMPLETED`, `:3` (no target group).
- graph: 1/1, rollout `IN_PROGRESS`, `:3`, image b49eba9e; the task started 14:03:06 CST.
  Target 10.72.8.75 is `unhealthy` with `Target.ResponseCodeMismatch` (health check `/readyz`
  expects 200).
- Every graph log line since its start is a Neptune metric with `QueryErrors: 1` (about
  200 ms, every 15 s). Its readiness probe to Neptune is failing.
- query startup: its only log line is `{"event":"graph_replay_scope","replayScope":"MetricsOnly"}`
  (not `Full`). Its healthy `/readyz` target and no error lines mean the metrics-only replay
  loaded.
ASSUMPTIONS: "loaded" is inferred from the healthy readiness target. No load-complete line
is logged.
RISKS: graph is not ready, and the ECS circuit breaker may fail its deployment again. A
likely link is the Neptune graph, which is not yet loaded (the loader is the next step), but
that is diagnosis.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: the loader run on `neptune-loader:3`, then recheck graph readiness.
