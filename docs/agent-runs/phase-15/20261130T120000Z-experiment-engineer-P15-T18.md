HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), default effort

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T18 align drafts to signed B'' (cap 10500, target 1, 2 x 27 rpm, B and F cut)
FILES CREATED: docs/agent-runs/inbox/20261130T120000Z-experiment-engineer-P15-T18-diff.md (diffs)
FILES MODIFIED:
- experiments/phase15-course/approved-draft/p15-ingest-100k-1.json (maxChunks 10500, targetPerTask 1)
- experiments/phase15-course/c-embedding-backlog.json (target 1, titan 54 rpm, prerequisites text)
- experiments/phase15-course/validate_drafts.py, test_validate_drafts.py (C constants 1 and 54)
- experiments/phase15-course/README.md (B and F marked CUT, target 1, 54 rpm)
COMMANDS RUN: sed/python edits, validate_drafts.py, unittest, run-experiment.sh --course --validate-only x2
TEST RESULTS:
- python3 -B -m unittest discover -s experiments/phase15-course - pass (25 tests, OK)
VALIDATION RESULTS:
- python3 -B experiments/phase15-course/validate_drafts.py - pass: "Validated 7 DRAFT manifests ..."
- bash scripts/run-experiment.sh --course --manifest <scratchpad fill-spark.json> --validate-only - pass: "experiment manifest shape verified, human approval unchecked, SHA-256 a82e2117...bd65"
- same for fill-ingest.json - pass: SHA-256 a85ffdc5...0b90906 (first try failed only on my fake prefix; fixed to the pipeline-work/.../run_id=<32 hex>/window=YYYY-YYYY form)
- Diffs: see the -diff.md companion.
ASSUMPTIONS:
- The approved drafts hold no rate field; the 2 x 27 rpm = 54 is set in C (titan_requests_per_minute). 10,000 embeds at 54 rpm = 11,111 s, inside 14,400.
- Spark draft has no cap-derived field; unchanged. Cap lives in Terraform.
- Cut B and F: marked in README only. The validator still requires all 7 drafts and the $5.20 / $9.69 totals; no runner step needs B or F manifests (course_window modes run only on a signed manifest).
- integrated/C chunk counts (exactly 10,000) left as is; actual count may be 10,000 to 10,500 under the ingest manifest bounds.
RISKS:
- C/integrated exact_distinct_chunks 10000 vs cap 10500 not reconciled.
- course.tfvars.example still shows max_vector_documents 11000 (infra-engineer).
- The validator's Plan A totals still include B and F; a documentation or validator follow-up could drop them.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: human gate; applied plan must set runtime_worker_backlog_target = 1
