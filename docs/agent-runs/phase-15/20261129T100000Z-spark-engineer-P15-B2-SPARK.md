HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), effort per work order

STATUS: COMPLETE
OWNER: spark-engineer
WORK ORDER: P15-B2-SPARK (Spark J09 staging bounds from run configuration, streaming proof)
FILES CREATED: tests/module-unit/spark/scholarchain/spark/CloudInputStagingSuite.scala
FILES MODIFIED: modules/spark/src/main/scala/scholarchain/spark/CloudInputStaging.scala; modules/spark/src/main/scala/scholarchain/spark/SparkExportMain.scala; tests/module-unit/spark/scholarchain/spark/SparkExportSuite.scala
COMMANDS RUN: bash scripts/locked-check.sh sparkAnalytics/test (twice, fixed test bugs between); bash scripts/locked-check.sh "sparkAnalytics/testOnly scholarchain.spark.CloudInputStagingSuite"; bash scripts/locked-check.sh check
TEST RESULTS: bash scripts/locked-check.sh check - PASS (772 passed, 2 ignored across 10 projects; sparkAnalytics 37 of 37; markTestRun touched)
VALIDATION RESULTS: Streaming already held: copyBounded uses a 64 KiB buffer and incremental SHA-256, and the inventory read is capped. Now proven by a generated 121 MiB, 3-object J09 (no disk): all pass, largest read and write call at most 1 MiB, bytes written equal source. Over-bound byte and object runs reject with IllegalArgumentException (messages keep the old prefixes "cloud input exceeds byte limit at <uri>: total limit N bytes" and "too many cloud input objects: N listed, limit M"). 5,000 objects stage under the default. Inventory SHA-256 semantics and the sample fixtures unchanged and green.
ASSUMPTIONS: Default equals the hard ceiling (2 GiB, 8,192); a configured value may only be lower, 0 or above the ceiling is rejected at Spec construction. The inventory-size cap now scales to max(512 KiB, maxObjects x 512 B), 4 MiB at default, since 8,192 rows exceed the old 512 KiB.
RISKS: The two bounds are added to run-manifest parameters on cloud runs only (publishRoot set), so cloud run IDs change; local runs are unaffected. Destination HDFS capacity for up to 2 GiB staged is infra's to size. Notes for MODULE.md: new CLI options, Spec fields maxInputBytes and maxInputObjects, CloudInputStaging.Limits.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: infra-engineer wiring (below), then code review.

CONFIGURATION NAMES for infra (workflow.tf spark args and phase12_ops.py):
- CLI `--max-input-bytes <long>` (optional; 1 to 2147483648; default 2147483648)
- CLI `--max-input-objects <int>` (optional; 1 to 8192; default 8192)
- Run manifest parameters `maxInputBytes`, `maxInputObjects` (cloud runs only).
- phase12_ops.py line 1618 (64 MiB) is a separate reader limit and is not changed by this work; infra decides its own bound.
