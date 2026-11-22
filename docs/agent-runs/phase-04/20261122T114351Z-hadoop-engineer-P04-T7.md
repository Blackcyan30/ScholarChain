HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: P04-T7; review-03 reader status and reject evidence repair.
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
  7 passed, 1 ignored; sbt check - pass, Hadoop 68, core 108, contracts 708, 1 ignored.
VALIDATION RESULTS: sbt check - four sample jobs pass, accept 20, 3, 3, 20;
  zero rejects, replay skips, map-only. Output counters and IDs follow the prior
  docs/agent-runs/inbox/20261122T113825Z-hadoop-engineer-P04-T7-samples.md.
  This run's base: /var/folders/1p/66_lm1qx521922k5jxzhb0500000gn/T/
  j02-review-samples13352005004814478972/.
ASSUMPTIONS: negative ORCID input keys are reader status, offset zero is source text.
RISKS: P04-B2 gzip CRC remains parked; compressed ORCID input unsupported.
  MODULE.md needs J02 API, input limitation and reader status contract.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: fresh scoped adversarial review.
