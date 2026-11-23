HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: P04-T8+T9 read-only binding design for P04-B6, P04-B7 and P04-B8.
FILES CREATED: docs/agent-runs/inbox/20261123T020107Z-domain-engineer-P04-T8-T9-binding.md;
  this report.
FILES MODIFIED: none.
COMMANDS RUN: cat, sed, rg, Python JSON/XML inspection, date.
TEST RESULTS: Python ElementTree DBLP parse - failed on undefined `&ouml;`.
  No sbt run requested.
VALIDATION RESULTS: Direct sample inspection - DBLP `conf/dac/LuoCH13` position 2,
  ORCID `0000-0001-7348-5625`, and OpenAlex `A5062800747` share the ORCID iD.
  The binding note records the ID formulas and six negative regression cases.
ASSUMPTIONS: Input sample records retain their recorded source provenance.
RISKS: The source-to-match trace and validation design are unimplemented.
  `ExactLinkRecords.scala` remains uncommitted and unapproved.
MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: none.
NEXT GATE: Route core contract and producer changes to owners for review and tests.
