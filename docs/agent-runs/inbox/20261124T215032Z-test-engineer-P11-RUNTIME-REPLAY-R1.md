HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: BLOCKED-ON
OWNER: test-engineer
WORK ORDER: P11-RUNTIME-REPLAY-R1
FILES CREATED: This report.
FILES MODIFIED:
- `tests/contracts/scholarchain/contracts/EmbeddingRetrievalContractSuite.scala`
- `tests/contracts/scholarchain/contracts/SparkFixtureReplay.scala`
COMMANDS RUN: `scripts/locked-check.sh` with `contractTests/Test/scalafmt`,
`contractTests/testOnly scholarchain.contracts.EmbeddingRetrievalContractSuite`,
and `contractTests/Test/runMain scholarchain.contracts.SparkFixtureReplay`.
The same test ran red against the build-only baseline via one sbt source override.
`sparkAnalytics/Test/runMain scholarchain.spark.SparkExportMain` produced format 4
with the retained J09 sample, local two-worker Spark and code `p11-runtime-replay-v4`.
TEST RESULTS: Red 1/1 on baseline, `Published(), Skipped()` for distinct runs.
Green 5 passed, 1 ignored, 0 failed after the public storage API was available.
Actual formats 3 and 4 passed replay, each with 42 manifests, 59 metrics, 210 Dynamo
rows and 147 vector documents replayed without resubmission.
VALIDATION RESULTS: Independent byte and SHA-256 readback found format 4's two vector
shards at 65/82 rows and 64,042/81,105 bytes, within the 1,024-row and 8 MiB caps.
`git diff --check -- tests/contracts` passed.
ASSUMPTIONS: The historical format 3 reader limit remains 4 MiB.
RISKS: No live AWS tests.
MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: orchestrator.
BLOCKED-ON EVIDENCE: Shared integrated `scripts/locked-check.sh check` is pending.
NEXT GATE: Independent review and the shared full check.
