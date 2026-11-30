HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: COMPLETE
OWNER: deploy-engineer
WORK ORDER: P15-D-READ3, a read-only check of whether graph recovered after the api-config
change at 12:57 CST.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: read-only `aws ecs` describe-services, list-tasks and describe-tasks;
`aws elbv2 describe-target-health`; `aws logs` describe-log-streams and get-log-events.
TEST RESULTS: none
VALIDATION RESULTS:
- Read at 19:11Z (13:11 CST).
- graph: desired 1, running 0, pending 0; deployment `FAILED`, failedTasks 3. Last event at
  12:49:12 CST (target deregistered). No running task, and the target group has no targets.
- Graph tasks: 80470c65 (started 12:44:12, stopped 12:44:39), cbc5049a (stopped 12:46:20),
  cb6e3dc1 (stopped 12:47:55) and de4086f6 (stopped 12:49:32). All exited 1, and all stopped
  before 12:57.
- Graph log, newest stream de4086f6 (18:48:22Z = 12:48 CST), the whole stream:
  `Invalid SCHOLARCHAIN_API_CONFIG.`
- query: desired 1, running 0, pending 0; deployment `FAILED`, failedTasks 3, last event
  12:49:18 CST. Its newest log line, task 65e16d18 at 18:48:33Z:
  `The approved graph publication could not be verified.`
- Verdict: graph did not recover. It is not crash-looping now either. The ECS deployment
  circuit breaker marked both deployments `FAILED` at about 12:49, and no task has started
  since. So the 12:57 secret version 1c203bfa has never been read by any task.
ASSUMPTIONS: none
RISKS: graph and query stay at 0 running until a new deployment starts. I made no writes.
MANUAL ACTION REQUIRED: the human runs a forced new deployment for graph (and for query once
its verification fault is fixed), e.g. `aws ecs update-service --cluster
scholarchain-course-runtime --service graph --force-new-deployment`. This is a write, so it
is the human's call.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: the human's forced redeploy, then a fresh read-only readiness check.
