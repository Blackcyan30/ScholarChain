# P08-T3 embedding API

`scholarchain.storage.embeddings.Embedder` exposes `modelVersion: String` and
`embed(normalizedText: String): Vector[Float]`.
The caller provides a version string including model and revision.
The worker sends NFC-normalized text to the embedder.

`BoundedTextReader.get(bucket, key, maxBytes): Option[StoredObject]` provides a bounded
read seam shared with retrieval.
`S3BoundedTextReader(client)` streams at most the requested bound plus one byte and
validates the stored SHA-256 and source metadata.
The caller supplies an SDK client.
The worker also checks the core NFC text hash and source references.

`EmbeddingBatch(objects, reader, ledger, vectors, embedder, allowedBuckets, limits)`
accepts `BatchLimits(maxJobs, maxTextBytes, maxAttempts)` with positive values.
`EmbeddingManifest(runId, jobs)` validates that document run IDs match the manifest.
`run(manifest)` returns one `JobResult(key, status, detail)` per input in order.
Statuses are `Published`, `Skipped`, `Failed`, `Unknown`, `InProgress` and `Conflict`.
`runLoadManifest(manifest, maxManifestBytes)` reads a bounded S3 object containing
UTF-8 NDJSON of versioned `SemanticDocument` wire envelopes.
It checks destination, artifact hash, sources, count and run IDs before any work.
NDJSON jobs have empty additional selectors.
`storeText(document, path, text)` writes NFC source bytes to the document pointer.

The worker groups prepared work by index and submits it to `VectorStore` in batches.
VectorStore applies caller-supplied count and logical byte bounds.
The DynamoDB artifact key `(vector key, embedding-work-v1)` stores the conditional
work state and cumulative attempt number.
`FAILED` work is retryable through a new revision, up to `maxAttempts`.
An in-progress or unknown reservation is quarantined until reconciliation.
`EmbeddingAttempt` records terminal status, hash, model, run, failure and sources.
A successful vector acknowledgment is followed by a recorded attempt and publication.
A ledger error after a possible vector write returns `Unknown` and leaves the
reservation for reconciliation.

The vector key binds document ID, text hash, model version and S3 pointer.
Consequently a pointer change creates a different key even when text and model match.
No production Bedrock adapter or unknown-outcome reconciliation implementation exists.
Live vector limits and Bedrock remain parked under P07-B5 and P08-B2.
