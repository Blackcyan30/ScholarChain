# P04-T8 and T9 exact linkage API

This supersedes the draft API note in
`20261122T120201Z-domain-engineer-P04-T8-T9-api.md`.
The shared API is `modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala`.

`ExactIndexEntry` v2 records a normalized `ExactIdType`, value, subject, provenance, and
optional ORCID assertion relationship.
`ExactIndexEntry.fromV1` converts an existing work or mention `ExactIdentifierKey`.
Subjects may also be source-author or ORCID work-assertion stable IDs.
For ORCID work assertions, the relationship must be `self` and the source must be ORCID.
All other subjects require no relationship.
The producer must copy the actual source assertion and must not promote `part-of` to `self`.
The source assertion retains non-self relationships separately.

`ExactLinkEvidence` v2 embeds two index entries, their provenance, an outcome, and derived
provenance containing the two entry IDs in order.
`MATCH` requires equal identifier values and distinct subjects.
`CONFLICT` requires unequal values of the same identifier type.
For different subjects, sort by subject ID; for one subject, sort by entry ID.
Both use ascending `String.compareTo`; a self-match is invalid.
These outcomes are evidence, not a merge decision or a complete conflict policy.

The entry ID is `evidence:` plus `IdHash.digest` with domain
`scholarchain/exact-index/v1` and fields type wire name, normalized value, subject ID.
The link ID is `exact-link:` plus `IdHash.digest` with domain
`scholarchain/exact-link/v1` and fields left entry ID, right entry ID, outcome, policy.
Neither includes timestamps or run IDs.
Frozen v1 and v2 JSON examples are in `tests/module-unit/core/resources/wire/`.
The new readers deliberately reject the incomplete draft v1 records.
Existing `ExactIdentifierKey` v1 is unchanged.
Pair ordering outside these new records and configuration precedence are unchanged.

Repository URL linkage is deferred to Phase 5: there is no URL identifier kind or URL
normalization contract in this change, and no URL may be inferred from a source page.
The Phase 4 exact kinds remain DOI, arXiv, ORCID, OpenAlex, S2, and DBLP person ID.
