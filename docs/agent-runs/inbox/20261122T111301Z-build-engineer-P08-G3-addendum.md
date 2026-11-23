HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: P08-G3; addendum to 20261122T105552Z-build-engineer-P08-G3.md.
FILES CREATED: this addendum.
FILES MODIFIED: build.sbt, retained from the original work.
COMMANDS RUN: git diff -- build.sbt; git diff --check; log inspection.
TEST RESULTS: Orchestrator's sourced sbt check - PASS in
  /tmp/scholarchain-t2-resume-check.log: 532 passed, 7 ignored; marker touched.
  The separate AWS integration suite reported 0 passed and 4 ignored.
VALIDATION RESULTS: git diff --check - PASS.
  git diff -- build.sbt - PASS: storage adds bedrockruntime using V.awsSdk.
  Ledger, dependency graph and input surface: see original report and build.sbt header.
  Plugins added: none.
  Scala 3 and Spark on EMR retain the existing Scala 2.13 versus 2.12 risk.
ASSUMPTIONS: The orchestrator's check used this retained build diff and no live profile.
RISKS: Live AWS execution remains deferred to Phase 15.
MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: none.
NEXT GATE: Independent review and track orchestrator commit.
