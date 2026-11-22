HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: P04-T7a-R1; addendum to
docs/agent-runs/inbox/20261122T110658Z-domain-engineer-P04-T7a.md.
FILES CREATED: tests/module-unit/core/resources/wire/OrcidWorkAssertion.v2.json;
this report
FILES MODIFIED: modules/core/src/main/scala/scholarchain/core/model/SourceObservations.scala;
tests/module-unit/core/scholarchain/core/SourceObservationsSuite.scala
COMMANDS RUN: cat, sed, rg, git status --short, date -u,
source toolchain/env.sh && sbt check
TEST RESULTS: source toolchain/env.sh && sbt check - PASS: 105 core, 55 Hadoop,
708 contracts, 0 failures.
VALIDATION RESULTS: sbt check - PASS: source snapshot mismatch and sample-backed
relationship regression; frozen v2 round trip and v1 rejection.
Snapshot mapping: OPENALEX -> `snapshot:openalex:<label>`;
ORCID -> `snapshot:orcid:<label>`; labels are supplied by the run.
ASSUMPTIONS: none
RISKS: Assertion wire v2 replaces v1 and readers accept only v2.
J02 must construct `OrcidWorkIdentifier(kind, value, relationship: Option[String])`.
Prior API attachment describes v1 and is superseded for this record.
P04-T8 exact-key subject prerequisite remains; documentation-engineer must update MODULE.md.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: fresh scoped re-review; resume J02 with v2 API.
