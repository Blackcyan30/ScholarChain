HARNESS: claude-code
MODEL: claude-sonnet-5-5, effort low

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T11
FILES CREATED:
- experiments/phase15-course/approved-draft/p15-spark-100k-1.json
- experiments/phase15-course/approved-draft/p15-ingest-100k-1.json
- docs/agent-runs/inbox/20261130T121500Z-experiment-engineer-P15-T11-checks.md
FILES MODIFIED: none
COMMANDS RUN: run-experiment.sh --course --validate-only (4 times); validate_drafts.py
TEST RESULTS: none (no source change)
VALIDATION RESULTS:
- drafts as filed: both FAIL on placeholders (expected)
- scratchpad fake Spark and fake ingest, validate-only: both PASS
- validate_drafts.py: PASS, 7 drafts
- minChunks 10000, maxChunks 11000 accepted
ASSUMPTIONS:
- Spark maxCostUsd 1.05 as Hadoop; ingestion 1.85 (4 h at $0.45 an hour plus Titan); the
  human gate value must equal each.
RISKS:
- Titan quota unread, 60 rpm assumed; 11,000 chunks take about 3.06 h of the 4 h.
- `--max-vector-documents 11000` is not in any binding yet (infra-engineer); without it
  the runner refuses above maxChunks.
- Ingestion needs about 4 h 50 min of runtime left at launch.
- One Bash report write was blocked by guard-ownership (unexpanded variable in the file
  name); I then used the Write tool with the literal path, which succeeded.
MANUAL ACTION REQUIRED: read the Titan quota; human sets both gate cost limits.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: C'' plan (Spark binding, cap argument), then the Spark readback fills the placeholders
