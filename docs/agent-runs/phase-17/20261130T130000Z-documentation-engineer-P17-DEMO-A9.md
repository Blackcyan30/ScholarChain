HARNESS: claude-code
MODEL: Sonnet 5.5 (work order)

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: P17-DEMO-A9, rewrite A9 and A10 of docs/demo-script.md
FILES CREATED: this report
FILES MODIFIED: docs/demo-script.md (A9, A10, table row 9, gap G1)
COMMANDS RUN: jq and gzip -dc on experiments/p15-hadoop-100k-2/raw (no AWS); awk line check
TEST RESULTS: none
VALIDATION RESULTS:
- jq cluster-summary.json - PASS: j-0476320106TQFZCU2QHB, emr-7.14.0, 1 MASTER + 1 CORE m6g.xlarge
- jq steps.json - PASS: "Bounded DBLP J01 J07 J08 J09" COMPLETED
- gzip -dc controller.gz | tail -1 - PASS: "Step succeeded with exitCode 0 and took 490 seconds"
- counters read from J01, J07, J08, J09 files - PASS, match the run report
- awk length>90 - one pre-existing long line (B16 area) left; none in A9 or A10; no em dash
ASSUMPTIONS: publication SHA is the _PUBLICATION_SUCCESS sha256 ba24d73a...; its sha256 verified by shasum
RISKS: only J01, J07, J08, J09 have counter files (the step ran those four), so "J01 to J09" is stated as four stage files; zcat fails on macOS, gzip -dc used; A10 values are all TODO, nothing observed
MANUAL ACTION REQUIRED: fill A10 after p15-spark-100k-1 is filed
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: p15-spark-100k-1 evidence filing (P17-T8)
