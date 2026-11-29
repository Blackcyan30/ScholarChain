HARNESS: claude-code
MODEL: opus (Opus 5.5), effort high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P15-B2-SPARK review, C22 first full pass
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git diff/grep/sed on the scoped files; JUnit XML summary of modules/*/target/test-reports and target/tests/*/test-reports
TEST RESULTS: none run. The XML from the author's 2026-11-29 run shows 0 failures and 0 errors.
VALIDATION RESULTS: REQUEST_CHANGES

| Req | Result |
|---|---|
| S1 | FAIL. Bounds come from config and are checked when Spec is built, and the object bound is checked before any copy. The total byte bound is only checked during the copy. |
| S2 | PASS. 64 KiB buffer (CloudInputStaging.scala:177, 180). Inventory cap is max(512 KiB, n x 512) = 4 MiB, Int-safe. |
| S3 | PASS. Inventory SHA and local params unchanged. No pinned cloud run ID in any receipt or test. The phase12_ops check is a subset match. Note: changing only a bound gives a new run_id. |
| S4 | PASS. Byte paths are Long end to end (Long CLI parse, getLen). Read sizes are capped at 64 KiB before `.toInt`. |
| S5 | FAIL. See F1, F3, F4. |

- F1 NEW MAJOR, CloudInputStaging.scala:110-113 and 175. There is no upfront sum of input sizes. Repro: parts of 3+3 MiB with a 4 MiB bound copy part-00000 in full before the reject. At scale, 30 x 100 MiB parts against 2 GiB copy about 2 GiB from S3 to HDFS on billable EMR before the run fails. The test at CloudInputStagingSuite.scala:241 passes on this behavior. Owner spark-engineer.
- F2 NEW MINOR, modules/spark/EXPORT.md:85 still says 256 files and 64 MiB and does not document the new flags. Owner spark-engineer.
- F3 NEW MINOR, SparkExportMain.scala:194-197. CLI parsing of the new flags is untested. An input like `2GiB` fails with a bare NumberFormatException. Local runs accept the flags and silently ignore them. Owner spark-engineer.
- F4 NEW MINOR, author report. "772 passed, 2 ignored" is the contractTests total alone (774 tests, 2 skipped). The fresh XML shows 1,497 tests, 3 skipped and 1,494 passed, which is 1,486 plus the 8 new spark tests. No tests were silently skipped. Owner spark-engineer.

ASSUMPTIONS: the XML files dated 2026-11-29 are from the author's run. I left out the stale TmpDump.xml from Nov 22.
RISKS: I did not review the infra, scripts or Terraform wiring, or whether the Python and Spark sides count objects and bytes the same way.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: spark-engineer repairs F1-F4, then an adversarial re-review
