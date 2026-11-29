HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5)

STATUS: COMPLETE
OWNER: dataset-engineer
WORK ORDER: P15-B1-DATASET-R1 (fixes F1 to F7 of review R0)
FILES CREATED: tests/module-unit/datasets/test_fetch_dblp_subset.py
FILES MODIFIED: datasets/scripts/fetch-dblp-subset.sh, datasets/scripts/dblp_subset.py, datasets/scripts/common.sh, datasets/dataset-manifest.yaml, datasets/schemas/dblp.md, tests/module-unit/datasets/test_dblp_subset.py
COMMANDS RUN: unittest discover, validate-manifest.sh, bash -n
TEST RESULTS: python3 -B -m unittest discover -s tests/module-unit/datasets - PASS (47 tests, was 32)
VALIDATION RESULTS: bash datasets/scripts/validate-manifest.sh - PASS (183 passed, 0 failed); bash -n datasets/scripts/fetch-dblp-subset.sh - PASS
ASSUMPTIONS: 2% margin. New bounds: integrated-100k 102,000 works, burst-250k 255,000. curl --speed-limit 10240 --speed-time 120, --max-time 1800 (integrated) or 3600 (burst), my sizing, not measured. Python 3.7 floor (walrus removed, version checked).
RISKS: The 2% is an allowance, not a measured reject rate (0 of 24 on the sample). common.sh require_cloud_job accepted only md5sum; it now accepts md5 too (needed to run tests on macOS). No real cloud or stream run. Hadoop reads of the bound prefix may also see .manifest.json and .staging, not checked.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: re-review. Open elsewhere: infra-engineer's launcher owns the ACCEPTED_RECORDS >= 100,000 gate (recorded in manifest as accepted_gate); experiment-engineer must raise maximum_dblp_works in validate_drafts.py (it is 100000).

Findings: F1 margin and manifest bound_margin/accepted_gate. F2 the new test (13 cases with stub curl and aws: refusals, ignored curl exit 23, staging removal on short input, upload failure and size mismatch, manifest last). F3 head-object size check plus reworded claim. F4 pinned URL or pinned s3 copy only, s3 size checked against 1116142729. F5 curl limits, no walrus. F6 manifest reject causes and exit comment. F7 byte-for-byte sample test.
