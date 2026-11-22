# P07-T5 DynamoDB interface

The package is `scholarchain.storage.dynamodb`.
`DynamoPort` exposes `get`, `putIfAbsent` and `putIfRevision`.
`AwsDynamoPort` takes an injected `DynamoDbClient` and a map of physical table names.
It uses `pk` and `sk` string attributes, `payload` string, `revision` number, and an
optional numeric `expiresAt` attribute.
Reads are strongly consistent.
The underlying SDK client owns retries, timeouts, credentials, and its lifecycle.

`TableKey.runLedger(runId, entryId)` supports run-entry lookup.
`entityLink(sourceId, policyVersion)` supports source and policy lookup.
`querySession(queryId, entryId)` supports disposable per-query session records.
`evidenceBundle(queryId, bundleId)` supports evidence lookup within a query.
`artifact(artifactId, version)` supports versioned artifact lookup.
All use both partition and sort keys, supplied without string concatenation.
`DynamoStore.create` creates revision one conditionally and returns `Written`,
`Replayed` for byte-identical stored fields, or `Conflict`.
`replace` accepts a successor revision and expected prior revision.
It atomically compares revisions and distinguishes exact retry from conflict.
Only query sessions may include an expiry in epoch seconds.
The application supplies and validates serialized records, including their provenance.

`recordEmbeddingAttempt` stores one immutable run/vector/attempt entry with text hash,
model version, terminal status, optional failure, and nonempty source pointers.
`embeddingAttempt` retrieves it by those three identity fields.
`claimEmbedding` conditionally binds a vector key to the pair of text hash and model
version across runs, returning conflict for changed identity.
A successful claim alone does not prove vector ingestion completed.
Callers must consult recorded outcomes before skipping completed work.
Failure recording errors propagate to callers and must be retried by the caller.

P07-B5 parks AWS documentation access and verification of service limits.
No numeric service-size, batch, or rate assertions are embedded here.
Infrastructure must provision the five tables with `pk` and `sk`, configure TTL on the
query session table, and supply physical names and a least-privilege SDK client.
No runtime data is deleted by this adapter.
