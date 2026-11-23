HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: P04-T7; repair of review-01-report.md findings.
FILES CREATED: modules/hadoop/src/main/scala/scholarchain/hadoop/source/
  NormalizedSource.scala, CrossrefNormalizer.scala, OpenAlexNormalizer.scala,
  OrcidNormalizer.scala, SourceNormalizeJob.scala, WholeFileInputFormat.scala;
  tests/module-unit/hadoop/SourceNormalizeJobSuite.scala;
  tests/module-unit/hadoop/scholarchain/hadoop/source/OpenAlexNormalizerSuite.scala,
  OrcidNormalizerSuite.scala; 20261122T113348Z-hadoop-engineer-P04-T7-samples.md.
FILES MODIFIED: modules/hadoop/JOBS.md.
COMMANDS RUN: scalafmt on owned repair files; sbt hadoop testOnly; sbt check.
TEST RESULTS: sbt hadoop/testOnly SourceNormalizeJobSuite - pass, 6 tests;
  sbt check - pass, Hadoop 67, core 108, contracts 708.
VALIDATION RESULTS: sbt check - pass, four real sample jobs and replay skips;
  detailed output paths and counters in P04-T7-samples.md.
  Focused test reproduced missing affiliations and truncated gzip before repair.
ASSUMPTIONS: see prior P04-T7c report.
RISKS: Full bounded pipeline is not yet available; MODULE.md needs J02 contracts,
  including SourceWorkAffiliation output, ROR IDs and native alternative identifiers.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: fresh adversarial review of the repair.
