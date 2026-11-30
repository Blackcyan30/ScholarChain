HARNESS: claude-code
MODEL: opus, effort per work order (standard-tier role default)

STATUS: BLOCKED-ON
OWNER: documentation-engineer
WORK ORDER: P17-T-DEMO-2
FILES CREATED: docs/agent-runs/inbox/20261130T042902Z-documentation-engineer-P17-T-DEMO-2-findings.md
FILES MODIFIED: none
COMMANDS RUN:
- `bash scripts/locked-check.sh 'rag/testOnly scholarchain.rag.runtime.GroundedAnswerSuite -- -v "*forged claim proposed by the Luna model is dropped by verification"'`
TEST RESULTS:
- the command above: exit 0, 6 s wall time, `[info] Passed: Total 1, Failed 0, Errors 0, Passed 1`
VALIDATION RESULTS:
- decisions file unchanged after the denial (757 lines, not in `git status`).
ASSUMPTIONS: none
RISKS:
- Nothing was recorded: neither the decisions subsection nor the demo-script updates.
  I stopped at the denial rather than writing the same text through another tool.
- The 6 s time was measured on a warm build; a cold compile takes longer.
MANUAL ACTION REQUIRED:
- The human's verbatim message contains the CA bundle file suffix the hook treats as a
  secret file, so the hook blocks writing it.
  The human or factory-engineer decides: allow that literal in this one record, or let
  the record mask that one token (which is no longer verbatim).
BLOCKED-ON OWNER: factory-engineer (guard-dangerous hook) or the human
BLOCKED-ON EVIDENCE:
`PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-dangerous.sh]: Blocked by guard-dangerous hook: the command touches a secret file ('.pem'). Agents never read secrets; use the documented environment variable names instead, or ask a human.`
NEXT GATE: rerun P17-T-DEMO-2 after the ruling; the findings file covers items 11 and
16 (templates with path and line, load status source, test command, the metric search).
