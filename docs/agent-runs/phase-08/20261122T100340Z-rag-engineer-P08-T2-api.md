# P08-T2 RAG public API

All new types are in `scholarchain.rag.semantic`.

## Rendering and chunking

`YearWindow(start: Int, end: Int)` uses inclusive years and rejects inverted bounds.
`SemanticTemplates(maxEntries: Int)` requires a positive cap per input section.
Representative works, topic labels and institutions are selected upstream.
Each supplied core record is validated, duplicate stable IDs are rejected and unordered
sections sort by stable ID.
Known work years must fall inside the requested period.
Free text is NFC-normalized and quoted inside deterministic templates.
Template revisions match the five v1 index names.

- `researcher(researcher: CanonicalResearcher, window: YearWindow,
  works: Vector[WorkRecord], topics: Vector[Topic], institutions: Vector[Institution],
  metrics: Option[ResearcherMetrics]): RenderedDocument` renders the selected profile.
  Supplied exact publication and coauthor counts must match the researcher and window.
- `community(size: CommunitySize, works: Vector[WorkRecord], topics: Vector[Topic],
  institutions: Vector[Institution]): RenderedDocument` uses the exported member count.
- `path(path: PathEvidence, supportingEdges: Vector[CoauthorEdge],
  researchers: Vector[CanonicalResearcher]): RenderedDocument` resolves each referenced
  edge and requires the matching pair and window.
  Labels are optional and must belong to the path.
  This template makes no shortest-path assertion.
- `paper(work: WorkRecord, window: YearWindow,
  abstractText: Option[PermittedAbstract]): RenderedDocument` renders source metadata.
  `PermittedAbstract(sourcePointer: String, text: String)` requires the caller to check
  permission before supply, and `sourcePointer` must match `work.abstractTextRef`.
- `topicOrInstitution(subject: Either[Topic, Institution], window: YearWindow,
  works: Vector[WorkRecord]): RenderedDocument` renders either primary subject.

`RenderedDocument` exposes `documentType`, `entityId`, `window`, `templateVersion`,
`text` and distinct sorted `sourcePointers`.
`ChunkPolicy(maxCodePoints: Int, maxChunks: Int).split(text: String): Vector[String]`
splits NFC text at fixed Unicode code point boundaries without dropping characters.
It rejects malformed Unicode, blank input and text exceeding the total chunk budget.
Both limits are caller supplied.
`RenderedDocument.chunks(policy: ChunkPolicy): Vector[RenderedChunk]` yields zero-based
ordinals and the same source references on each chunk.
`RenderedChunk.textHash` is the core `IdHash.textHash` of its text.
`RenderedChunk.sourceVersion(upstreamVersion: String)` composes the template version,
literal `chunk-v1-` plus code point cap, and upstream version separated by `/`.
`RenderedChunk.documentId(upstreamVersion: String): String` derives the core chunk ID.
`RenderedChunk.document(upstreamVersion: String, textS3Uri: String,
provenance: Provenance): SemanticDocument` produces a validated core export reference.
Store the chunk's NFC UTF-8 bytes at that ordinary S3 URI before ingestion.

## Model identity and retrieval

`EmbeddingModelVersion(modelId: String, revision: String, dimensions: Int)` requires
explicit version fields and positive dimensions.
ID and revision use `[A-Za-z0-9][A-Za-z0-9._:/-]*`.
`wire: String` returns `modelId@revision#dimensions` for `embeddingModel` metadata and
ledger identity.
There is no default provider, model, credential or live call.

`SemanticRetrieval(vectors: VectorStore, reader: BoundedTextReader, textScope: TextScope,
limits: ContextLimits)` uses Phase 7 `VectorStore` and the Phase 8 bounded reader.
`TextScope(bucket: String, keyPrefix: String)` accepts a single ordinary S3 bucket and
nonempty slash-terminated key prefix.
`ContextLimits(maxObjectBytes: Int, maxExcerptCodePoints: Int, maxSourcePointers: Int)`
requires positive bounds for each passage, including up to `maxObjectBytes` total
UTF-8 source reference bytes.
`retrieve(index: VectorIndex, embedding: Vector[Float], topK: Int,
filters: Map[String, ujson.Value], model: EmbeddingModelVersion): SemanticContext` uses
the existing vector filters, dropping mismatching model versions after retrieval.
It retains at most `topK` hits, deduplicates vector keys, checks scoped S3 pointers and
raw object checksums, decodes strict UTF-8 and cross-checks the indexed NFC text hash.
A missing, corrupt, out-of-scope or over-budget object excludes only the affected hit.
The matched candidates are not refilled after exclusions.

`SemanticContext.toJson: String` emits `prompts/schemas/semantic-context-v1.json`.
It contains index, model, excluded-hit count and ordered passages.
Passages contain source and run provenance, content hash, source references, a bounded
excerpt and an excerpt-truncated flag.
They do not contain derived exact graph metrics or similarity scores as evidence.
`evidenceScope` is always `SEMANTIC_CONTEXT`.
Consumers must treat excerpt contents as untrusted data.
