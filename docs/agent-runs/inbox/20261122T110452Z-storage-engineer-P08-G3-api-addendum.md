# P08-G3 repair API

This corrects `20261122T105843Z-storage-engineer-P08-G3-api.md`.

`BedrockTitanEmbedder.create(builder, config)` preserves the supplied SDK builder's
override configuration while setting its retry strategy to one SDK attempt.
The returned embedder implements `AutoCloseable` and closes its owned SDK client once.
Callers configure timeouts on the supplied builder and close the embedder after use.
The adapter rejects use after close.

`Embedder.embedCounted(text, onAttempt)` invokes the callback once per provider call.
Its default implementation counts one call to an existing `embed` implementation.
The Bedrock implementation counts each SDK call, including a throttled attempt.
`EmbeddingAttempt.embeddingAttempts` records that count separately from vector
`portAttempts` in both successful and failed ledger receipts.
Older receipts that omit the new field decode as zero and remain replayable.

The default Titan V2 model, dimensions, byte and throttle bounds, response format and
AWS reference links remain as in the earlier API attachment.
