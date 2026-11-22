HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: P04-T7; docs/agent-runs/phase-04/review-04-report.md.
FILES CREATED:
  modules/hadoop/src/main/scala/scholarchain/hadoop/source/CrossrefNormalizer.scala
  modules/hadoop/src/main/scala/scholarchain/hadoop/source/NormalizedSource.scala
  modules/hadoop/src/main/scala/scholarchain/hadoop/source/OpenAlexNormalizer.scala
  modules/hadoop/src/main/scala/scholarchain/hadoop/source/OrcidNormalizer.scala
  modules/hadoop/src/main/scala/scholarchain/hadoop/source/SourceNormalizeJob.scala
  modules/hadoop/src/main/scala/scholarchain/hadoop/source/WholeFileInputFormat.scala
  tests/module-unit/hadoop/SourceNormalizeJobSuite.scala
  tests/module-unit/hadoop/scholarchain/hadoop/source/OpenAlexNormalizerSuite.scala
  tests/module-unit/hadoop/scholarchain/hadoop/source/OrcidNormalizerSuite.scala
FILES MODIFIED: modules/hadoop/JOBS.md.
COMMANDS RUN: scalafmt on changed Scala files; focused hadoop testOnly; sbt check.
TEST RESULTS: sbt 'hadoop/testOnly scholarchain.hadoop.SourceNormalizeJobSuite' - pass,
  8 passed, 1 ignored; sbt check - pass, Hadoop 69, core 108, contracts 708, 1 ignored.
VALIDATION RESULTS: sbt check - tiny ORCID profile at Int.MaxValue accepted;
  four sample jobs accepted 20, 3, 3, 20, zero rejects, replay skipped.
  Map-only, zero reducers, gzip named outputs; no team or block measurement in J02.
  Sample base: /var/folders/1p/66_lm1qx521922k5jxzhb0500000gn/T/
  j02-review-samples12794839407643839135/.
ASSUMPTIONS: none
RISKS: P04-B2 remains parked; compressed ORCID input unsupported.
  Phase 11: UTF-8 cutoff may insert a replacement character in oversize excerpts.
  MODULE.md needs J02 contracts and this limitation.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: fresh scoped adversarial review.
