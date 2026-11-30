HARNESS: claude-code
MODEL: claude-opus-5-5 (storage-engineer, per the work order)

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: P15-T5
FILES CREATED:
- tests/module-unit/storage/scholarchain/storage/neptune/IntegratedGraphShape.scala
- docs/agent-runs/inbox/20261130T063043Z-storage-engineer-P15-T5-limits.md
FILES MODIFIED:
- modules/storage/src/main/scala/scholarchain/storage/neptune/S3NeptuneArtifactVerifier.scala
- tests/module-unit/storage/scholarchain/storage/neptune/S3NeptuneArtifactVerifierSuite.scala
COMMANDS RUN:
- `bash scripts/locked-check.sh "storage/testOnly ...S3NeptuneArtifactVerifierSuite"`
- `bash scripts/locked-check.sh storage/scalafmt storage/Test/scalafmt`
- `bash scripts/locked-check.sh check` (twice)
TEST RESULTS:
- Repro before fix: `storage/testOnly ...Suite` - fail: "typed graph parts are incomplete
  or outside the bounded export" at S3NeptuneArtifactVerifier.scala:149.
- After fix: `storage/testOnly ...Suite` - pass: "Passed: Total 26, Failed 0".
- `bash scripts/locked-check.sh check`, attempt 1 - fail: the hadoop GraphExportSuite
  case "two bounded sample runs produce equal typed exports" timed out (87 s against 30 s)
  while the machine was under load.
- `bash scripts/locked-check.sh check`, attempt 2 - pass: "markTestRun: 10 project test
  runs passed"; 1,708 passed, 3 ignored, 0 failed.
VALIDATION RESULTS: bounds, the heap measurement, the sizing and the limits sweep with
file and line are in the -limits attachment.
The bounds are 3,264,000 typed rows (102,000 works x 32), a 4.67 GiB read budget, 512 MiB
for each object and a JVM heap guard.
Sources: S3 Vectors limits and Fargate sizes (links in the attachment).
ASSUMPTIONS: 18 to 25 typed rows a work; the 24-work sample gives 19.4.
RISKS:
- The integrated load is still refused: the 512 MiB loader task admits about 262,000
  typed rows (infra-engineer).
  NeptuneLoadCommand's 35 s and 4 s bounds refuse it too (service-engineer).
- Not done: Fargate timing, and a streaming verifier.
- The verifier suite now takes about 60 s.
- MODULE.md notes: a package-private heap constructor; the public constructor is
  unchanged.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: route the task size to infra-engineer (1 vCPU, 6 GB) and the 35 s advance
bound to service-engineer; code review.
