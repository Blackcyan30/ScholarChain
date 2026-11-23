# Phase 15 Scala storage adapter integration

P08-G2 exercises the real Scala adapters on disposable fixtures.
The live run requires the approved Phase 15 profile, environment, and cost sign-off.
The suite is discovered only in the `AwsIntegration` configuration.
Ordinary `sbt check` and `sbt test` stay offline even if the environment contains the
JVM opt-in, profile, and fixture variables.
In `AwsIntegration`, all four live cases also require `-Dscholarchain.aws.it.live=phase15`
and a nonblank `SCHOLARCHAIN_AWS_IT_PROFILE`.
When either is absent, the four cases are ignored without creating clients or
resolving credentials.

## Skipped local check

```sh
source toolchain/env.sh
sbt check
phase15_suite=scholarchain.contracts.AwsStorageIntegrationSuite
env -u SCHOLARCHAIN_AWS_IT_PROFILE sbt -Dscholarchain.aws.it.live=phase15 \
  "contractTests / AwsIntegration / testOnly $phase15_suite"
```

The dedicated invocation without a profile passes the offline wire fixture check and
ignores the four live cases.

## Approved Phase 15 run

Run on a host that can reach the Neptune writer endpoint over HTTPS.
The AWS SDK uses only the explicitly named profile for credentials.
Use an approved named profile with valid session credentials and no endpoint overrides
or credential processes.
Pass the JVM property only to the dedicated `testOnly` command below.
Keep it out of persistent JVM options, `.jvmopts`, and interactive sbt sessions.
Keep credentials outside the repository.

Pre-provision exclusively owned fixture resources in `us-east-2`.
The suite fails before client creation unless all these variables validate.

- `SCHOLARCHAIN_AWS_IT_PROFILE` selects the approved named AWS SDK profile.
- `SCHOLARCHAIN_AWS_IT_DISPOSABLE` must be `phase15` after cost and environment approval.
- `SCHOLARCHAIN_AWS_IT_S3_BUCKET` names the disposable ordinary S3 bucket.
- `SCHOLARCHAIN_AWS_IT_VECTOR_BUCKET` names the disposable vector bucket.
- `SCHOLARCHAIN_AWS_IT_DYNAMO_PREFIX` names the prefix for the fixture tables.
  It ends with `-`.
- `SCHOLARCHAIN_AWS_IT_NEPTUNE_HOST` names the dedicated cluster writer in `us-east-2`.
- `SCHOLARCHAIN_AWS_IT_NEPTUNE_LOADER_ROLE` is the approved IAM role ARN for S3 reads.

Both bucket names, the DynamoDB prefix, and the Neptune hostname start with
`scholarchain-it-`.

The DynamoDB names append `RunLedger`, `EntityLinkCache`, `QuerySession`,
`EvidenceBundle` and `ArtifactRegistry` to the supplied prefix.
The suite uses the `QuerySession` and `RunLedger` tables, with string `pk` and `sk`.
The vector bucket needs a pre-existing `paper-abstract-v1` index with two dimensions.
Run with no competing writers, and use a fixture-scoped IAM policy for the named
resources.
Allow S3 conditional put, get, head, and deletion of exact object versions, DynamoDB
conditional put and delete plus consistent get, and S3 Vectors put, get and delete.
Neptune requires read and exact-ID mutation, loader start/status/cancel, access to the
S3 VPC endpoint, and the approved S3 loader role.
The suite creates no buckets, indexes, tables, or clusters.

```sh
source toolchain/env.sh
phase15_suite=scholarchain.contracts.AwsStorageIntegrationSuite
SCHOLARCHAIN_AWS_IT_PROFILE="$SCHOLARCHAIN_APPROVED_PROFILE" \
  SCHOLARCHAIN_AWS_IT_DISPOSABLE=phase15 \
  sbt -Dscholarchain.aws.it.live=phase15 \
  "contractTests / AwsIntegration / testOnly $phase15_suite"
```

Set the other fixture variables listed above from the approved environment first.
Run only this suite during the bounded live exercise.

## Bounds and cleanup

Each service operation has one SDK attempt, a four-second attempt timeout, and a
five-second call timeout.
The conservative bounds, including cleanup, are five ordinary S3 facade operations,
six DynamoDB facade operations, nine storage operations for the vector test, and
34 storage operations for the Neptune test.
Each fixture object is at most 8 KiB and its readback uses the bounded S3 reader.
The vector writes a single two-float item with a 1 KiB metadata cap, and readback asks
for exactly its key, data, and metadata.
Neptune submits one two-vertex, one-edge manifest covering two verified CSVs.
The test verifies the CSV byte lengths and hashes in S3 and claims the submission
with a DynamoDB-backed fixture ledger.
It polls eight times at most and, when still unresolved and a load ID is known,
expects at most one cancel and four additional status requests.

Each live test uses a generated UUID, printed as the fixture token, to isolate its data.
The suite cleans matching S3 object versions, conditional DynamoDB rows, its verified
vector key, and its exact Neptune relationship and node IDs with matching names.
If vector cleanup is unresolved, the test fails and preserves the source object.
Use the vector bucket, index, key and source URI in the failure to reconcile that
fixture before deleting its source.
If a Neptune response is ambiguous and the job cannot be confirmed terminal within
the bounds, the test fails and preserves its loader inputs and ledger for recovery.
Use the emitted fixture token and the approved Phase 15 runbook to reconcile that
specific load before deleting the fixtures.
Use an expiration policy on the dedicated S3 fixture bucket as a fallback.
No test performs a resource-wide cleanup.

Neptune documents [loader status values] and [loader cancellation].

[loader status values]:
  https://docs.aws.amazon.com/neptune/latest/userguide/loader-message.html
[loader cancellation]:
  https://docs.aws.amazon.com/neptune/latest/userguide/load-api-reference-cancel.html
