HARNESS: claude-code
MODEL: opus (claude-opus-5-5), high tier
Addendum to 20261130T040547Z-infra-engineer-P15-T1-R1.md

STATUS: BLOCKED-ON
OWNER: infra-engineer
WORK ORDER: P15-T1-R1, resumed under the C14 override for P15-B3
FILES CREATED: target/infra-engineer/de_tests.py (scratch, not tracked)
FILES MODIFIED: scripts/lib/course_window.py
COMMANDS RUN: none beyond the edit
TEST RESULTS: none run; the test file is unchanged since R0, so it fails against the code
VALIDATION RESULTS: none
ASSUMPTIONS: none
RISKS:
- New in course_window.py:
  - plan.json carries `workload.derivationSha256`.
  - Every live run must end 5 min plus the 45-minute recording window before `runtimeStopAt` (G5).
  - D and E refuse unless query and graph each run at least one task (G6).
- Not applied, because they were in the denied command:
  - the `WAIT_SLICE_SECONDS` constant (the 30 s grace already meets the at-least-25 s rule);
  - the whole test splice (the CA bundle file `ca-bundle.txt`, the real committed-generator
    E rehearsal, the D plan-only check, the process-group and pre-check tests).
- Still open: findings 3, 4 and 5, the teardown "recording done" gate, the G6 tfvars lines
  and the run-sheet lines.
- The tree is inconsistent: do not commit.
MANUAL ACTION REQUIRED: let the test edit remove the R0 fake path string
`/fixture/<name>.pem` in scripts/tests/test_course_window.py. Because of that string in its
old text, the Bash edit is denied.
BLOCKED-ON OWNER: human (guard-dangerous hook; factory-engineer for any rule change)
BLOCKED-ON EVIDENCE: "PreToolUse:Bash hook error: [\"$CLAUDE_PROJECT_DIR\"/.claude/hooks/guard-dangerous.sh]: Blocked by guard-dangerous hook: the command touches a secret file ('ca.pem'). Agents never read secrets; use the documented environment variable names instead, or ask a human."
NEXT GATE: resume with an approved way to make that one edit, then run every check.
