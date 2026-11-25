HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: P17-DEMO-RUNSHEET
FILES CREATED: `reports/demo-run-sheet.md` and this report.
FILES MODIFIED: `README.md` deliverable index and the S3 Vectors command in
`docs/agent-runs/phase-14/offline-handoff.md`.
COMMANDS RUN: Scoped Git, Python, Bash rehearsal, guard fixture and queued RAG tests.
TEST RESULTS:
- `python3 -B .claude/hooks/test_guard_dangerous.py -v -k test_real_flags_still_block`
  passed its one safe fixture test.
- `bash scripts/locked-check.sh 'rag/testOnly *GroundedAnswerSuite'` passed 25 tests.
- The taped-display Python wrapper returned HTTP 200 for query, evidence and explain.
  The exact bc1 package returned seven distinct coauthors and eight verified IDs.
- `packaged_smoke.py` exited 0 and reported graph paging, vector retrieval and
  one acknowledgement after worker redelivery.
VALIDATION RESULTS:
- `scripts/archive-evidence.sh verify` exited 0 on the exact bc1 archive.
- Python checked 20 deliverables, seven command blocks and 86 repository links.
- Scoped `git diff --check` and Markdown format passed.
- The S3 Vectors page and JSON input options match official documentation.
ASSUMPTIONS: Narration targets 10:45 and uses the retained sealed sample.
RISKS: Managed proof, the final video and submission identifiers remain open.
MANUAL ACTION REQUIRED: Human records, uploads, merges, tags and submits.
BLOCKED-ON OWNER: none for documentation.
BLOCKED-ON EVIDENCE: none for documentation.
NEXT GATE: Independent run-sheet review.
