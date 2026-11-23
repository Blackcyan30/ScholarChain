HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: BLOCKED-ON
OWNER: hadoop-engineer
WORK ORDER: P04-T7e
FILES CREATED: modules/hadoop/src/main/scala/scholarchain/hadoop/source/OrcidNormalizer.scala;
  tests/module-unit/hadoop/scholarchain/hadoop/source/OrcidNormalizerSuite.scala
FILES MODIFIED: none
COMMANDS RUN: source toolchain/env.sh && scalafmt on the two files above; scalafmt --version
TEST RESULTS: none; batch sbt check pending per work order.
VALIDATION RESULTS: scalafmt on the two files above - passed; scalafmt --version - 3.11.5.
  Job graph, mapper/reducer contracts, partitions, counters, rejects, paths, largest team,
  pair expansion and largest block: not applicable to this normalizer-only work order.
ASSUMPTIONS: Only self-related DOI and arXiv identifiers provide candidate work IDs.
RISKS: Compilation and tests have not run; optional work year has no v2 assertion field.
  Affiliation names are preserved without inventing institution identifiers.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: orchestrator
BLOCKED-ON EVIDENCE: Work order: "DO NOT run any sbt command in this turn."
NEXT GATE: Batch sbt check and review.
