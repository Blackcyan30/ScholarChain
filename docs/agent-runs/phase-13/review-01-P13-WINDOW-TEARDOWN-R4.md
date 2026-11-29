HARNESS: claude-code
MODEL: opus (claude-opus-5-5), high tier, as the work order pins

**Part A, CARRIED pointer finding: CLOSED.** `_verify_live_pointer` (window_teardown.py:319-329) now turns every lookup error and every value mismatch into DRAIN_RETRY. Every route through `observe_window` checks the pointer before or between its two EMR reads, so a retry repeats the whole drain. At the deadline the watcher raises `WindowHeld`, writes a HELD receipt plus the current inventory, and exits 1. No regression found: the pre-claim `verify_fence` still exits nonzero as before, and the post-apply path still writes APPLIED_UNVERIFIED.

**Part B, loader proof requirement lines:**
- Proof tied to release, sample, task definition, ECS cluster and Neptune ID: PASS.
- Running or unknown state holds deletion and keeps receipts and inventory: PASS.
- Terminal load failure recorded as a failure: FAIL (F1).
- Load is terminal or verified absent: FAIL (F2).
- Success path reachable, including when no loader started: FAIL (F1, F3, F4).

**Findings (all NEW, owner infra-engineer)**
- F1 MAJOR, :489, :495-498. The receipt rules do not match the real loader (`NeptuneLoadCommand.scala:156-171`).
  - Exit 4 "rejected" with `LOAD_COMPLETED` (counter mismatch) is held as "inconsistent".
  - Exit 3 "pending" is held at once, not retried. One run submits and reads status once, so this is the usual result.
  - Reproduced against the real `verify_loader` with the test stand-ins.
- F2 MAJOR, :498. A "failed" receipt with `ABSENT` and no load ID is accepted with no proof. The real loader's "held-in-progress" or "held-unknown" (exit 4, no ID) mapped to ABSENT passes, so Neptune can be deleted during a load.
- F3 MAJOR, :516. A task that stopped before its container ran has no container `exitCode`, but the receipt needs an integer, so it is held. Realistic in private subnets (ResourceInitializationError).
- F4 MAJOR, :460. With no receipt (not-started window, launcher never run) the watcher retries "evidence has not been written" until the deadline, then holds. Nothing in the contract says who writes a not-launched receipt.
- F5 MINOR, :1171-1179. LOADER-NEPTUNE-RESOURCE-ID is never checked against the `cluster_resource_id` of the planned Neptune deletion.

**Verdicts**
- Gate pins: their shape is workable.
- The `--loader-evidence` receipt is not workable until it carries the real loader's outcome document and its exit and absence semantics.
- Tests: the stand-in tests cover success, failure and no-launch, readback before apply, and an exact after inventory. The dispatcher tests mock `verify_loader`, so they never run it.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P13-WINDOW-TEARDOWN-R4
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git diff; unittest window and dashboard capture; scratch repro (read-only)
TEST RESULTS: `unittest -p test_window_teardown.py` - Ran 81, OK; `-p test_dashboard_capture.py` - Ran 1, OK
VALIDATION RESULTS: REQUEST_CHANGES - A CLOSED; B F1-F4 MAJOR, F5 MINOR
ASSUMPTIONS: none
RISKS: did not review the live AWS paths, `limited_bytes` symlink handling, or the other uncommitted files
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: infra-engineer repair, then adversarial re-review
