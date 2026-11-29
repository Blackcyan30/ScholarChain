HARNESS: claude-code
MODEL: Sonnet 5.5 (claude-sonnet-5-5), default effort

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-B1-EXP
FILES CREATED: none
FILES MODIFIED: experiments/phase15-course/validate_drafts.py, test_validate_drafts.py, integrated.json, b-burst.json, a-baseline.json
COMMANDS RUN: unittest (before and after), validate_drafts.py
TEST RESULTS:
- Failing test first: python3 -B -m unittest test_validate_drafts - FAILED (errors=3) before the draft edits.
- python3 -B -m unittest discover -s experiments/phase15-course - pass, 10 tests OK.
VALIDATION RESULTS:
- Validator keeps BOUNDS (102000, 255000) hard-coded and main() cross-checks them against datasets/dataset-manifest.yaml. Drafts now carry dblp_bound_label, accepted_works_floor=100000, minimum (floor) and maximum = bound.
- python3 -B validate_drafts.py - FAIL: "stale pin for datasets/dataset-manifest.yaml".
ASSUMPTIONS: a-baseline reuses the integrated subset, so I gave it the same label and 102000 bound.
RISKS: the stale registry pin comes from the uncommitted manifest edit, not from this change. I did not repin, because the manifest may still change. Repin sha256 in the 7 drafts once it is final. No raw data touched, no AWS, no commit.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: repin after the manifest is final
