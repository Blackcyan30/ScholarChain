HARNESS: claude-code
MODEL: opus, effort per work order (standard-tier role default)

Second addendum to `20261130T042902Z-documentation-engineer-P17-T-DEMO-2.md`.
The first addendum is `20261130T043127Z-documentation-engineer-P17-T-DEMO-2-addendum.md`.

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: P17-T-DEMO-2, decisions record after the P17-B1 override
FILES CREATED: none
FILES MODIFIED: docs/agent-runs/human-decisions-2026-11-23.md (new subsection 11 under
"C14 decisions of 2026-11-29, Phase 14 Claude Code session")
COMMANDS RUN:
- `grep -c` for the em dash and `grep -ci pem` on the decisions file
- `awk 'NR>757 && length>90'` on the decisions file
TEST RESULTS: none
VALIDATION RESULTS:
- the em dash count is 0, and the case-insensitive count of the extension letters is 0
  (no real extension anywhere in the file).
- line scan: only the lines inside the verbatim text blocks are over 90 characters
  (767, 792, 799, 805, 806); section 10 keeps verbatim quotes the same way.
- the relative link `../demo-script.md` resolves.
- Recorded: the P17-T-DEMO-2 message, the wildcard certificate message, the P15-B3
  override, both new override lines and the masking note, all from the orchestrator's
  work orders.
ASSUMPTIONS:
- The P15-B3 override is the first paragraph of the DEMO-2 message.
  It is quoted again on its own as one line, as typed in the orchestrator's message.
RISKS: none
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: none
