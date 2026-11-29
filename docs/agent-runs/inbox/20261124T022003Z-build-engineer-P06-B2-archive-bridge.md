HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: P06-B2 packaged archived-input publication probe
FILES CREATED: This report and [handoff][handoff].
FILES MODIFIED: None in the worktree.
COMMANDS RUN:
- Isolated sbt `sparkAnalytics/testOnly *SparkExportSuite *CloudExportPublicationSuite`,
  `sparkAnalytics/assembly`, classpath exports, per-session Spark 4.1.3.
- `python3 bridge-probe/run-actual-bridge.py cloud` and `local`.
- `python3 bridge-probe/verify-receipt.py`, SHA-256 and Parquet footer verification.
TEST RESULTS:
- Focused sbt suite passed 14/14.
- Packaged CLI published and independently verified 677 payloads and 3,429,985 bytes.
- Unchanged local `SparkFixtureReplay` and prefix-adapted scratch replay of published
  bytes passed. Both verified 42 manifests, 562 nodes, 752 edges, 334 coauthors,
  64 works, 664 Dynamo rows, and 469 embeddings. Counters were byte-identical.
VALIDATION RESULTS:
- Java 17, Scala 3.3.9, Spark 4.1.3, external Scala library and reflect 2.13.17.
- Assembly SHA-256 `da43f3215b343767173ff79d82425d71479e6c94fda9f0fd794f027ed2f8d719`.
- Actual four-source J09 v2 and archived Phase 5 run supplied 72 decisions. The two
  J01 parents use different policies; all 24 work and 59 mention records match
  after stripping provenance. Older same-parent J09 correctly failed v2 policy.
ASSUMPTIONS: Archived decisions represent the earlier Phase 5 snapshot.
RISKS: File-backed connector only. Actual EMR/S3 and later inventory args untested.
MANUAL ACTION REQUIRED: None for this offline proof.
BLOCKED-ON OWNER: None.
BLOCKED-ON EVIDENCE: None.
NEXT GATE: Rebuild the coordinated inventory revision before a cost-approved run.

[handoff]: 20261124T022003Z-build-engineer-P06-B2-archive-bridge-handoff.md
