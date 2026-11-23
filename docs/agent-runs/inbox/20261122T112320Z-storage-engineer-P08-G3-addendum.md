HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: P08-G3 SDK interruption repair
FILES CREATED: this report
FILES MODIFIED:
- modules/storage/src/main/scala/scholarchain/storage/embeddings/EmbeddingBatch.scala
- tests/module-unit/storage/scholarchain/storage/embeddings/EmbeddingBatchSuite.scala
COMMANDS RUN: sourced focused storage suite, formatting and `sbt check`;
`git diff --check`; `javap` on pinned SDK exception.
TEST RESULTS: focused suite before fix - FAIL, 1 failed, 20 passed, 1 ignored;
after fix - PASS, 21 passed, 1 ignored.
Sourced `sbt check` - PASS, 536 passed, 7 ignored.
VALIDATION RESULTS: `git diff --check` - PASS.
The mocked SDK abort preserves the interrupt flag and blocks ledger calls with that
flag set; cleanup clears it during receipt writes and restores it before exit.
Both unwritten reservations retry and publish on replay.
ASSUMPTIONS: none.
RISKS: Live Bedrock remains parked under P08-B2; re-review remains pending.
Documentation owner should record cancellation behavior in storage MODULE.md.
MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: none.
NEXT GATE: Adversarial re-review; sbt slot released.
