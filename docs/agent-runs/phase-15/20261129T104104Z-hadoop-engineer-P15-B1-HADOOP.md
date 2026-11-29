HARNESS: claude-code
MODEL: Sonnet 5.5 (claude-sonnet-5-5)

STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: P15-B1-HADOOP
FILES CREATED: none
FILES MODIFIED:
- modules/hadoop/src/main/scala/scholarchain/hadoop/export/BoundedDblpGraphPipeline.scala
- tests/module-unit/hadoop/BoundedDblpGraphPipelineSuite.scala
COMMANDS RUN: bash scripts/locked-check.sh check (first run: failed scalafmt, then failed on the 30 s munit timeout; fixed both; third run passed)
TEST RESULTS:
- bash scripts/locked-check.sh check - pass (EXIT 0). Two new tests: signed bound and 512 MiB ceiling, and a generated stream above 64 MiB (about 116 s).
VALIDATION RESULTS:
- Spec gets `maxInputBytes` (default 64 MiB, valid 1..512 MiB); CLI flag `--max-input-bytes`. Over the bound: "exceeds the N byte bound", checked before staging, and again while hashing.
- 64 MiB stream: J01 ACCEPTED_RECORDS equals the generated work count, 0 rejects, J09 0 rejects. No large file left (workspace deleted in finally; none found in tmp).
- The sample's 12,587-byte path is unchanged (existing sample tests pass: 107 pairs, same counters).
ASSUMPTIONS:
- Streaming is already in place: J01 uses DblpXmlInputFormat (split-aligned record reader, 16 MiB record cap). WholeFileInputFormat is ORCID only, so there is no DBLP whole-file read to replace. The smallest correct change is therefore the limit alone.
RISKS:
- Launcher `scripts/lib/run_bounded_hadoop_step.sh` (infra-engineer) must add `--max-input-bytes "$source_bytes"`. Without it the default stays 64 MiB, and the burst input (about 134 MB) fails.
- Pinning still copies the whole input to HDFS once (streamed, not in memory).
- MODULE.md: the new Spec field and the CLI flag need documenting.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: infra-engineer passes the flag; code review.
