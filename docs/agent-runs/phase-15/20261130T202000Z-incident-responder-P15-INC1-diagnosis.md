# P15-INC1 diagnosis detail (companion of 20261130T202000Z-incident-responder-P15-INC1.md)

Read-only, 18:46Z to 18:52Z AWS time; no AWS or repo writes besides these two inbox files.

## Graph: `Invalid SCHOLARCHAIN_API_CONFIG.` (needs a secret change, not the loader)

- Graph, query and evidence `:2` all read the same secret `scholarchain/course/api-config`
  (`secrets` in each task definition).
- Query gets past `http()` with that secret (it fails later, on the publication), so the JSON,
  `version`, `dynamoTables`, `authorization` and the `graph-node`/`graph-neighbors` grants parse.
- The only graph-only path left to `InvalidApiConfig` is
  `ServiceConfig.scala:167` `key <- api.graphCursorKey.toRight(InvalidApiConfig)`.
- The setup template the human used (Obsidian brief 2026-11-29 0345, section 3c, line 136)
  has no `graphCursorKey` field.
- Cause: the secret lacks `graphCursorKey` (64 lowercase hex, `ServiceConfig.scala:330-333`).
- Not confirmed against the live secret: `secretsmanager:DescribeSecret` was denied to the MCP
  read-only role, and the value must not be read anyway.
- Smallest fix (human, secret owner): add `"graphCursorKey":"<64 lowercase hex, 32 random
  bytes>"` to the secret JSON as a new version.
  Evidence and query accept the extra key (`ServiceConfig.scala:326`).
  ECS resolves the secret at task start, so the next crash-loop restart picks it up; no
  Terraform or image change.
- After that, graph starts, but its `/readyz` probes Neptune
  (`ProductionGraph.scala:16-20`), so graph is ready only once the loader has loaded data.

## Query: `The approved graph publication could not be verified.` (not fixed by the loader)

- Path: `ProductionRuntime.scala:128-131` calls `BoundedGraphReaders.load` on the Spark export in
  S3 and maps any `Left` to `InvalidPublication`, discarding the reason; then
  `ProductionRuntime.scala:88-90` prints the generic message.
- Query never reads ArtifactRegistry, the loader receipt or Neptune at startup. It reads only
  `s3://...-graph/pipeline-work/p15-spark-100k-2/spark/run_id=c328.../window=1989-2026/`.
  So the loader run will not change it.
- Each stream lasts about 3.2 s from first to last event (e.g. stream 65e16d18:
  1796064510449 to 1796064513620), far under the 8 min `LoadDeadline` and the 5 s per-object
  timeout. That points to a fast, deterministic failure.
- Ruled out (from the local copies in `experiments/p15-spark-100k-2/raw/` and the S3 listing):
  - Manifest hash: local `_load-manifests.ndjson` (242772 B, same size as S3) hashes to
    `9f2059e3...8fee`, equal to the task definition's `manifestSha256`.
  - `_SUCCESS` equals the recorded index sha256 `fef2f9bc...4853`.
  - Run manifest: runId, `snapshot:dblp:2026-11-01` and window 1989-2026 match the config.
  - Paths all match `validPath`; 220290 index rows < 400000; no duplicate manifest URIs.
  - Replay read: runtime-metrics 260 MB + dynamodb 634 MB + graph 1610 MB = 2.5 GB < 4 GiB;
    rows 3.83M < 5M; largest object 121 MB < 512 MiB.
- Left (could not narrow further read-only):
  1. An S3 `GetObject` error (IAM, KMS, or a missing key, which shows as 403 without
     `s3:ListBucket`); the MCP role could not read the IAM policy, the bucket encryption or the
     objects (all AccessDenied).
  2. A content check on index rows or the first runtime-metrics shard, e.g. `inScope`
     (`CollaborationMetrics.scala:130-132`) or a row validator.
- The specific `QueryIssue` text is lost at `ProductionRuntime.scala:130-131`, and CloudWatch
  `GetLogEvents`/`FilterLogEvents` were denied to the MCP role.
- `metrics-only` will probably not help: it still reads the index, manifests, run manifest and
  runtime-metrics, which is where a 3 s failure must be.
- Smallest change (service-engineer): log the `QueryIssue` reason (a fixed text, no secret)
  before throwing `InvalidPublication` at `ProductionRuntime.scala:130-131`, with a feature
  test; rebuild and redeploy query; the next start names the failing check.
  Faster read-only alternative (human, `scholarchain-project`): run as the query task role
  `aws s3api head-object` on `_SUCCESS`, `_publication-index.ndjson`, `_run-manifest.json`
  and `replay/runtime-metrics/part-00000` to rule out item 1.

## Dependencies

- Worker: config needs only the queue, the tables and vectors (`ServiceConfig.scala:220-234`);
  it consumes SQS and writes DynamoDB and S3 Vectors. It does not depend on query or graph.
- Ingestion and the Neptune loader (separate task definition `neptune-loader:2`) do not call
  query or graph.
- Only smoke and the demo need query and graph healthy; the query smoke also waits for the
  verified load.
