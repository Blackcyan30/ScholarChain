STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: P03-R2a
FILES CREATED: none
FILES MODIFIED: modules/core/src/main/scala/scholarchain/core/ids/ExternalIds.scala; tests/module-unit/core/scholarchain/core/ids/ExternalIdsSuite.scala
COMMANDS RUN: sbt fmt; sbt check (after source toolchain/env.sh)
TEST RESULTS: sbt check: Total 89, Failed 0; Total 314, Failed 0
VALIDATION RESULTS: All normalizers trim leading/trailing Unicode whitespace (isWhitespace, isSpaceChar, U+0085) and reject any inside. DOI pattern is now `.+` plus the whitespace check. The inner `.trim` after the ORCID, arXiv and ROR prefixes is gone, so whitespace after a prefix is rejected. New test covers U+00A0, U+2007 and U+202F. Golden fixtures unchanged.
ASSUMPTIONS: none
RISKS: none. For MODULE.md: ID inputs with whitespace after a URL prefix are now rejected.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer re-check