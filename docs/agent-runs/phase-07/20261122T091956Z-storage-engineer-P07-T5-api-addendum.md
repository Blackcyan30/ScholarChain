# P07-T5 DynamoDB embedding ledger repair

This amends `20261122T091234Z-storage-engineer-P07-T5-api.md`.
The caller first calls `claimEmbedding(vectorKey, textHash, modelVersion)`.
Claims are immutable and stored under the artifact key `(vectorKey, embedding)`.
`recordEmbeddingAttempt(entry)` checks the strongly consistent claim before writing.
An absent or mismatched claim returns `Conflict`.
Attempt status is `SUCCEEDED`, `FAILED`, or `UNKNOWN`.
Both failure and unknown require a nonblank failure detail.
The source pointers must be nonempty and distinct.
`embeddingAttempt(runId, vectorKey, attempt)` validates row identity, claim, status,
source pointers, revision, expiry and payload before returning it.
Corrupt rows raise `IllegalStateException`.

`markEmbeddingPublished(runId, vectorKey, attempt)` accepts only a recorded successful
attempt and creates an immutable publication marker after the caller verifies the write.
It returns `Replayed` when an existing validated marker identifies the same text hash
and model version, even when another run recorded that success.
Unknown or failed attempts cannot create a marker.
`publishedEmbedding(vectorKey)` checks the marker, its successful attempt, and the
current immutable claim before returning the original `EmbeddingAttempt`.
Callers can use that result for durable completed-work deduplication.
Generic create and replace reject the reserved embedding keys.
`DynamoPort.get` implementations must provide strongly consistent reads.
The consumer performs work claims and actual vector write verification in phase 8.
