HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), standard tier

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: P15-T31-R2, only AccessDeniedException marks a region unhealthy

FILES CREATED: none
FILES MODIFIED:
- /Users/talha/dev/ScholarChain-t1/modules/storage/src/main/scala/scholarchain/storage/embeddings/BedrockTitanEmbedder.scala
- /Users/talha/dev/ScholarChain-t1/tests/module-unit/storage/scholarchain/storage/embeddings/MultiRegionEmbedderSuite.scala

COMMANDS RUN: sbt fmt; sbt storage/test (one sbt at a time).

TEST RESULTS:
- sbt storage/test - pass, 143 passed, 1 ignored (MultiRegionEmbedderSuite 9, 1 new).
- sbt check not run, per the machine instruction.

VALIDATION RESULTS:
- `isDenied` now matches the `AccessDeniedException` class only (the Bedrock error code); the status code alone no longer decides it.
- Any other 403 (for example an expired token) is transient: it is retried in another region only when more than one region is configured, within the same deadline and attempt cap. The region is not marked and no denial is counted. A single region does not retry it, as before.
- The moment a region is marked unhealthy, one slf4j warn line is logged: `embedding region marked unhealthy region=<name> errorCode=AccessDeniedException`. It is logged once per region (guarded by the set add), and carries no text or secret.
- New fake-clock test covers a non-AccessDenied 403: 10 embeds succeed through the primary, nothing unhealthy, denial counter 0, and a single region makes 1 call and fails. Existing R1 tests (AccessDenied marks, primary or all-region 403 fails fast) still pass.

ASSUMPTIONS: the other 403 types in the SDK are plain SdkServiceException with status 403 (the test uses that).
RISKS: with all regions returning a non-AccessDenied 403, the attempt cap (5) bounds the retries. Unhealthy is still never cleared in-process; a restart clears it.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: a quiet `sbt check`, then service-engineer wiring.
