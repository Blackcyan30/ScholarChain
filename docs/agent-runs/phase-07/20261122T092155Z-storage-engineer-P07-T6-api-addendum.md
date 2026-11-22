# P07-T6 vector API repair

This amends `20261122T091323Z-storage-engineer-P07-T6-api.md`.

`VectorKey.derive(documentId, textHash, modelVersion, textS3Uri)` hashes four
length-prefixed UTF-8 fields in that order under SHA-256.
The pointer is therefore part of vector identity.
The function rejects malformed UTF-16 in the ID, model and pointer.
The hash and its fields must still be checked by consumers against authoritative text.

`VectorPolicy(batchSize, metadataBytes, dimension, maxAttempts, maxTopK,
maxRequestBytes, filterFields)` takes positive values supplied by the caller.
The request budget measures UTF-8 JSON for the logical vector array.
It does not count SDK request envelopes or prove a service request limit.
P07-B5 keeps all AWS limits and supported filter operators unverified.

Additional metadata is confined to a fixed set of researcher, community, topic,
institution, work, venue and path-endpoint ID fields.
The caller also enables each selected field in the policy.
The writer accepts stable IDs and stores years as numeric metadata.
Filters take typed `ujson.Value` values, with numeric year and string equality values.
Other filter fields are rejected even when enabled by the policy.

`VectorWriteResult` has `written`, `rejected` and `unknown` collections.
Local validation and byte-budget failures are rejected before submission.
A failed port call is unknown, including an exhausted transient retry, because a
partial or completed write might have occurred.
Each unknown result includes the key and attempt count for Phase 8 ledger recovery.
Cross-run conditional reservation and replay reconciliation remain Phase 8 work.

`VectorQueryResult` separates `matches` from `rejected` query hits.
The AWS port checks required metadata, index type, numeric ordered years and a valid
S3 text URI per hit.
A malformed hit is recorded and does not discard other hits in the response.
The port still reads the first query response page only.
No service-specific retry backoff or validated AWS quota is supplied by this change.
