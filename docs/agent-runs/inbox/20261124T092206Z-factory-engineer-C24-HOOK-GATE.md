HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: factory-engineer
WORK ORDER: C24 Step 3 hook ratification draft at d559aa0.
FILES CREATED: This report and its adjacent `-diff.diff` attachment.
FILES MODIFIED: Draft only. Complete matrix and test diff in the attachment.
COMMANDS RUN: `git diff --check`, `git apply --check`, and reverse scratch check.
TEST RESULTS:
- `python3 -B -m unittest discover -s .claude/hooks -p test_guard_dangerous.py`
  passed 10 tests. Baseline reproduced 16 failing assertions.
- `python3 -B -m unittest discover -s .claude/hooks -p test_guard_ownership.py`
  passed 30 tests. Baseline reproduced unowned scratch.
VALIDATION RESULTS:
- `validate-agent-files.sh` passed 1,279 one-writer paths. `render.sh --check`
  matched 44 adapters. Parsed 4 JSON and 20 TOML files. Eight shell scripts passed
  `bash -n` and executable checks. `git check-ignore` confirmed root scratch stays ignored.
- `.agents/routing-suite.sh` passed 158/158 in Claude (37s) and Codex (42s).
- Both harnesses share the dangerous hook, which distinguishes query data from
  executable commands and file operands. Its fixture covers each allowed/denied pair.
- Matrix names the orchestrator for root scratch. The ownership hook applies that
  row to explicit writes, its fixture exercises both roles, and the validator audits it.
ASSUMPTIONS: The proposed scratch assignment is for human ratification.
RISKS: Executable policy probes used inert JSON in a disposable checkout.
MANUAL ACTION REQUIRED: Ratify the exact diff, restart both harnesses, and run probes.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: none.
NEXT GATE: Human constitutional ratification.
