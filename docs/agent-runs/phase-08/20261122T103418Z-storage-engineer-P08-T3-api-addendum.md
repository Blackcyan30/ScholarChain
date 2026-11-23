# P08-T3 API repair round 4

`VectorStore.validateSelectors(index, document, attributes): Unit` applies the same
selector and configured filter policy used by writes.
The embedding worker invokes it before claiming or reserving work.
Invalid explicit selectors return a definitive failure before embedding.

A transient vector submission records an ambiguous remote outcome.
If a later retry is definitively rejected, the batch remains unknown and records the
actual number of attempts.
The work reservation prevents automatic resubmission until reconciliation.
A later successful acknowledgment remains a successful batch.
