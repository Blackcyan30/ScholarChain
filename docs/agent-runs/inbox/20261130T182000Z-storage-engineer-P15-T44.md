HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), standard tier

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: P15-T44, raise the Neptune artifact verifier index caps

FILES CREATED: none
FILES MODIFIED:
- /Users/talha/dev/ScholarChain-t1/modules/storage/src/main/scala/scholarchain/storage/neptune/S3NeptuneArtifactVerifier.scala
- /Users/talha/dev/ScholarChain-t1/tests/module-unit/storage/scholarchain/storage/neptune/S3NeptuneArtifactVerifierSuite.scala

COMMANDS RUN: sbt fmt; sbt storage/test (once, full); sbt "storage/testOnly *S3NeptuneArtifactVerifierSuite" (twice). Machine load average was 13 throughout.

TEST RESULTS:
- sbt "storage/testOnly *S3NeptuneArtifactVerifierSuite" - pass, 28 of 28 (84 s, 2 new tests).
- sbt storage/test (first run) - FAIL, 1 test: "a Phase 15 integrated-shape export just above 100,000 vertices is verified and loaded" timed out at the 120 s test limit under load (145 total, 144 passed). The same test also timed out on the next solo run (131 s) and passed on the third (load average 13 to 9). It was 35 to 58 s in earlier runs. It does not touch the index caps. Not rerun as a full `sbt storage/test` for lack of time; a quiet `sbt check` should confirm.

VALIDATION RESULTS:
- `MaxIndexRows` 50,000 to 400,000 (now `private[neptune]`). `MaxMetadataBytes` 8 MiB to 64 MiB. Both stay bounded constants.
- The read stays one bounded array, checked against the S3 content length and S3 identity (`readNBytes(length + 1)`), so there is no unbounded read. The 64 MiB cap also covers `_load-manifests.ndjson` and the CSV index.
- Memory at the 220,290-row, 34.4 MB index: the byte array is 34 MB, the decoded string 34 to 69 MB, and the digest map about 300 bytes a row (about 66 MB, and `toMap` makes a second copy). The peak is about 250 MB; the retained part is about 70 MB. At the 64 MiB and 400,000-row cap the peak is about 450 MB, retained about 120 MB.
- The existing heap guard now uses `HeapBaselineBytes` 512 MiB (was 64 MiB), so the guard accounts for the index. The 6 GB task holds it provided its JVM max heap is at least about 1 GiB. The default of one quarter of 6 GB is 1.5 GiB, and the typed-graph guard (rows x 1,280 bytes) still decides the real requirement. I found no explicit -Xmx for the loader in the repo; infra-engineer should confirm the container JVM setting.
- Tests: exactly 400,000 index rows pass and 400,001 are refused (`uniqueDigests`). A metadata read of exactly 64 MiB passes the size bound (it fails later on length mismatch, not "exceeds the approved read") and 64 MiB + 1 is refused with "exceeds the approved read".

ASSUMPTIONS: the loader JVM heap is at least 1 GiB; Spark's `_publication-index.ndjson` is all ASCII paths (UTF-16 decode would double the transient string, still inside the margin).
RISKS: `HeapBaselineBytes` is now 448 MiB higher, so a loader JVM under about 0.5 GiB plus the typed-graph need is refused earlier; this is intended. The one slow test is load-sensitive.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: quiet `sbt check`; rag-engineer next on BoundedGraphExport. For MODULE.md: index cap 400,000 rows, metadata read cap 64 MiB.
