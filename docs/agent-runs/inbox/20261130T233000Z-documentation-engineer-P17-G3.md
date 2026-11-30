HARNESS: claude-code
MODEL: Sonnet 5.5 (work order default effort)

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: P17-G3, phase folders 15 to 17, TODO(live) fill, RCA list, STATUS.md
FILES CREATED: docs/agent-runs/phase-15/prompt.md, phase-16/prompt.md, phase-17/prompt.md
(reconstructed records), phase-report.md in each of the three, phase-17/status-history.md,
docs/agent-runs/phase-16/ (new folder), inbox file
20261130T233000Z-documentation-engineer-P17-G3-human-files.md (commit.txt and gate texts)
FILES MODIFIED: STATUS.md, docs/evaluation.md, reports/final-report.md,
docs/demo-script.md (four evidence links); Obsidian copy refreshed
COMMANDS RUN: mv of 225 reports (208 to phase-15, 4 to phase-16, 13 to phase-17, unchanged);
python edits; link and line checks; cp and cmp
TEST RESULTS: none (docs only)
VALIDATION RESULTS:
- cmp demo-script.md against the Obsidian copy - pass, exit 0
- link check on STATUS.md, evaluation.md, final-report.md - pass, 0 missing
- line length over 90 and em dash on the edited prose - pass (only link and table lines
  exceed 90)
- inbox P15 to P17 files left - 3 on purpose (see RISKS) plus the human-files file
ASSUMPTIONS: phase from the task ID in the file name; commit SHAs from git log.
RISKS: Left in the inbox because other files point at them: P15-T0-CUTS-list
(experiment drafts) and the P17-T5 diff and report (awaiting ratification). About 460
older inbox files (phases 4 to 14) were out of scope and not moved. The two run-logs
were not written for phases 15 to 17. The human-files proposals use 0c882240 for phase
17; replace it with the phase-end commit. I ran no replay of the live commands.
Network-free reads only. My G2 and G2-R1 reports moved to phase-17.
MANUAL ACTION REQUIRED: human commits, then writes commit.txt and human-gate.md.
BLOCKED-ON OWNER: human
BLOCKED-ON EVIDENCE: none
NEXT GATE: human commit and gate files
