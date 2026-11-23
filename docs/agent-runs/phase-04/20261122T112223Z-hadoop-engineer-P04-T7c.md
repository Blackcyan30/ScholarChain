HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: BLOCKED-ON
OWNER: hadoop-engineer
WORK ORDER: P04-T7c
FILES CREATED: NormalizedSource.scala, CrossrefNormalizer.scala,
  WholeFileInputFormat.scala, SourceNormalizeJob.scala under modules/hadoop/src/main/scala/
  scholarchain/hadoop/source/; tests/module-unit/hadoop/SourceNormalizeJobSuite.scala
FILES MODIFIED: modules/hadoop/JOBS.md
COMMANDS RUN: source toolchain/env.sh and scalafmt on the five owned Scala files.
TEST RESULTS: none; orchestrator reserved sbt pending concurrent implementations.
VALIDATION RESULTS: scalafmt on owned Scala files - pass.
ASSUMPTIONS: ORCID inputs are individual XML files, optionally codec compressed.
RISKS: Implementation and sample tests are uncompiled and unrun; job counts and output
  paths have not been observed. Crossref malformed fields reject the full input record.
  J02 uses map-only processing; duplicates are retained for downstream indexing.
  MODULE.md needs the J02 public entry point and outputs after verification.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: orchestrator
BLOCKED-ON EVIDENCE: Work order: "HOLD sbt until everyone is done".
NEXT GATE: orchestrator runs sbt and routes any failures before accepting P04-T7.
