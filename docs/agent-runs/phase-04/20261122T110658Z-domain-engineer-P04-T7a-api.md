# P04-T7a contract notes

`SourceAuthorObservation` and `OrcidWorkAssertion` are schema v1.
Their companion objects provide `RecordCodec`, `Validator` and `id`.
Use `Wire.write` and `Wire.readValidated`.
Frozen samples are in `tests/module-unit/core/resources/wire/` under their record names.

`SourceAuthorObservation.id(source, key)` hashes the source wire name and native profile key.
The source is OpenAlex or ORCID; the key is the normalized author ID or ORCID respectively.
`OrcidWorkAssertion.id(orcid, putCode)` hashes the ORCID and positive decimal put-code.
Both use `IdHash.digest` with domains `scholarchain/source-author/v1` and
`scholarchain/orcid-work-assertion/v1`, respectively, and their named ID prefixes.
Neither formula contains a timestamp or run ID.
Identifiers are source assertions, not resolution decisions.
The source identifier kind and value are preserved as strings, including unknown types.
The `workIds` vector contains only existing valid stable work IDs, never an invented ORCID work ID.
Affiliation names retain source text where no institution ID exists.
Provenance contains the profile key; the assertion also has its native put-code.

These records contain no pairs or configuration.
Existing pair ordering and configuration precedence are unchanged.
J03 cannot emit an `ExactIdentifierKey` using these record IDs as its subject:
its validator accepts only mention IDs for author keys and work IDs for work keys.
The J03 contract needs an additive subject mapping or a versioned extension before that use.
