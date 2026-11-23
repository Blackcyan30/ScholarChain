# P08-T3 phase gate repair

`VectorStore.dimension: Int` exposes the configured vector dimension.
The Phase 8 embedding worker requires `modelId@revision#dimensions`, with the same
model and revision token rules as `EmbeddingModelVersion` in the rag module.
The positive decimal dimension must equal `VectorStore.dimension` before any claim.
The generic `VectorStore` accepts its existing model version values.

`VectorStore.write` attaches a safely derived vector key to a rejected input when its
semantic document and key material are valid.
The worker assigns a rejection only to its matching key.
A result with no matching outcome remains unknown.
