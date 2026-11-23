HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), default effort

Addendum to 20261122T102028Z-hadoop-engineer-P04-T5.md, Q-DBLP-4 answer only.

Decision: J01 decides by element name, never by key prefix.
Kept as works: article, inproceedings, proceedings, book, incollection, phdthesis,
mastersthesis.
Rejected as UNSUPPORTED_RECORD_TYPE (counter UNSUPPORTED_RECORDS, per-element counter):
data, www (person pages under homepages/ and notes under dblpnote/), person, any unknown
element.
So a record with an `ms/` or `dblpnote/` key is kept or dropped by its element type.
Evidence: the sample holds 15 inproceedings, 8 proceedings, 1 incollection, 1 data and no
www; the run kept 24 and rejected the data record (counters in the J01 job test).
No `ms/` or `dblpnote/` record is in the sample, so that part is by policy and by the
manifest text, not observed in a run.
www person records, which would feed dblp_person_key, are not read by J01; a later task
that needs them must add a reader for `www` with `homepages/` keys.
