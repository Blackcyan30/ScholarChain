# P04-T8 and T9 contract draft

`scholarchain.core.model.ExactIndexEntry` is a v1 index assertion.
`ExactIndexEntry.fromV1` converts an existing `ExactIdentifierKey`.
Its subject can be a work, mention, source author observation, or ORCID work assertion.
Its ID uses `IdHash.digest` with domain `scholarchain/exact-index/v1` and fields
`idType.wire`, `idValue`, `subjectId`, prefixed `evidence:`.

`ExactLinkEvidence` is v1 and contains ordered subject entries and their original provenance.
`ExactLinkOutcome` is `MATCH` or `CONFLICT`; neither is a merge decision.
Its ID uses `IdHash.digest` with domain `scholarchain/exact-link/v1` and fields left entry
ID, right entry ID, outcome wire value, and policy version, prefixed `exact-link:`.
Subjects sort by `String.compareTo` and must differ.
The frozen examples are under `tests/module-unit/core/resources/wire/`.
No configuration or existing schema version changed.

The draft does not encode an ORCID identifier's `relationship`.
It therefore cannot enforce that an ORCID identifier is a self assertion.
Repository URL identifiers have no representation.
It also cannot represent a conflict between two unequal identifiers attached to the same
subject, because evidence pairs currently require distinct subjects.
These gaps need repair before J03 and J04 rely on the new records.
