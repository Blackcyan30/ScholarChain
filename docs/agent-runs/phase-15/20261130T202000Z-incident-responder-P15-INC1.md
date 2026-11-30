HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier, per work order)

STATUS: BLOCKED-ON
OWNER: incident-responder
WORK ORDER: P15-INC1, read-only diagnosis of the query and graph crash loops at Z2 (950e631).
FILES CREATED: docs/agent-runs/inbox/20261130T202000Z-incident-responder-P15-INC1-diagnosis.md
FILES MODIFIED: none
COMMANDS RUN: aws ecs list-task-definitions, list-services, describe-services, describe-task-definition, list-tasks; aws logs describe-log-streams; aws s3api list-objects-v2; aws iam list-role-policies, list-attached-role-policies; local shasum and python3 -B on experiments/p15-spark-100k-2/raw.
TEST RESULTS: none
VALIDATION RESULTS:
- Graph: ServiceConfig.scala:167, the shared secret has no `graphCursorKey` (setup template lacks it). The loader will not fix it. Fix: the human adds a 64-hex `graphCursorKey` to the secret.
- Query: ProductionRuntime.scala:128-131, `BoundedGraphReaders.load` on the S3 Spark export fails in about 3 s. The code drops the reason. The loader will not fix it. Manifest hash, marker, snapshot, window and budgets are ruled out. Left: an S3 read error or a content check. Fix: service-engineer logs the `QueryIssue` reason.
- Worker and ingestion do not depend on query or graph.
- Details: the diagnosis file.
ASSUMPTIONS: The template matches the live secret. I could not confirm it because DescribeSecret was denied.
RISKS: I did no recovery and wrote no incident file under docs/incidents (the work order said report only). Query and graph are still crash-looping.
MANUAL ACTION REQUIRED: Human: add `graphCursorKey` to the secret. Optional: head-object checks as the query role (diagnosis file).
BLOCKED-ON OWNER: human (secret); service-engineer (query reason logging)
BLOCKED-ON EVIDENCE: AccessDenied for my role on secretsmanager:DescribeSecret, logs:GetLogEvents, logs:FilterLogEvents, iam:GetPolicy, s3:GetEncryptionConfiguration; s3 cp "(403) when calling the HeadObject operation: Forbidden".
NEXT GATE: the human decides on the secret edit and a query fix release.
