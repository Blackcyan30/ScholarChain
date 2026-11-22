# AWS storage and embedding limits

Documentation checked on 2026-11-22 through the AWS documentation MCP server.
Limits and quotas can change with the service and the target account.
The live account and its deployment settings were not queried.

## S3 Vectors

AWS documents 1 to 4,096 dimensions, at most 500 vectors per `PutVectors` request,
and a 20 MiB maximum request payload.
It documents a maximum of 10,000 `topK` results per query and 100 results per page.
For CLASSIC indexes it lists 40 KB of total metadata and 2 KB of filterable metadata
per vector, while ENHANCED indexes allow 100 KB total and 40 KB filterable metadata.
The same page lists 50 metadata keys per vector and at most 2 KB per filterable string.
It lists up to 1,000 combined put and delete requests per second and 2,500 vectors
inserted or deleted per second per index, and 140 MBps throughput.
[S3 Vectors limitations](
https://docs.aws.amazon.com/AmazonS3/latest/userguide/s3-vectors-limitations.html)

`VectorPolicy` supplies `batchSize`, `metadataBytes`, `dimension`, `maxAttempts`,
`maxTopK` and `maxRequestBytes` at construction.
The constructor currently requires positive values, but does not clamp them to AWS
limits or select an index class.
It bounds the logical JSON vector array, while the SDK request envelope adds bytes.
The repository's small test policies are examples, not deployment settings.
The Phase 7 vector contract test uses batch 2, metadata 1,024 bytes, dimension 2,
two attempts, topK 3 and a 4,096-byte logical request budget.
The Phase 8 local integration contract uses batch 3, metadata 2,048 bytes, dimension 2,
two attempts, topK 3 and an 8,192-byte logical request budget.
These examples are below the listed batch, dimension and topK limits, but do not
establish a deployed index class or SDK-envelope size.
`AwsVectorPort.query` issues one request and does not follow the response `nextToken`.
The deployment should cap topK at 100 until pagination is implemented and validated.
The writer retries within the supplied attempt bound but has no per-second rate limiter.
Phase 15 needs deployment bounds, request-envelope measurement and pacing checked
against the selected index class and account limits before cloud execution.

## Neptune

Neptune allows up to 64 queued bulk jobs only when `queueRequest` is `TRUE`.
The flag defaults to `FALSE`, in which case another running job makes a new load fail.
The loader retains the most recent 1,024 jobs and up to 10,000 error details per job.
The S3 source and Neptune cluster must be in the same Region.
[Loader command](
https://docs.aws.amazon.com/neptune/latest/userguide/load-api-reference-load.html)
[Neptune limits](https://docs.aws.amazon.com/neptune/latest/userguide/limits.html)

The current adapter specifies CSV and `failOnError` and does not set `queueRequest`.
The documented default therefore applies unless the submitted request changes.
The loader is non-ACID and stopped loads can leave previously loaded data in place.
The Gremlin CSV rules require `~id` for vertices and `~id`, `~from`, and `~to` for
edges, with typed property headers.
G4 owns the hand-checked CSV sample and format test.
[Gremlin CSV format](
https://docs.aws.amazon.com/neptune/latest/userguide/bulk-load-tutorial-format-gremlin.md)

## DynamoDB

DynamoDB documents a 400 KiB maximum item size including attribute names and values.
Partition keys are 1 to 2,048 bytes and sort keys are 1 to 1,024 bytes.
[DynamoDB constraints](
https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/Constraints.html)

The current adapter uses single conditional writes and strongly consistent reads.
Its local key validation requires nonblank keys but does not enforce those byte limits.
Actual item and key sizes must be checked before a live load.
Capacity, throughput, throttling and account-specific quotas remain unverified.

## Bedrock Titan Text Embeddings V2

AWS documents up to 8,192 tokens or 50,000 characters per nonempty input.
The output dimensions are 1,024 by default, or 512 or 256 when selected.
Embedding model quotas are measured in requests per minute.
The applicable account and Region RPM quota has not been checked.
[Titan embedding models](
https://docs.aws.amazon.com/bedrock/latest/userguide/titan-embedding-models.html)

The in-progress G3 adapter supplies a model ID, dimension, input byte bound and retry
limits through configuration.
Its source defaults are not evidence of an active deployment or a confirmed quota.
The adapter's byte bound and AWS's token bound measure different quantities.
The service remains the authority for the token limit.

## Retry configuration

AWS SDK for Java v2 standard retry defaults allow three total attempts for ordinary
clients, while DynamoDB standard and adaptive defaults allow four total attempts.
Profiles, environment variables, JVM properties or client overrides can change them.
The in-progress G3 Bedrock factory sets one SDK attempt and supplies a separate
bounded adapter retry loop, avoiding multiplication of SDK and adapter retries.
Injected SDK clients for other stores can have different effective retry settings.
The local vector retry bound counts port attempts, not necessarily every SDK attempt.
Phase 15 must verify deployed client retry settings and pace against service quotas.
[AWS SDK retry strategies](
https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/retry-strategy.html)
