# Private Neptune load command

Run `java -jar /opt/scholarchain/app.jar neptune-load` once per advance.
The existing image entry point accepts ECS command `["neptune-load"]`.
The command binds no socket and needs no API secret.
Its task role uses the ECS container credential provider.

## Deployment input

Set `AWS_REGION=us-east-2` and `SCHOLARCHAIN_NEPTUNE_LOAD_CONFIG`.
The latter is a strict JSON object of at most 8,192 UTF-8 bytes.
It requires exactly these keys, with no duplicate keys at any depth.

| Key | Expected value |
| --- | --- |
| `version` | JSON number `1` |
| `accountId` | Twelve-digit approved AWS account |
| `clusterResourceId` | `cluster-` followed by 10 to 64 upper-case letters or digits |
| `writerEndpoint` | Approved bare Neptune writer DNS in `us-east-2` |
| `bulkRoleArn` | `arn:aws:iam::<accountId>:role/<name-or-path>` |
| `dynamoTables` | The exact existing runtime table name map |
| `runId` | Approved Spark run ID, `run:<32 lower-case hexadecimal digits>` |
| `exportUri` | Approved S3 export root ending `run_id=<digest>/window=YYYY-YYYY` |
| `publicationIndexHash` | Approved publication index digest, `sha256:<64 hex digits>` |
| `loadManifestsHash` | Approved load manifest digest in the same format |

The map contains `RunLedger`, `EntityLinkCache`, `QuerySession`, `EvidenceBundle`,
and `ArtifactRegistry` with distinct physical names.
Only `ArtifactRegistry` is used by the loader.
Provide the exact export URI without a trailing slash.
The two checksums use lower-case hexadecimal digits.
The loader sends HTTPS to the configured writer on port 8182 and to the regional S3
and DynamoDB endpoints.
The object reads and inventory operation include S3's expected bucket owner.

The launch caller verifies the signed release and Spark receipts and verifies the
account, writer DNS, and cluster resource ID against the approved deployment.
The task role grants Neptune's start and status actions on that exact cluster.
It allows S3 inventory and reads only for the pinned export and KMS if applicable.
That prefix must stay frozen against writes or deletes until the load finishes.
See [the verified storage facade][storage] for file selections and role separation.

The only DynamoDB actions are strongly consistent `GetItem` and conditional `PutItem`
on `arn:aws:dynamodb:us-east-2:<accountId>:table/<ArtifactRegistry-name>`.
Filter `dynamodb:LeadingKeys` to `neptune:<accountId>:us-east-2:<clusterResourceId>:*`.
The suffix is SHA-256 of the dedicated CSV URI hostname plus its decoded path,
including the terminal slash, and the sort key is `neptune-load-submission-v1`.

Local package verification alone uses `SCHOLARCHAIN_NEPTUNE_LOAD_FIXTURE_ENDPOINT`.
It accepts only `http://127.0.0.1:<port>` with no ECS credential variables present.
Use the dedicated task role and omit the fixture setting for deployment.

## Receipt and exit codes

The process prints one JSON object to stdout with `schemaVersion: 1` and `outcome`.
Each advance has a 35-second wall deadline and a single four-second SDK attempt per
operation, with a three-second attempt limit inside that API call bound.
Let the caller enforce its separately approved polling deadline.

| Exit | Outcome | Caller action |
| --- | --- | --- |
| `0` | `verified` | Verify the pins and archive the receipt before serving the graph. |
| `3` | `pending` | Wait, then advance with the exact same pins within the deadline. |
| `4` | `rejected`, `held-in-progress`, `held-unknown`, or `held-conflict` | Stop. |
| `1` | `invalid-config`, `failed`, `timed-out`, or `interrupted` | Stop. |

Verified, pending, rejected and held receipts include `runId`, `exportUri`,
`clusterResourceId`, `publicationIndexHash`, and `loadManifestsHash`.
Verified, pending and rejected receipts also include `loadId` and `loadStatus`.
Only a verified receipt includes `sourceUri` and `approvedRows`.
The verified receipt includes `counters` with `totalRecords`, `totalDuplicates`,
`parsingErrors`, `datatypeMismatchErrors` and `insertErrors`.
A rejected completed load can also include these counters.
Invalid or unexpected failures have only the schema version and the fixed outcome.

After a crash or unclear response, a later operator may reconcile the same signed
pins and durable row.
Do not delete the row to retry an ambiguous submission.

[storage]: 20261125T000023Z-storage-engineer-P14-NEPTUNE-BINDING-api.md
