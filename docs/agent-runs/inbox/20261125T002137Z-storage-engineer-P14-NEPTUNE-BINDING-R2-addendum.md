HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: BLOCKED-ON
OWNER: storage-engineer
WORK ORDER: P14-NEPTUNE-BINDING, C22 R1 and R2, amending the [author report][original].
FILES CREATED: this addendum.
FILES MODIFIED: `NeptuneCsv.scala`, `S3NeptuneArtifactVerifier.scala`,
`S3NeptuneArtifactVerifierSuite.scala`.
COMMANDS RUN: C23 `storage/scalafmt`, `storage/Test/scalafmt`, `storage/test`,
targeted `storage/testOnly`, and `jshell` with compiled storage classes.
TEST RESULTS:
- R1 `storage/testOnly` reproduced a resealed substituted researcher that reached
  submission. R2 `storage/testOnly` reproduced two accepted populated-property drops.
  Each red case expected `IllegalArgumentException` but evaluated successfully.
- C23 `storage/test` passed 116 tests for R1 and 119 for R2, one ignored each.
- Shared C23 `check` for R1 passed 1,479 tests, three ignored.
- Shared C23 `check` for frozen R2 is still running.
VALIDATION RESULTS: `git diff --check` passed for storage sources and tests.
`jshell` verified the actual four-shard Spark v4 export through both APIs.
It returned 334 typed graph rows and 107 coauthor supports.
Two facade invocations used one simulated start and two simulated status reads.
Canonical rows cover every typed vertex, edge, provenance field and populated property.
ASSUMPTIONS: The accepted layouts are the current Spark and storage encoder layouts.
RISKS: The signed private runner and native AWS proof remain open.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: orchestrator
BLOCKED-ON EVIDENCE: `target/p14-neptune-facade-r2-shared-check.txt` still running.
NEXT GATE: Observe the R2 shared check result before committing.

[original]: 20261125T000023Z-storage-engineer-P14-NEPTUNE-BINDING.md
