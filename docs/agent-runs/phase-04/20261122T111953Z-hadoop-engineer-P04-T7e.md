HARNESS: codex
MODEL: gpt-6.1-terra, medium (role tier; actual runtime not exposed)
STATUS: BLOCKED-ON
OWNER: hadoop-engineer
WORK ORDER: P04-T7e
FILES CREATED: this report
FILES MODIFIED: none
COMMANDS RUN: none
TEST RESULTS: none
VALIDATION RESULTS: none
ASSUMPTIONS: none
RISKS: Parser and tests not implemented; J02 ORCID normalization remains incomplete.
MANUAL ACTION REQUIRED: Route contract gap to domain-engineer.
BLOCKED-ON OWNER: domain-engineer
BLOCKED-ON EVIDENCE: `OrcidWorkAssertion` has no publication-year field;
the work order requires preserving work year and forbids inventing a WorkRecord.
The checked-in sample has `common:publication-date/common:year` value `2016`.
NEXT GATE: Add a versioned contract for year, then resume P04-T7e.
