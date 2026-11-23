HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P08-G3 interruption re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: `git diff --check`, `JUnitCore`, `java --source 17 /dev/stdin`
TEST RESULTS: `JUnitCore` - 35 passed, one ignored.
VALIDATION RESULTS: REQUEST_CHANGES. `git diff --check` - pass.

CLOSED: A 429 followed by interruption during backoff creates two failed receipts with zero vector attempts. Replay publishes both documents. Receipt recovery after a failed work-state update and quarantine after an ambiguous write also passed.

**MAJOR, storage-engineer.** `EmbeddingBatch.scala:365`, `EmbeddingBatch.scala:257`. Interrupt the second Bedrock HTTP call after the first succeeds. The pinned SDK throws `AbortedException` and leaves the interrupt flag set. The batch treats this as an ordinary failure, enters the vector write phase, and attempts ledger calls with the interrupt flag set. The offline SDK probe reproduced two aborted ledger calls, zero receipts, and `InProgress` for both jobs on replay.

ASSUMPTIONS: none
RISKS: Live AWS and unrelated gate changes are outside this review.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Route the SDK cancellation path to storage-engineer under L1.
