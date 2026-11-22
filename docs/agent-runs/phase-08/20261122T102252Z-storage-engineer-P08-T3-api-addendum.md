# P08-T3 API repair round 2

This amends the earlier P08-T3 API attachments.

`VectorKey.derive(documentId, textHash, modelVersion, textS3Uri)` remains the Phase 7
legacy key formula.
`VectorKey.deriveCurrent(documentId, textHash, modelVersion, textS3Uri,
windowStartYear, windowEndYear)` is the window-aware formula for new writes.
Current vector metadata carries `vectorSchemaVersion = "2"` and the required
`sourcePointersHash`.
Generic query validation accepts schema-less Phase 7 records using the legacy key.
An unversioned hit carrying a source-pointer hash is rejected.
Version 2 requires a valid source-pointer hash and a matching current key.

`VectorStore.query` accepts equality filters on `vectorSchemaVersion` and
`embeddingModel` when each is enabled in `VectorPolicy.filterFields`.
This lets the retrieval caller select current metadata and the requested model before
the vector query's `topK` is applied.
Current writes populate the entity's identity selector even when that field is not
enabled as a query filter.
Collaboration path documents do not carry endpoint IDs in their core record.

The worker bounds and sanitizes failure details.
A confirmed identical terminal DynamoDB transition is accepted as replay.
Checked I/O exceptions from a vector port are reported as unknown for the affected
batch without discarding acknowledged earlier batches.
The five index names are unchanged.
