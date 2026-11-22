# P08-T3 API repair

This amends `20261122T100252Z-storage-engineer-P08-T3-api.md`.
`EmbeddingBatch.workIdentity(document, model)` includes vector bucket and index,
document type, entity, inclusive window, ordinal, text hash and model version.
Source version and text pointer do not change this work identity.
The pointer-bound vector key remains the stored vector key.
Publication records preserve that actual key, and a skip returns the original key.

`EmbeddingAttempt` adds `portAttempts: Int = 0` and `storedVectorKey: String = ""`.
`VectorWriteResult` adds per-key `attempts: Map[String, Int]`.
Recorded terminal failures and successes recover when the work-state update was
interrupted.
An unresolved in-progress or unknown operation remains quarantined.

`VectorProvenance.sourcePointersHash(sources: Vector[String]): String` hashes the
sorted, UTF-8 length-prefixed distinct source strings using SHA-256.
Vector metadata requires the resulting `sourcePointersHash`.
Existing hits without this field are rejected and need migration or a compatibility
decision if an older index is retained.
The `embeddingModel` equality filter is permitted when caller configuration enables it.
`VectorStore.bucket` and `supportsFilter(field)` expose configuration to the worker.
The NDJSON entry point derives identity selectors when enabled.
The core path document does not contain its endpoints, so it cannot derive path-end
selectors from NDJSON alone.

`S3BoundedTextReader` aborts the SDK response if the read does not reach EOF within
the configured bound.
The worker continues to verify authoritative text, hash and source references before
embedding.
P07-B5, P08-B1 and P08-B2 remain parked.
