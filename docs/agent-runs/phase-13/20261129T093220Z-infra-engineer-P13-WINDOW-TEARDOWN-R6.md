HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), per the work order
STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P13-WINDOW-TEARDOWN-R6 (F1 and R1 of the R5 review, plus the two deferred notes)
FILES CREATED: this report and `...-R6-launcher-contract.md` (replaces the R5 contract; the old file is untouched).
FILES MODIFIED: scripts/lib/window_teardown.py, scripts/tests/test_window_teardown.py.
COMMANDS RUN: unittest discover (window file, then whole suite), `bash -n`, `git diff --check`, read-only reads of NeptuneLoadCommand and SparkNeptuneLoad. No AWS, Terraform or git write.
TEST RESULTS:
- `SC_TERRAFORM=<t2 terraform> SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests` - pass, 362 run, 3 skipped.
- Window file alone - pass, 117 run (was 103).
VALIDATION RESULTS:
- `bash -n scripts/teardown-window.sh` - pass. `git diff --check` on both files - clean.
- Stateful replacements, plan counts, SHA-256, IAM and cost: not applicable, no plan run.
- F1: confirmed in Scala that a re-run reconciles (`Mode.NEW` returns `AlreadySubmitted`, load ID read from the ledger). The contract is now one intent, a numbered `loader.attempt-N.json` before each RunTask, and a receipt with an `attempts` list.
- R1: the verdict uses every attempt. One load ID at most. Once a load ID is recorded, absence is never reported and the load must be terminal, otherwise held (pending last attempt is retried). Every stopped loader task in ECS must be in the receipt. Attempt records versus receipt entries are checked.
- Deferred: whole-second `_STAMP` and intent-before-capture-end are written in the contract.
ASSUMPTIONS: attempt record contents are not read by the watcher (existence and numbering only); the launch cutoff is at or before the capture end (checked at `read_request`).
RISKS: the receipt shape changed (`attempts` list), so the gate doc and offline handoff text still need it (documentation-engineer). The launcher does not exist. Not live-tested, not reviewed, not committed.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: fresh code-reviewer re-review of R6, then group-end `sbt check`.
