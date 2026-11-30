HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: FAILED
OWNER: deploy-engineer
WORK ORDER: P15-D-READY, a read-only readiness check of the Z2 release.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: read-only `aws ecs` list-services, describe-services, list-tasks,
describe-tasks and describe-task-definition; `aws elbv2` describe-load-balancers,
describe-target-groups and describe-target-health; `aws logs` describe-log-streams and
get-log-events. No writes, no curl and no REL files.
TEST RESULTS: none
VALIDATION RESULTS:
- Times are 18:46Z.
- evidence: 1/1/0, `COMPLETED`, `:2`, image sha256:7bb8a9b5...b75f. Target 10.72.6.167
  `healthy`. HEALTHY.
- worker: 1/1/0, `COMPLETED`, `:2`, image 7bb8a9b5...b75f; it has no target group. RUNNING.
- query: 1/0/0, `IN_PROGRESS`, `:2`, image 7bb8a9b5...b75f, 1 failed task. Both tasks
  (d28874ce, 5e2840c3) stopped with `EssentialContainerExited`, exit 1. Target 10.72.13.45
  `draining` (`Target.DeregistrationInProgress`). NOT HEALTHY.
- query log, both tasks, the whole stream (2 lines):
  `{"event":"graph_replay_scope","replayScope":"Full"}` then
  `The approved graph publication could not be verified.`
  The replay never started loading: the task fails at the verification step.
- graph: 1/0/1, `IN_PROGRESS`, `:2`, image 7bb8a9b5...b75f, 2 failed tasks. Tasks 80470c65
  and cbc5049a exited 1 (`EssentialContainerExited`). The target group has no targets. NOT
  HEALTHY.
- graph log, both tasks, the whole stream: `Invalid SCHOLARCHAIN_API_CONFIG.`
- ALB `scholarchain-course-runtime` is `active`.
ASSUMPTIONS: none
RISKS: query and graph are crash-looping, and each restart costs Fargate start time. The ECS
circuit breaker may roll them back. Neptune, the NAT, the ALB and four services are running.
I changed nothing.
MANUAL ACTION REQUIRED: none from me. Both errors may tie to the binding mismatch the human
accepted.
BLOCKED-ON OWNER: incident-responder (diagnosis), then storage or service owners.
BLOCKED-ON EVIDENCE: query `The approved graph publication could not be verified.`; graph
`Invalid SCHOLARCHAIN_API_CONFIG.`
NEXT GATE: diagnosis, then a human decision on a fix release.
