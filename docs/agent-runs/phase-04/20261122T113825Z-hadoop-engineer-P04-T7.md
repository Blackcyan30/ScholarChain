HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: P04-T7, review-02 Ringgold and P04-B2 isolation.
FILES CREATED: modules/hadoop/src/main/scala/scholarchain/hadoop/source/
  CrossrefNormalizer.scala, NormalizedSource.scala, OpenAlexNormalizer.scala,
  OrcidNormalizer.scala, SourceNormalizeJob.scala, WholeFileInputFormat.scala;
  tests/module-unit/hadoop/SourceNormalizeJobSuite.scala;
  tests/module-unit/hadoop/scholarchain/hadoop/source/OpenAlexNormalizerSuite.scala,
  OrcidNormalizerSuite.scala.
FILES MODIFIED: modules/hadoop/JOBS.md.
COMMANDS RUN: scalafmt on the three changed source files and SourceNormalizeJobSuite;
  source toolchain/env.sh && sbt check.
TEST RESULTS: sbt check - pass: Hadoop 66, core 108, contracts 708; 1 ignored P04-B2.
VALIDATION RESULTS: sbt check - pass: OpenAlex works 20/20, authors 3/3,
  ORCID 3/3, Crossref 20/20 accepted, zero rejects; compressed ORCID rejected as
  unsupported. Sample output base and run IDs are in the companion evidence file.
ASSUMPTIONS: non-ROR employer IDs use `organization:<source>` identifier kinds.
RISKS: P04-B2 CRC regression is parked and ignored; ORCID compressed input unsupported.
  MODULE.md needs J02 API and this input limitation. Prior evidence and file history:
  20261122T113348Z-hadoop-engineer-P04-T7.md and its sample evidence.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: fresh adversarial review of scoped repair.
