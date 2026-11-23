# P07-T6 vector API

`VectorIndex` enumerates the five specified v1 indexes and their document types.
`VectorPolicy(batchSize, metadataBytes, dimension, maxAttempts, filterFields)` has
explicit positive caller-supplied limits and an explicit allowed filter field set.
These are project-side controls whose values require service documentation at P07-B5.

`VectorInput` contains a validated core `SemanticDocument`, embedding model version,
float vector, and additional compact string metadata.
`VectorKey.derive(documentId, textHash, modelVersion)` produces a SHA-256 key using
length-prefixed UTF-8 inputs.
The key binds content and model identity.
The writer validates semantic type, provenance, S3 text pointer, dimensions, finite
floats, allowed additional fields, and encoded metadata size.
Metadata carries document type, entity ID, inclusive window endpoints, text URI,
text hash, model version, run ID, source and any available policy or prompt version.
Source text is never stored in vector metadata.

`VectorStore.write` rejects malformed records, collapses identical keys in a batch,
rejects conflicting records sharing a key, splits batches by the configured size,
and returns successful keys and rejected keys with reason and attempt count.
It retries explicitly classified transient port failures up to `maxAttempts`.
`VectorStore.query` validates dimensions, finite floats, positive `topK`, and
caller-enabled string equality filter fields.
`VectorPort` supports bucket creation, index creation, writes and queries.
`AwsVectorPort` implements the port through an injected AWS SDK v2 S3VectorsClient.

The AWS SDK PutVectors request type has no conditional-write member.
The key guarantees different source text hashes or model versions derive different
keys, apart from cryptographic collision.
The write does not detect changes to vector values or metadata across calls with the
same content key, and replay sends the vector again.
Phase 8 needs a conditional ledger and concurrency recovery for stricter guarantees.
An interrupted retry can leave a successful write unacknowledged.

P07-B5 remains open.
Service maximums, supported filter operators, current metadata restrictions, request
byte limits, and actual AWS retry semantics require documentation and live validation.
Numeric year range filters, a `topK` cap, request byte caps, delayed backoff and direct
SDK request-shape tests are not implemented.
`AwsVectorPort` currently reads only the first query response page.
These limitations require review before relying on the adapter.
