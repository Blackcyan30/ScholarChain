# P04-T8+T9 source-binding contract

`ExactIndexEntry` schema v3 adds `orcidAssertion: Option[OrcidWorkAssertion]`.
An ORCID assertion subject requires the complete source assertion.
Its ID, source provenance and indexed identifier must match the entry.
The identifier's original relationship must be `self`.
DOI and arXiv external identifiers use the existing normalizers.
Other ORCID work identifier kinds do not yet map to this exact-key contract.
The source snapshot dataset must match its source type.
Work subjects must bind to a normalized native work key in their provenance.

`ExactLinkEvidence` schema v4 embeds the v3 shape for both endpoints.
Both formats reject earlier draft versions.
No committed producer or consumer uses either draft record.
Source values and provenance still require confirmation at the producer boundary.
Hadoop must construct each entry from the actual validated source record and its
work identifier, and run its source-to-author integration test before using a link.
The author-slot and source-work binding problem remains P04-B8.
