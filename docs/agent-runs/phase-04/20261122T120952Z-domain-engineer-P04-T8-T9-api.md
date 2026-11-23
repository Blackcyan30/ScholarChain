# Exact linkage contract

This supersedes `20261122T120401Z-domain-engineer-P04-T8-T9-api.md`.
The API is in `modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala`.

`ExactIndexEntry` uses schema v2 and supports v1 `ExactIdentifierKey` through `fromV1`.
It preserves the actual subject, source provenance, identifier and assertion relationship.
An ORCID work identifier must use the original assertion subject and `self` relationship.
Non-self assertions stay in `OrcidWorkAssertion` and are not exact identity entries.
A source-author subject must hash from its source and a matching native provenance key.
Producers must copy actual source assertions; the entry alone cannot verify source contents.

`ExactLinkEvidence` uses schema v3 and embeds both index entries and their provenance.
Match requires equal values and distinct subjects.
Conflict requires different values of the same type; same-subject conflicts are allowed.
Order different subjects by subject ID and same-subject entries by entry ID, ascending.
Neither outcome makes a merge decision or defines which identifiers are authoritative.
Derived provenance refers to both ordered entry IDs.

`ExactIndexEntry.decisionEndpoint(subjectId)` maps a valid work or mention to itself.
It maps a `source-author:` or `orcid-assertion:` subject to an `evidence:` reference.
That reference identifies the original source subject, not a work or researcher.
Retain the `ExactLinkEvidence` and its nested index entries to resolve this reference.
For a `MatchDecision`, use these explicit endpoint IDs and cite the link's `evidenceId`
in the decision's derived provenance.
The caller must decide whether there is sufficient evidence to issue a decision.

Entry IDs are `evidence:` plus `IdHash.digest` of domain `scholarchain/exact-index/v1`
and fields type wire name, normalized value, subject ID.
Link IDs use `evidence:` and domain `scholarchain/exact-link/v1`, with fields left entry
ID, right entry ID, outcome wire name, and policy version.
Source-reference endpoints use `evidence:` and domain `scholarchain/exact-subject/v1`,
with the original subject ID as their only field.
These IDs are timestamp-independent and use the existing evidence namespace.
Frozen v1, v2 and v3 examples are under `tests/module-unit/core/resources/wire/`.
The draft v1 and v2 link readers are intentionally unsupported; existing key v1 is unchanged.
Configuration and pair rules for other records are unchanged.
Repository URL normalization and indexing are deferred to Phase 5 with genuine source IDs.
