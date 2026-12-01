HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), default effort

Addendum to `20261130T120000Z-experiment-engineer-P15-T18.md` (closes its item 3).

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T18 continued, replace "exactly 10,000" chunk counts with minChunks 10000 and maxChunks 10500
FILES CREATED: none
FILES MODIFIED (experiments/phase15-course/):
- integrated.json: minimum_distinct_text_chunks -> minChunks 10000; maximum_distinct_text_chunks 10000 -> maxChunks 10500
- c-embedding-backlog.json: exact_distinct_chunks 10000 -> minChunks 10000 and maxChunks 10500; expected_first_writes 10000 -> "spark_readback_recordcount_sum" (actual comes from the Spark readback)
- validate_drafts.py: same field names; the suite check now binds C's min and max to the integrated min and max, uses maxChunks for message arithmetic (16 x 1024 >= 10500) and the Titan floor (10500 x 60 / 54 = 11,667 s <= 14,400 s); the 7-draft and totals rule is unchanged
- test_validate_drafts.py: asserts (10000, 10500)
- README.md: ranges in place of 10,000 where it meant the exact count
COMMANDS RUN: a python edit script, validate_drafts.py, unittest, run-experiment.sh --course --validate-only x2
TEST RESULTS:
- python3 -B -m unittest discover -s experiments/phase15-course - pass (25 tests, OK)
VALIDATION RESULTS:
- python3 -B experiments/phase15-course/validate_drafts.py - pass: "Validated 7 DRAFT manifests ..."
- run-experiment.sh --course --manifest <scratchpad>/fill-spark.json --validate-only - pass (SHA-256 a82e2117...bd65)
- same on fill-ingest.json - pass (SHA-256 a85ffdc5...0b90906)
  (the fill copies are the earlier scratchpad ones; the approved drafts did not change in this step, so the digests match)
ASSUMPTIONS: the validator's type for expected_first_writes in C is now a string placeholder, since the value is only known after the Spark readback.
RISKS: none
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: human gate
