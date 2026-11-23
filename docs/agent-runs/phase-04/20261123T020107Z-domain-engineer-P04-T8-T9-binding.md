# Binding design and sample trace

The producer must construct exact evidence from a validated original record.
An index entry cannot independently prove an assertion existed in the input.
Require its source type, dataset snapshot and native record key to agree with the
validated source record, and carry the snapshot, run and policy through every stage.
Do not accept a match when a binding or source identifier conflicts.

For an ORCID profile, recompute its `source-author:` ID from `ORCID` and its normalized
ORCID iD, then compare the record iD, provenance key and snapshot dataset.
For an ORCID work item, preserve both profile ORCID and native put-code, validate the
`orcid-assertion:` hash from both and check the linked DOI was declared `self` on that
item.
An index containing only an assertion hash cannot establish this binding on its own.
Retain or join to the full `OrcidWorkAssertion`, including identifiers and relationship,
or introduce a versioned entry containing enough validated source information.
In either design the source reader must copy the values from the actual input.

For an author mention, retain the source work and position and recompute both the
source work ID and `StableIds.mentionId(source, nativeWorkKey, position)`.
Confirm the position identifies that mention in the validated source work and that
the exact identifier occurs on that author slot.
Defer unmatched or conflicting inputs with evidence.
Phase 5 must consume validated shared contracts with the same provenance and separately
decide whether a source assertion supports a match.

Add negative tests for an ORCID item relabeled OpenAlex while retaining the ORCID
snapshot, an assertion moved to a different ORCID profile, a non-`self` DOI, a changed
put-code, a mention moved to another work key, and a changed author position.
Check that rejection or deferral occurs before exact candidates are emitted.
Test source-snapshot mismatch for every supported source, since native key syntax and
a matching hash establish consistency, not the truth of a source assertion.

The committed samples contain one useful end-to-end case.
DBLP `conf/dac/LuoCH13` author position 2 has ORCID `0000-0001-7348-5625`.
The ORCID profile filename and internal path carry that ID, and the OpenAlex author
sample `A5062800747` carries the same ID.
Run the source readers and exact linking against these three records, inspect the
actual emitted records and IDs, and verify the resulting link retains all provenance.
The three source values above are directly observed sample inputs, not a verified
pipeline output or proof that external assertions can never be erroneous.

The first XML inspection with Python ElementTree failed on DBLP's named `&ouml;`
entity because it did not load the DBLP DTD.
The case above was instead inspected directly in the sample text.
Use the project's DBLP parser for the integration run.
