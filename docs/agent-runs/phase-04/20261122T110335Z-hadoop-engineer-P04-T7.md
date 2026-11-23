HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: BLOCKED-ON
OWNER: hadoop-engineer
WORK ORDER: P04-T7
FILES CREATED: this report
FILES MODIFIED: none
COMMANDS RUN: rg, cat, sed, head, git status --short, date -u
TEST RESULTS: none; no implementation or tests were written.
VALIDATION RESULTS: none; J02 job graph, counters and output paths do not yet exist.
ASSUMPTIONS: ORCID work assertions must retain their source provenance.
RISKS: J02 and downstream J03/J04/J09 integration remain unimplemented.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: domain-engineer
BLOCKED-ON EVIDENCE: StableIds.normalizeWorkSourceId returns
`Left(IdError("work source ID", raw, s"source ${source.wire} has no work records"))`
for ORCID; WorkRecord validation requires its source to match provenance.sourceType.
The ORCID samples contain work assertions, and core has no source-author profile
contract: CanonicalResearcher is explicitly a resolved identity, while AuthorMention
requires a work and position. The spec requires source identifiers and work IDs kept
in shared contracts, without treating source observations as resolved identities.
NEXT GATE: domain-engineer to define source observation and ORCID work assertion
contracts, or identify existing contracts and their mapping; then rerun P04-T7.
