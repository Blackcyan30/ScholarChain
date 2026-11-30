HARNESS: claude-code
MODEL: Sonnet 5.5, effort low (work order)

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-RUN-H2 step 1, draft manifest under new run ID p15-hadoop-100k-2
FILES CREATED: experiments/phase15-course/approved-draft/p15-hadoop-100k-2.json
FILES MODIFIED: none
COMMANDS RUN: sed copy with runId changed; diff -u; python3 -B scripts/lib/course_experiment.py --validate-only; shasum -a 256
TEST RESULTS: none
VALIDATION RESULTS:
- --validate-only - PASS: shape verified, SHA-256 e97022ce5b03823077e2eafe35dc10f7943558c8a01cfc36f79720974b6a856b
- diff -u against the -1 file: one line, runId p15-hadoop-100k-1 -> p15-hadoop-100k-2 (no derived field).
ASSUMPTIONS: the loader has no other field derived from runId.
RISKS: the -1 attempt evidence stays in REL scripts/target (failed, kept). Step 2 not run; waiting for the signature on main.
MANUAL ACTION REQUIRED: human signs run ID p15-hadoop-100k-2 and the SHA on main, copies the file byte for byte to docs/agent-runs/phase-15/approved/.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: human signature, then step 2
