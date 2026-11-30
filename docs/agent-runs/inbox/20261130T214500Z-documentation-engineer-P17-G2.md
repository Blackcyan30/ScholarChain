HARNESS: claude-code
MODEL: Sonnet 5.5 (work order default effort)

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: P17-G2, evaluation TODOs, final report sections, demo Part B replan
FILES CREATED: this report
FILES MODIFIED: docs/evaluation.md, reports/final-report.md, docs/demo-script.md;
Obsidian copy of the demo script refreshed
COMMANDS RUN: reads of the c14 decision notes (2026-11-30 entries) and 2026-11-30 inbox
reports; python reads of the raw EMR steps, cluster summaries and counters; python edits;
awk line check; grep for the em dash; cp and cmp of the demo script
TEST RESULTS: none (docs only)
VALIDATION RESULTS:
- cmp demo-script.md against the Obsidian copy - pass, exit 0
- awk line length over 90 in evaluation.md and final-report.md - pass, 0 lines
- awk line length in demo-script.md, lines I added - pass (older table and command lines
  over 90 remain, untouched)
- em dash grep on the three files - pass, 0 hits
- raw counters and timings quoted in evaluation.md replayed from experiments/ files - pass
- links to experiments, replay index and rag evaluation exist - pass
ASSUMPTIONS: Experiment F final state is unknown (cut at 03:45, then conditional), so
it is marked cut or conditional with TODO(live). The human ran the Z2 release himself,
per the work order; no deploy-engineer report covers that apply.
RISKS: "Orchestrator's missing backend argument" is in no cited source; the final report
holds a TODO(source: orchestrator) slot for date, error text and fix. The Z3 outcome,
loader rerun, ingestion, D, E and cost are TODO(live). Pre-existing long lines in the
demo script were not reflowed. The graph force-redeploy after the cursor key is not in
the sources, so the demo says it is needed.
MANUAL ACTION REQUIRED: orchestrator supplies the backend-argument facts; fill the
TODO(live) slots after the live window.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: live window results, then a final pass over the TODO(live) slots
