# J02 source work contract gap

`WorkRecord` preserves a source key, DOI, arXiv ID and author mentions, but has no
arbitrary source identifiers or work-topic associations.
`SourceAuthorObservation` is an author profile and cannot represent work metadata.

The OpenAlex sample work `W2143114052` has MAG identifier `2143114052` and topics
`T12292` and `T10054`.
Across the 20 sample works, 15 have MAG IDs and there are 60 topic entries.
Crossref work `10.1145/1837274.1837289` has author affiliation names, including
`University of Illinois at Urbana-Champaign`.
`AuthorMention.institutionIds` can associate a source-derived `Institution` with an
author slot, with the institution name retained in that core record.

The minimum missing source-work association needs a stable work ID, a vector of typed
source identifier assertions, a vector of topic IDs, and source provenance.
The abstract text or an explicit reference to a versioned content record is needed
when an abstract is available.
It must remain a source assertion, not a resolved identity or canonical graph edge.
Domain-engineer should decide its schema, validation, and wire version.
