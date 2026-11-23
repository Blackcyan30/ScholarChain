HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: P04-T8+T9; supersedes 20261122T120201Z-domain-engineer-P04-T8-T9.md.
FILES CREATED: modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala;
  tests/module-unit/core/scholarchain/core/ExactLinkRecordsSuite.scala;
  tests/module-unit/core/resources/wire/ExactIndexEntry.v1.json;
  tests/module-unit/core/resources/wire/ExactIndexEntry.v2.json;
  tests/module-unit/core/resources/wire/ExactLinkEvidence.v1.json;
  tests/module-unit/core/resources/wire/ExactLinkEvidence.v2.json;
  docs/agent-runs/inbox/20261122T120401Z-domain-engineer-P04-T8-T9-api.md;
  this report.
FILES MODIFIED: none.
COMMANDS RUN: source toolchain/env.sh && sbt 'core/scalafmt' 'core/Test/scalafmt' check.
TEST RESULTS: source toolchain/env.sh && sbt 'core/scalafmt' 'core/Test/scalafmt' check
  - pass; core 112, Hadoop 70 passed and 1 ignored, contracts 708 passed.
VALIDATION RESULTS: sbt check - pass; self and part-of boundary, conflict ordering,
  v1/v2 schemas and frozen wires tested; API note gives formulas and configuration.
ASSUMPTIONS: J03 copies source relationships; phase 5 decides authoritative conflicts.
RISKS: Repository URL indexing is deferred to phase 5, pending genuine source identifiers.
  MODULE.md needs the v2 API, source-relationship rule and repository URL limitation.
MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: none.
NEXT GATE: adversarial review before J03 and J04 integration.
