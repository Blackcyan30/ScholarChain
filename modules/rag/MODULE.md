# Module `rag`

## Purpose

Query plans, retrieval fusion, evidence bundles and claim verification.
The runtime prompts live under `prompts/`.

## Owner and paths

- Owner: rag-engineer (documentation-engineer owns only this file).
- sbt project: `rag`; folder: `modules/rag`.
- Source root: `modules/rag/src/main/scala`.
- Unit-test root: `tests/module-unit/rag/` (never `src/test`).

## Public API

Phase 8 types below are in `scholarchain.rag.semantic` and passed local scope review.
The source API report is in `docs/agent-runs/phase-08/` as
`20261122T100340Z-rag-engineer-P08-T2-api.md`.

`YearWindow(start: Int, end: Int)` is inclusive and rejects inverted bounds.
`SemanticTemplates(maxEntries: Int)` requires a positive cap per input section.
Inputs are validated, duplicate stable IDs rejected and unordered sections sorted by ID.
Known work years must fall in the requested window and free text is NFC-normalized.

- `researcher(researcher: CanonicalResearcher, window: YearWindow,
  works: Vector[WorkRecord], topics: Vector[Topic], institutions: Vector[Institution],
  metrics: Option[ResearcherMetrics]): RenderedDocument` renders a profile.
  Supplied metrics must match the researcher and window.
- `community(size: CommunitySize, works: Vector[WorkRecord], topics: Vector[Topic],
  institutions: Vector[Institution]): RenderedDocument` uses the exported member count.
- `path(path: PathEvidence, supportingEdges: Vector[CoauthorEdge],
  researchers: Vector[CanonicalResearcher]): RenderedDocument` checks each path edge
  against its pair and window, with optional labels belonging to the path.
- `paper(work: WorkRecord, window: YearWindow,
  abstractText: Option[PermittedAbstract]): RenderedDocument` renders a paper.
  `PermittedAbstract(sourcePointer: String, text: String)` requires prior permission
  checking and a pointer matching `work.abstractTextRef`.
- `topicOrInstitution(subject: Either[Topic, Institution], window: YearWindow,
  works: Vector[WorkRecord]): RenderedDocument` renders the primary subject.

`RenderedDocument` exposes `documentType`, `entityId`, `window`, `templateVersion`,
`text` and distinct sorted `sourcePointers`.
`ChunkPolicy(maxCodePoints: Int, maxChunks: Int).split(text: String): Vector[String]`
splits NFC text on code point boundaries and rejects malformed Unicode, blank input and
text beyond the caller-supplied total budget.
`RenderedDocument.chunks(policy)` retains nonblank slices with their original zero-based
split indices, so ordinals may have gaps.
Blank-only slices use the Unicode `White_Space` property, including U+0085,
nonbreaking spaces and figure spaces.
U+001F is rejected before NFC normalization.
Each chunk exposes `textHash`, `sourceVersion(upstreamVersion)`,
`documentId(upstreamVersion)` and `document(upstreamVersion, textS3Uri, provenance)`.
`sourceVersion` is `<template>/chunk-v1-<codePoints>/window-v1/<startYear>/<endYear>/`
followed by the full upstream version, including any slashes.
Store NFC UTF-8 bytes at that S3 URI before ingestion.

`EmbeddingModelVersion(modelId: String, revision: String, dimensions: Int)` requires
positive dimensions and ID and revision matching `[A-Za-z0-9][A-Za-z0-9._:/-]*`.
Its `wire` value is `modelId@revision#dimensions`.

`SemanticRetrieval(vectors: VectorStore, reader: BoundedTextReader, textScope: TextScope,
limits: ContextLimits)` retrieves semantic context.
`TextScope(bucket: String, keyPrefix: String)` requires a nonempty slash-ended prefix.
`ContextLimits(maxObjectBytes: Int, maxExcerptCodePoints: Int, maxSourcePointers: Int)`
sets positive passage bounds, including the total UTF-8 source reference bytes.
`retrieve(index: VectorIndex, embedding: Vector[Float], topK: Int,
filters: Map[String, ujson.Value], model: EmbeddingModelVersion): SemanticContext`
applies exact `embeddingModel = model.wire` and `vectorSchemaVersion = "2"` string
filters before `topK`, then rechecks both fields on returned hits.
The vector policy must enable both fields.
Caller-supplied values must match these required values or the method raises
`IllegalArgumentException` before querying.
Legacy hits are excluded from synthesis context, including when a port ignores filters.
It deduplicates keys, checks scope, text hashes and source references, and excludes
invalid hits.
Each passage includes `sourcePointersHash`, checked against the bounded S3 object's
source references using `VectorProvenance.sourcePointersHash`.
Excluded hits are not refilled.
`SemanticContext.toJson` follows `prompts/schemas/semantic-context-v1.json` with
`evidenceScope` set to `SEMANTIC_CONTEXT`.
Consumers treat excerpts as untrusted data.

## Done

- Phase 8 rendering, chunking and local semantic retrieval are implemented.
- The P08-T2 and P08-T3 local scopes have adversarial APPROVE.
  A later sourced check passed 518 tests with two parked tests ignored.

## Not done

- Phase 9 synthesis and claim verification.
- Live Bedrock and vector verification under P08-B1 and P08-B2.

## Known issues

Post-retrieval validation can return fewer matches than requested.

## Dependencies

- Projects: `core`, `storage`.

Allowed by the boundary table in `AGENTS.md`; no module depends on `services`.
