HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: P04-T8+T9 stop-hook verification
FILES CREATED: this addendum to `20261123T154038Z-domain-engineer-P04-T8+T9-addendum.md`
FILES MODIFIED: none
COMMANDS RUN: `source toolchain/env.sh`; `sbt -Dsbt.task.cpus=1 check` under the shared
lock; `test -nt` against both changed Scala files.
TEST RESULTS: `sbt -Dsbt.task.cpus=1 check`
- First run: `Failed: Total 124, Failed 2, Errors 0, Passed 122` in Hadoop.
- `DblpXmlRecordReaderSuite` split-cut and `GraphExportSuite` rerun cases each printed
  `java.util.concurrent.TimeoutException: test timed out after 30 seconds`.
- Isolated retry: 1,157 passed, 3 ignored, 0 failures, 0 errors.
- `markTestRun: 10 project test runs passed`.
VALIDATION RESULTS: `test -nt` passed for both sources. The check wrote the marker at
2026-11-23 15:45:05 UTC.
ASSUMPTIONS: none
RISKS: The original report records the separate Hadoop ORCID producer discrepancy.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent re-review of the contract diff and producer scope.
