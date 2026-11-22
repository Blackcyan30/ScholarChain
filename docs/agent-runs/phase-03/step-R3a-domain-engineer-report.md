STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: P03-R3a
FILES CREATED: none
FILES MODIFIED: modules/core/.../ids/ExternalIds.scala; tests/module-unit/core/scholarchain/core/ids/ExternalIdsSuite.scala
COMMANDS RUN: pgrep -f sbt-launch (none running); sbt check
TEST RESULTS: sbt check: core unit Total 90, Failed 0; contracts Total 314, Failed 0. Golden fixtures untouched.
VALIDATION RESULTS: all prefix checks use a new ASCII-only A-Z fold. Same bug also fixed in ASCII upper/lower for OpenAlex letter, ORCID X, S2 and ROR (Kelvin sign and dotless i previously folded). New test covers dotless i, long s, Kelvin sign.
ASSUMPTIONS: none
RISKS: none
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer re-check of N1