HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: COMPLETE
OWNER: deploy-engineer
WORK ORDER: P15-D-READ2, read-only reads of the query config, the loader and the query role.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: read-only `aws ecs` describe-task-definition, list-tasks and describe-tasks;
`aws logs get-log-events`; `aws iam` list-role-policies, list-attached-role-policies,
get-policy, get-policy-version and get-role-policy; `aws s3api get-bucket-encryption`.
TEST RESULTS: none
VALIDATION RESULTS:
- Query task definition `:2`: role `scholarchain-course-ecs-query`. The only secret-backed
  variable is `SCHOLARCHAIN_API_CONFIG`, named only.
- Plain environment: `SCHOLARCHAIN_GRAPH_REPLAY_SCOPE=full` and
  `SCHOLARCHAIN_RAG_BUCKET=...-graph`.
- `SCHOLARCHAIN_GRAPH_CONFIG` (version 1, tenant `course`): `snapshotId`
  `snapshot:dblp:2026-11-01`, `runId` `run:c328ffc9a8715ef1457d82ae4bd7c4fb`, `metricVersion`
  `temporal-coauthorship-v1`, years 1989 to 2026, `additionalWindows` `[]`.
- Its `manifestUri` is `s3://...-graph/pipeline-work/p15-spark-100k-2/spark/run_id=c328ffc9.../window=1989-2026/_load-manifests.ndjson`,
  with `manifestSha256` `sha256:9f2059e3...8fee`.
- There is no `defaultView`, `publicationUri` or `publicationSha256` field.
- Loader task 0d1e6718 (`neptune-loader:2`): `STOPPED`, `EssentialContainerExited`, exit 4,
  12:51:15 to 12:55:31 -06:00.
- Its only log line: `outcome` `held-unknown`; runId c328ffc9; clusterResourceId
  cluster-6U7NUCR4HNG6LV22LBQAUYJ3EY; `publicationIndexHash` sha256:fef2f9bc...4853;
  `loadManifestsHash` sha256:9f2059e3...8fee, equal to the query's `manifestSha256`.
- Query role S3 access (`scholarchain-course-runtime-data` v2): `s3:GetObject` only, on named
  keys under the prefix. Those are `_SUCCESS`, `_load-manifests.ndjson`,
  `_publication-index.ndjson`, `_run-manifest.json`, `replay/{dynamodb,graph,runtime-metrics,runtime-researchers}/part-*`
  and `texts/*.txt`(`.sources.json`).
- There is no `s3:ListBucket` and no other S3 statement. The bucket uses AES256, so no KMS
  grant is needed.
- So the prefix is readable only for those keys. A list, or any other key under it, is
  denied.
ASSUMPTIONS: none
RISKS: none from these reads; I changed nothing.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: incident-responder compares what the query verifier reads or lists with that
GetObject-only grant, together with the loader `held-unknown` outcome.
