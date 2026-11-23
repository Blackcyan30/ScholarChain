# P08-T2 public API repair round 2

This updates `20261122T101610Z-rag-engineer-P08-T2-api-addendum.md`.

For normalization and blank-slice removal, text consists solely of spaces if every
Unicode code point satisfies `Character.isWhitespace` or `Character.isSpaceChar`.
This includes nonbreaking and figure spaces.
Lossless splitting retains characters before rendering omits blank-only slices.
The retained slices keep original ordinals and preserve supplementary code points
and combining marks.

`SemanticRetrieval.retrieve` requires `embeddingModel = model.wire` and
`vectorSchemaVersion = "2"` as string equality filters before ranking.
`VectorPolicy.filterFields` must include both keys.
For either key, a caller can omit it or supply the exact required value.
Conflicting values raise `IllegalArgumentException` before the port query.
Returned hits must match both values before retrieval reads ordinary S3.
Legacy vector hits lack a verified source-reference digest and are excluded from
synthesis context even if a query port ignores the version filter.
