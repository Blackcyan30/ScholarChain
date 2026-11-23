# P08-T2 public API recovery and repair addendum

This updates `20261122T100340Z-rag-engineer-P08-T2-api.md`.

`RenderedDocument.chunks(policy)` retains nonblank slices and preserves their original
zero-based split indices, so skipping blanks can leave gaps in ordinals.
`ChunkPolicy.split(text)` remains the lossless NFC splitter.
`RenderedChunk.sourceVersion(upstreamVersion)` uses fixed slash-separated segments:
`<template>/chunk-v1-<codePoints>/window-v1/<startYear>/<endYear>/<upstreamVersion>`.
The integer years have canonical decimal forms and the original upstream version is
the final remainder, including any slashes it already contains.
This keeps same-window identities deterministic and gives otherwise equal slices in
different windows distinct document IDs.

`SemanticRetrieval.retrieve` supplies the model version as an exact `embeddingModel`
filter before selecting `topK` and rechecks the version in each returned candidate.
The caller's `VectorPolicy.filterFields` must include `embeddingModel`.
A caller-provided model filter must equal `ujson.Str(model.wire)`.
The fixed filter lets a compatible neighbor rank even when a mismatching model's
vector is closer.

Each accepted passage includes `sourcePointersHash`, required in the v1 JSON schema.
Retrieval recomputes `VectorProvenance.sourcePointersHash` over the bounded S3 object's
source references and compares it with the vector metadata field.
The digest is SHA-256 over sorted, length-prefixed UTF-8 source references.
Source reference order can differ and still match, but a changed reference excludes
the passage even when its text and stored object checksums match.
