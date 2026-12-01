HARNESS: claude-code
MODEL: claude-opus-5-5 (standard-tier role, as spawned)

STATUS: BLOCKED-ON
OWNER: experiment-engineer
WORK ORDER: P15-T2-R1 (repair of review-P15-T2-R0, plus the P15-T1 additions)
FILES CREATED: none
FILES MODIFIED: load-tests/phase15-query-load/{loadgen.py, tests/fake_query_server.py, tests/test_loadgen.py, tests/test_derive.py}. The repair stopped partway, so these files are in an intermediate state.
COMMANDS RUN: `python3 -B -m unittest discover -s load-tests/phase15-query-load/tests`
TEST RESULTS:
- the command above: Ran 42 tests, FAILED (failures=6, errors=5). This was taken after the stop. The failing tests are the new R1 tests plus 2 older tests (the timeout-denominator test and the E wall-clock test), which already use the R1 deadline and file names.
VALIDATION RESULTS: not rerun. The manifests and the validator are unchanged since R0.
ASSUMPTIONS: none
RISKS:
- Done in loadgen.py:
  - `send` now has a whole-request watchdog, and every parse failure becomes a raw row (MAJOR 1, MAJOR 2).
  - A live run sends the token only to the ALB host.
  - The manifest must pin derive.py.
  - The provenance fields go into the plan.
  - `seal` now takes the lock.
- Not done:
  - The rewrite of run_level, run_d, run_e and main: joins, exit 3 after a send, summary.json, and E rows renamed to requests.jsonl.
  - The runner `--plan/--out` mode for course_window.py.
  - All derive.py fixes (MAJOR 3 and the derive MINORs).
  - The C and integrated manifests: backlog target 4 and about 16 messages, per the P15-T1 findings.
  - The README interface and the validator.
- Mismatches with course_window.py that I found:
  - plan.json carries only `questionsSha256` and `benchmarkSha256`, never the question or benchmark text. The generator runs from a scratch copy and cannot read the repository, so the runner must add that text.
  - E POST rows must go in requests.jsonl.
  - The retrieval limits and the evidence-read caps are not in the workload.
MANUAL ACTION REQUIRED: the human decides whether a Python source that names the CA bundle file (an argparse help string) may be written through Bash. If not, I resume with that string removed.
BLOCKED-ON OWNER: human (hook guard-dangerous; factory-engineer if the pattern needs a change)
BLOCKED-ON EVIDENCE: "PreToolUse:Bash hook error: [\"$CLAUDE_PROJECT_DIR\"/.claude/hooks/guard-dangerous.sh]: Blocked by guard-dangerous hook: the command touches a secret file ('alb-cert.pem'). Agents never read secrets; use the documented environment variable names instead, or ask a human."
NEXT GATE: human ruling on the denial, then resume R1 from the "not done" list
