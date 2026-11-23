# P08-T3 API repair round 3

`RejectedVectorWrite` is a definitive failed submission from a vector port.
The SDK adapter maps its `NotFoundException` response to this type.
`VectorStore.write` records the attempted count and returns the affected keys in
`rejected`.
The ingestion worker records `FAILED`, permitting a bounded subsequent attempt.
Transient exhaustion and other uncertain failures stay `UNKNOWN`.

`EmbeddingAttempt.selectors: Map[String, String]` records selector bindings on a
successful publication.
The receipt includes the canonical entity selector and the optional supplied selectors.
A replay is skipped when every explicitly requested binding matches the receipt.
Missing or changed bindings produce `Conflict` with a reindex instruction.
Omitted optional bindings do not alter the published receipt.

`P08-B3` tags the pending real-service reconciliation test for unknown writes.
No live reconciliation behavior is claimed.
