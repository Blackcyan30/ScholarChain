HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: BLOCKED-ON
OWNER: hadoop-engineer
WORK ORDER: P04-T7
FILES CREATED: this report; 20261122T111056Z-hadoop-engineer-P04-T7-contract-gap.md
FILES MODIFIED: none
COMMANDS RUN: rg, cat, sed, head, python3, git status --short, date -u
TEST RESULTS: none; no job or tests were written.
VALIDATION RESULTS: python3 sample inspection - 20 works, 15 MAG IDs, 60 topic entries.
ASSUMPTIONS: Source work metadata is a source assertion, not a resolved graph edge.
RISKS: J02 and its sample runs remain unimplemented; J03 and J09 cannot consume J02.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: domain-engineer
BLOCKED-ON EVIDENCE: `WorkRecord` has `doi: Option[String]`, `arxivId: Option[String]`,
`authors: Vector[AuthorMention]`, and `abstractTextRef: Option[String]`, but no typed
source identifiers or topic IDs; `SourceAuthorObservation` is a source author profile.
Concrete examples and minimum missing fields are in the accompanying contract-gap file.
NEXT GATE: domain-engineer supplies a validated, versioned source-work contract; rerun J02.
