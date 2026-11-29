HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), per the work order
STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P13-WINDOW-TEARDOWN-R5 (repairs F1-F5 of the R4 review)
FILES CREATED: this report and `...-R5-launcher-contract.md` (launcher order, receipt shape, mapping table).
FILES MODIFIED: scripts/lib/window_teardown.py, scripts/tests/test_window_teardown.py.
COMMANDS RUN: unittest discover (window file, then whole suite), `bash -n`, `git diff --check`. No AWS, Terraform or git write.
TEST RESULTS:
- `SC_TERRAFORM=<t2 terraform> SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests` - pass, 348 run, 3 skipped.
- Window file alone - pass, 103 run (was 81); the new loader, launch-proof and dispatcher tests call the real `verify_loader`.
VALIDATION RESULTS:
- `bash -n scripts/teardown-window.sh` - pass. `git diff --check` on both files - clean.
- Stateful replacements, plan counts, SHA-256, IAM and cost: not applicable, no plan run.
- F1: the receipt is now ECS task facts around the loader's own outcome document, verbatim. Exit and key sets are checked per outcome. Pending is retried in the watch window. Rejected (terminal status, or `LOAD_COMPLETED` with counters) is recorded as failed and allows retirement.
- F2: only `invalid-config` or a task that never ran proves no load; `failed`, `timed-out`, `held-*` hold.
- F3: stopped task with no `startedAt`, no exit code and `TaskFailedToStart` or a start error is failed with load absent; live ECS must agree.
- F4: launch-intent plus watcher seal handshake (see the contract file); after the launch deadline the watcher writes the no-launch receipt itself.
- F5: `retire` refuses a signed Neptune resource ID that differs from the plan's `cluster_resource_id`.
ASSUMPTIONS:
- Launcher and watcher share one filesystem and the launcher follows the contract.
- The launcher captures the container's stdout document and rewrites the receipt as a pending load advances.
RISKS:
- The launcher does not exist; the gate doc and offline handoff text need the new receipt (documentation-engineer).
- A launcher that starts after the watcher sealed is refused, by design.
- Not run live; not reviewed; not committed.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: fresh code-reviewer re-review of R5, then group-end `sbt check`.
