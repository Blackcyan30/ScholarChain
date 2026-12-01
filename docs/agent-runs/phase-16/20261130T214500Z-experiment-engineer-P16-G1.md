HARNESS: claude-code
MODEL: Sonnet 5.5 (standard tier, per work order)

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P16-G1
FILES CREATED:
- experiments/phase16-eval/g2_counters.py
- experiments/phase16-eval/seals/g6-agent-runs.json (snapshot seal of docs/agent-runs .md tree)
- experiments/phase16-eval/derived/live/g2-counters/g2-counters.{md,csv}
- experiments/phase16-eval/derived/live/g6/g6-factory-{totals,by-agent,by-phase}.{md,csv}
- experiments/phase16-eval/derived/live/INDEX.md, SLOTS.md
FILES MODIFIED: experiments/phase16-eval/tests/test_regenerate_all.py (one assertion: derived/live/g3 absent, not derived/live, because g6 now legitimately writes there)
COMMANDS RUN: regenerate_all.py replay --check; seal.py; g6_factory.py; g2_counters.py; unittest discover; regenerate_all.py live --check
TEST RESULTS:
- python3 -B -m unittest discover -s experiments/phase16-eval/tests - pass (OK)
- python3 -B experiments/phase16-eval/regenerate_all.py --config inputs.replay.json --check - pass, all 6 match
VALIDATION RESULTS: live config --check: g6 match; g1-g5 refused (placeholders), exit 2 as designed. g2_counters --check match.

Output table (full list also in derived/live/INDEX.md):
| Output | Class |
| g1 ER, replay/g1 | offline replay fixture (no live 100k ER gold or predictions exist) |
| g2 record level, replay/g2 | offline replay fixture |
| g2-counters, live/g2-counters | live 100k counters; hadoop runner-accepted; spark "S3 readback by experiment-engineer, not runner-accepted" (runner FAILED / VALIDATION_FAILED). 5 cross-stage equality checks all match; integrity-violations 0 |
| g3, g4 replay | offline replay fixture |
| g5 replay | offline replay fixture |
| g6, live/g6 | live, snapshot: 976 reports, 192 BLOCKED-ON, 14 FAILED |
| ingestion, D, E (vector/keyword/hybrid), g1/g2 record level live, cost | slot, TODO(live) in live/SLOTS.md |
| E graph-path and community modes | "not available live today" in SLOTS.md |

ASSUMPTIONS: g2 record level needs researchers/works/edges files that the p15 runs did not commit, so a separate counters script was added instead of inventing inputs.
RISKS: g6 seal covers every .md under docs/agent-runs; any new report (including this one) makes g6 --check refuse until resealed under a new seal file. g1, g3, g4 have no sample evidence other than the replay fixtures. No AWS calls made.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: live D, E, ingestion and cost runs fill the SLOTS; reseal g6 at the freeze.
