# P07-T2 export contracts

The following are additions to `scholarchain.core.model`.
Each record has a version 1 `RecordCodec` and a `Validator` in its companion.
`Wire.readValidated` requires the version 1 envelope and all record invariants.
The canonical golden examples are under `tests/module-unit/core/resources/export-v1/`.
These six files are also the small sample set for both tracks.

Community IDs are the stable researcher ID of the lexicographically smallest member.
The producer must select that representative for each window and graph policy.
The records carry the window and provenance policy needed to distinguish snapshots.
Membership uniqueness and representative selection require aggregation by the producer.

Fields use their Scala names as JSON and Parquet column names.
The Parquet mapping is `String` to UTF8 `BINARY`, `Int` to `INT32`, `Long` to `INT64`,
`Vector[String]` to required `LIST` of required UTF8 `BINARY`, and `Option[Int]` to
optional `INT32`.
All other listed fields are required.
`provenance` maps to the existing required `Provenance` struct and its current fields.
The JSON envelope maps to required UTF8 `recordType` and required INT32 `schemaVersion`.

- `CommunityMembership(communityId: String, researcherId: String,
  windowStartYear: Int, windowEndYear: Int, provenance: Provenance)` represents one member.
- `CommunitySize(communityId: String, memberCount: Long, windowStartYear: Int,
  windowEndYear: Int, provenance: Provenance)` represents a positive distinct member count.
- `CrossCommunityEdge(communityA: String, communityB: String,
  coauthorEdgeIds: Vector[String], windowStartYear: Int, windowEndYear: Int,
  provenance: Provenance)` lists supporting edges for an ordered distinct pair.
- `PathEvidence(evidenceId: String, researcherIds: Vector[String],
  coauthorEdgeIds: Vector[String], sourceUri: String, windowStartYear: Int,
  windowEndYear: Int, provenance: Provenance)` lists ordered researchers and hop edges.
  The evidence ID follows the existing GRAPH_PATH evidence ID formula.
- `SemanticDocument(documentId: String, documentType: DocumentType, entityId: String,
  sourceVersion: String, ordinal: Option[Int], windowStartYear: Int, windowEndYear: Int,
  textHash: String, textS3Uri: String, sourcePointers: Vector[String],
  provenance: Provenance)` refers to authoritative text in S3.
  `documentType` maps to UTF8 `BINARY` containing its existing wire enum value.
  `documentId` follows the existing `StableIds.chunkId` formula.
  `textHash` is the SHA-256 of NFC-normalized UTF-8 text via `IdHash.textHash`.
- `LoadManifest(runId: String, destination: String, artifactUri: String,
  contentHash: String, recordCount: Long, sourcePointers: Vector[String],
  provenance: Provenance)` identifies a run artifact by destination and S3 URI.
  Destinations are `NEPTUNE`, `DYNAMODB`, `S3_VECTORS`, and `S3`.
  The content hash is a `sha256:`-prefixed 64-digit lowercase hexadecimal digest.
  The manifest run ID must match its provenance run ID.

All windows are inclusive and require start at or before end.
Cross-community endpoints use `StableIds.isCanonicalPair`.
Each path has one coauthor edge per hop and no repeated researcher.
Provenance uses the existing validation rules, including source, run and policy version.
The path contract validates hop count and edge ID format without resolving the edges.
The consumer must verify endpoints and evidence by loading the referenced graph edges.
