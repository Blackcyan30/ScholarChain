HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: BLOCKED-ON
OWNER: domain-engineer
WORK ORDER: P04-T7a
FILES CREATED: modules/core/src/main/scala/scholarchain/core/model/SourceObservations.scala;
tests/module-unit/core/scholarchain/core/SourceObservationsSuite.scala;
tests/module-unit/core/resources/wire/SourceAuthorObservation.v1.json;
tests/module-unit/core/resources/wire/OrcidWorkAssertion.v1.json;
docs/agent-runs/inbox/20261122T110658Z-domain-engineer-P04-T7a-api.md; this report
FILES MODIFIED: none
COMMANDS RUN: rg, cat, sed, head, python3, git status --short, date -u,
source toolchain/env.sh && sbt fmt, source toolchain/env.sh && sbt check
TEST RESULTS: source toolchain/env.sh && sbt check - PASS: core 105, Hadoop 55,
contracts 708; 0 failed.
VALIDATION RESULTS: sbt check - PASS: v1 frozen samples, validated round trips,
unsupported versions and ID checks; formulas, pair rule and configuration in API note.
ASSUMPTIONS: ORCID put-code identifies one work item within a profile.
RISKS: J03 cannot use the new IDs as exact-key subjects; see API note.
MODULE.md needs the new public API and this limitation recorded by documentation-engineer.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: domain-engineer
BLOCKED-ON EVIDENCE: ExactIdentifierKey validator: `if k.idType.subjectIsWork then
c.id("subjectId", k.subjectId, StableIds.isWorkId, "work ID")` and
`else c.id("subjectId", k.subjectId, StableIds.isMentionId, "mention ID")`.
NEXT GATE: orchestrator route a non-breaking J03 subject contract decision and review.
