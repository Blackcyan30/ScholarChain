HARNESS: claude-code
MODEL: Sonnet 5.5 (standard tier, per work order)

STATUS: COMPLETE (prepared only; the top-up has two preflight blockers, see RISKS)
OWNER: experiment-engineer
WORK ORDER: P15-T89
FILES CREATED:
- experiments/phase15-course/approved-draft/p15-ingest-100k-2.approved.json (template, placeholders)
- experiments/phase15-course/finalize_topup.py
FILES MODIFIED: none
COMMANDS RUN: read-only file reads; python3 -B py_compile; python3 -B offline validate
TEST RESULTS: none (no sbt)
VALIDATION RESULTS:
- python3 -B -m py_compile finalize_topup.py - pass
- course_window.validate on the template - refused (placeholders are strings), as intended
- same with priorVectors 3000, expectedFirstWrites 7500 - validates
- finalize_topup.py itself NOT run (needs live AWS reads; run at 16:06)
ASSUMPTIONS:
- maxCostUsd 0.54: run 1 was 1.46 x 1.33 = 1.95 for 6600 s; 1800 s gives 0.398 x 4/3 = 0.531, rounded up to 0.54.
- Vector keys are derived (VectorKey.deriveForRun), so re-sent shards overwrite; expectedFirstWrites = chunks - prior.
RISKS:
1. REFUSAL: preflight (check_queues, idle_workers) needs an EMPTY main queue and 0 desired/running workers. Run 1 enqueued all shards, so at its cap the backlog is still queued. A human or infra purge of the queue and a stop of the workers must precede launch (an AWS write, not mine). finalize_topup.py refuses the same way and writes nothing.
2. The runner is pinned to ops.REGION us-east-2; any other Region cannot be used by this runner.
3. minChunks/maxChunks bound the publication's chunk count (it is re-sent whole), not the total. Set to 10000..10500 (run 1's values); the script requires the live chunk count in that range, then total after = chunks.
4. Run 1 must be finished (its own result written) before launch.
MANUAL ACTION REQUIRED (human):
- Gate allows exactly ONE APPROVED-EXPERIMENT-MANIFEST-SHA256 and ONE COST-LIMIT line (gate_fields demands a single match), so REPLACE the run 1 lines, do not add:
  APPROVED-EXPERIMENT-MANIFEST-SHA256: <SHA printed by finalize_topup.py>
  APPROVED-EXPERIMENT-COST-LIMIT-USD: 0.54
  BUDGET-REMAINING-USD: 13.27   (15.22 - 1.95 worst case for run 1; use 15.22 minus run 1's actual spend if known; must be >= 0.54)
- Selection: course_window runs the file passed as --manifest; its bytes must equal main's committed docs/agent-runs/phase-15/approved/<runId>.json, and the gate SHA must equal its digest. So copy the .final.json to approved/p15-ingest-100k-2.json on main, commit with the gate edit, then run with that manifest and the receipt.
- Window: launch + 1800 s + 5 min margin + 45 min <= 00:00Z; latest launch 22:40Z (16:40 CST). A second ingestion in the same window is allowed (no per-window limit); scaling bounds unchanged (max 4, messages 16 > 1 x 4).
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: at 16:06 run python3 -B experiments/phase15-course/finalize_topup.py (--dry-run first); it writes p15-ingest-100k-2.final.json and prints the SHA-256; the human then edits the gate.
