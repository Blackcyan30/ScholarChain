HARNESS: claude-code
MODEL: claude-sonnet-5-5 (Sonnet 5.5), per the work order

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-B1-EXP-R2
FILES CREATED: none
FILES MODIFIED: experiments/phase15-course/{test_validate_drafts.py,validate_drafts.py,b-burst.json,README.md}
COMMANDS RUN: unittest discover; validate_drafts.py
TEST RESULTS: `python3 -B -m unittest discover -s experiments/phase15-course` - OK (16 tests, 5 new); `python3 -B experiments/phase15-course/validate_drafts.py` - Validated 7 DRAFT manifests, subtotal $10.33.
VALIDATION RESULTS: (1) tests run verify_pin and main() on scratch copies; zero-sha pins fail, current drafts pass. (2) reviewed_instance_fleet removed from b-burst.json and the validator; a test rejects it. (3) registry parsed by a line parser tolerating trailing comments, tested. (4) README now says 102,000/255,000 with floors 100,000/250,000.
Cost: drafts sum $10.33 (seven line estimates); infra worst case $16.03 (phase-15 folder copy). They are different bases: the budget-table combined row ($15.62, now $16.03) also holds other rows outside these drafts, plus worst-case EMR/NAT. Prices unchanged.
ASSUMPTIONS: new tests were written with the old validator already passing the stale-pin cases; they close the coverage gap, not a behavior bug.
RISKS: none
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer re-review
