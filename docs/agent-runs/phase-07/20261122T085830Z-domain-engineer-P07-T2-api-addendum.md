# P07-T2 semantic document ID producer API

Use `SemanticDocument.stableId(entityId: String, sourceVersion: String,
documentType: DocumentType, ordinal: Option[Int], textHash: String): String` to create
semantic document IDs.
It requires an entity ID of the kind accepted for the selected document type, a
nonblank source version with valid UTF-16 and no U+001F, a nonnegative optional ordinal,
and a `sha256:` hash followed by 64 lowercase hexadecimal digits.
Invalid inputs raise `IllegalArgumentException`.
For valid inputs it delegates to `StableIds.chunkId`, preserving the version 1 formula
and existing golden IDs, including for supplementary Unicode characters.
`SemanticDocument.validEntity(documentType, entityId)` exposes the document-type and
stable-ID kind check.
Validation computes the expected ID through the guarded producer API.
This guidance supersedes the preceding attachment's direct chunk ID producer guidance.
