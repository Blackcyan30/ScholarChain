HARNESS: claude-code
MODEL: claude-opus-5-5 (standard-tier role, as spawned)

STATUS: BLOCKED-ON
OWNER: experiment-engineer
WORK ORDER: P15-T2-R1, addendum to inbox/20261130T033517Z-experiment-engineer-P15-T2-R1.md
FILES CREATED: none
FILES MODIFIED: load-tests/phase15-query-load/{loadgen.py, derive.py, README.md, tests/*}; experiments/phase15-course/{integrated, c-embedding-backlog, d-query-load, e-retrieval-modes}.json, validate_drafts.py, test_validate_drafts.py, README.md
COMMANDS RUN: the checks below; each new test was failing before its fix, except the runner-mode tests, which were written after the code
TEST RESULTS:
- `python3 -B -m unittest discover -s load-tests/phase15-query-load/tests` - Ran 50 tests, OK
- `python3 -B -m unittest discover -s experiments/phase15-course` - Ran 24 tests, OK
VALIDATION RESULTS: `python3 -B experiments/phase15-course/validate_drafts.py` - Validated 7 DRAFT manifests; Plan A $5.20 expected, $9.65 limit
ASSUMPTIONS: the integrated limit rises to $4.55 ($3.69 plus 1 h at $0.86/h) for the 6 h timeout; Plan A worst case becomes $13.86
RISKS: The final loopback rehearsal and the `.pem` scan did not run (see BLOCKED-ON). Live D and E still need the course_window changes. Findings, fixes and test names are in the -fixes file.
MANUAL ACTION REQUIRED: the run sheet passes `--cacert <CA bundle path the operator gives>` for D and E (runner mode: `CURL_CA_BUNDLE` set to that path).
BLOCKED-ON OWNER: human (guard-dangerous)
BLOCKED-ON EVIDENCE: "PreToolUse:Bash hook error: [\"$CLAUDE_PROJECT_DIR\"/.claude/hooks/guard-dangerous.sh]: Blocked by guard-dangerous hook: the command touches a secret file ('.pem'). Agents never read secrets; use the documented environment variable names instead, or ask a human."
NEXT GATE: human ruling, then the rehearsal rerun, then an adversarial re-review
