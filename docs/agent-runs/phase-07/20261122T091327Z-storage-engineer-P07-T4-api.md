# P07-T4 local storage API

The package `scholarchain.storage.s3` contains `Zone`, `ObjectPath`, `ObjectInput`,
`StoredObject`, `ObjectStore`, `WriteOutcome`, `ImmutableObjects`, and `S3ObjectStore`.
`ObjectPath` joins zone, run ID, version and name into a key.
`ImmutableObjects.write` hashes bytes, writes conditionally, and compares existing
bytes, hash and source references on replay.
`writeRunManifest` validates the core manifest and binds it to the path's run ID.
`S3ObjectStore` takes a configured `S3Client`, sends an if-absent put, and stores the
hash and encoded source references as metadata.
It does not apply a retry policy or verify metadata against current service limits.

The package `scholarchain.storage.neptune` contains `ReadQueries`, `GraphBatch`,
`BulkRelationship`, `LoaderConfig`, and `NeptuneAdapter`.
`ReadQueries.researcher` binds a validated researcher ID as a query parameter.
`GraphBatch` validates core graph records, endpoint presence, and coauthor support,
including the selected window and representative work IDs.
`NeptuneAdapter` accepts an injected `NeptunedataClient` and submits a validated
Neptune `LoadManifest` for an existing S3 artifact.
The caller must validate the actual file contents before submission.
The graph batch validator is not connected to the submitted S3 artifact.
The current bulk relationship class only checks the relationship name.

P07-B5 parks official documentation access, exact service limits, Neptune CSV output
generation and file conformance, and any service-specific idempotency guarantees.
Live AWS behavior and runtime credentials are deferred to the explicit phase 15 suite.
Infra-engineer must configure the loader role for S3 input and runtime graph reads with
read-only permissions appropriate to the deployment.
