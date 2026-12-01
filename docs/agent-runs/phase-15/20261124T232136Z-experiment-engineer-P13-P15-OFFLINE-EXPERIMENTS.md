HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P13-P15-OFFLINE-EXPERIMENTS
FILES CREATED: `experiments/phase15-course/` contains seven JSON drafts, `README.md`
and `validate_drafts.py`. This report.
FILES MODIFIED: none
COMMANDS RUN: Python draft validator, in-memory adverse input probes, awk, and Git diff.
TEST RESULTS: `python3 -B experiments/phase15-course/validate_drafts.py` passed all seven
drafts and both local file pins. In-memory Python probes rejected all 11 invalid cases.
VALIDATION RESULTS: `git diff --check -- experiments/phase15-course` and line checks
passed. Draft costs are $3.69 integrated and $1.50, $3.34, $0.45, $0.75, $0.30, $0.30
for A-F. The subtotal is $10.33. Planning evidence and raw locations are in the drafts.
Scale events, throughput, latency and errors await execution. No raw run was created.
ASSUMPTIONS: 20 equal backlog shards, 600 POSTs assigned 100/100/200/200, and bounded
evidence reads are proposed planning bounds. Running configurations require review.
RISKS: The larger producer and serving limits, ECS policies, experiment dispatch, and
archive receipt ingestion are outstanding. No managed run or AWS call was made.
MANUAL ACTION REQUIRED: Separate run-specific human approval before account access or
spend.
BLOCKED-ON OWNER: none for drafting
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent draft review. Infra-engineer owns operations runner changes.
