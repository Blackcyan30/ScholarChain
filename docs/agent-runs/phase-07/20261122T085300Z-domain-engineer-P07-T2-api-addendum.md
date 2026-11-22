# P07-T2 export API Unicode repair

This adds to the preceding P07-T2 API attachments.
`ExportHashFields.valid(value: String): Boolean` checks valid UTF-16 and rejects U+001F.
`PathEvidence.stableId` rejects invalid fields with `IllegalArgumentException` before
hashing, including malformed UTF-16 in source URI, identifiers or policy versions.
`Wire.readValidated` reports validation errors for invalid input instead of hashing it.
Semantic document IDs likewise reject malformed UTF-16 in the entity ID and source
version before the existing chunk ID function is called.
Valid supplementary Unicode characters remain accepted.
Path evidence rejects duplicate coauthor edge IDs.
The existing version 1 fixture and identity formula remain unchanged.
