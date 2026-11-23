# P07-T6 vector API repair round 2

This amends `20261122T092155Z-storage-engineer-P07-T6-api-addendum.md`.

Vector metadata now includes `documentId`.
`VectorMetadata` checks document and entity ID kinds, selector ID kinds, run ID,
source enum, hash, model and UTF-16, policy or prompt, ordered integer year window,
S3 pointer and a rederived key.
It requires a finite distance for query matches.
Both `AwsVectorPort.query` and `VectorStore.query` reject malformed hits individually.
Unknown metadata fields are rejected.
The SDK adapter handles an individual null hit as a rejection.

Query filters allow configured fields only.
Year values must be finite in-range integers.
Source and document type must match the core enums and selected index.
Selector values must match their researcher, topic, institution, work or venue kind.
Actual service-side filter support remains P07-B5.

`VectorStore.write` sorts unique keys and packs vectors into batches bounded by count
and logical UTF-8 JSON array size, counting array delimiters and commas.
It rejects individually oversized vectors and continues with other items.
The bound excludes the AWS SDK request envelope.
The port still reports uncertain network and submission failures as unknown.
The SDK query adapter still consumes only its first response page.
