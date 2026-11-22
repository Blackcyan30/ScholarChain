# P07-T4 local API repair

`ImmutableObjects.writeRunManifest` serializes the manifest's parameter map in sorted
key order while retaining the core v1 JSON envelope and field names.
`S3ObjectStore.get` validates the returned content against its stored SHA-256 and
validates source metadata, throwing `ObjectIntegrityException` on failure.
`ObjectPath` rejects malformed UTF-16 and the core hash separator in key segments.

`GraphBatch` now requires validated work records and graph AUTHORED relationships for
both coauthor endpoints and each representative work.
`LoadCoordinator` checks the verifier's URI, digest, count and decoded graph against
the manifest and expected graph before claiming a submission.
`SubmissionLedger` defines acquired, in-progress, submitted, unknown and conflicting
claims and records the submission or an unknown result.
Its production implementation and `ArtifactVerifier` are absent under P07-B5.
The verifier contract requires binding decoded records to immutable S3 bytes.
CSV format, atomic claims, remote immutability and AWS replay behavior remain unverified.
