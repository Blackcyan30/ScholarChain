HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: P08-G4 Neptune bulk-load CSV format.
FILES CREATED:
- modules/storage/src/main/scala/scholarchain/storage/neptune/NeptuneCsv.scala
- tests/module-unit/storage/resources/neptune/vertices.csv
- tests/module-unit/storage/resources/neptune/edges.csv
- this report
FILES MODIFIED: tests/module-unit/storage/scholarchain/storage/neptune/NeptuneSuite.scala
COMMANDS RUN: AWS documentation MCP; sourced sbt testOnly and check; git diff --check.
TEST RESULTS: `source toolchain/env.sh && sbt 'storage/testOnly *NeptuneSuite' check`
- PASS, Neptune suite 6 tests, full check 529 passed, 3 ignored, 0 failed.
VALIDATION RESULTS: `git diff --check` - PASS.
AWS loader API documents format `csv` as Gremlin CSV, not openCypher CSV.
Gremlin CSV specifies UTF-8, separate vertex and edge files, `~id` and `~label`
columns, edge `~from` and `~to`, and RFC 4180 quoting.
https://docs.aws.amazon.com/neptune/latest/userguide/load-api-reference-load.html
https://docs.aws.amazon.com/neptune/latest/userguide/bulk-load-tutorial-format-gremlin.html
The existing loader uses `format=csv` and the encoder produces that format.
ASSUMPTIONS: Dynamic property names are restricted to ASCII identifiers.
RISKS: Live loader conformance and production artifact verification remain parked.
Bulk loading can leave partial data on failure; the durable submission port is separate.
`NeptuneCsv.encode(GraphBatch): NeptuneCsvFiles` returns UTF-8 vertex and edge bytes.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Adversarial review.
