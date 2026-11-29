HARNESS: claude-code
MODEL: opus (claude-opus-5-5), high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P15-B1-DATASET-R2 re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git diff 6f40a96 (datasets, tests); unittest discover; validate-manifest.sh; bash -n
TEST RESULTS: python3 -B -m unittest discover -s tests/module-unit/datasets - OK (51 tests)
VALIDATION RESULTS: REQUEST_CHANGES. validate-manifest.sh - PASS (183/0); bash -n - pass.
- F3 OPEN, MAJOR (dataset-engineer). The XML upload is now correct: one put-object with `--checksum-sha256` and `--if-none-match '*'`, a head-object FULL_OBJECT check, and the same hex-to-base64 conversion as `run_bounded_hadoop_step.sh:80` and `emr.tf:193`. The manifest upload is not. `datasets/scripts/fetch-dblp-subset.sh:140` writes the manifest with `aws s3 cp manifest.json`, which sends no If-None-Match header. The `RequireCreateOnlyPipelineWrites` deny at `data.tf:148-159` refuses that on `dblp-subset/*`. Failure input: any default-dest `--run`. The XML is written, the manifest write gets AccessDenied and the script exits 1. That leaves an XML object at the fixed key that cannot be deleted, so every rerun is refused by if-none-match. The contract asks for a conditional PutObject for the manifest too. The test stub (`s3 cp` with a file runs plain `cp`) never checks the header, so the test passes on this broken path.
- R1 CLOSED: `accepted_floors` is 100000 and 250000, and the new test holds.
- Probes that held: the trap removes scratch on success and on failure (asserted). The 256 MiB cap is enforced through `head -c cap+1`. Caps above 5 GiB are refused before curl. Failed reads of the manifest or the sha make the script die. The cloud-only guard runs before mktemp.
ASSUMPTIONS: AWS CLI v2 `s3 cp` adds no If-None-Match on its own.
RISKS: Not reviewed: dblp_subset.py, workflow.tf outside CheckInputSize. Deferred: the dead `if False else` in the floor test; caps up to 5 GiB go past Hadoop's 512 MiB ceiling (the launcher refuses them); b-burst.json floor 100000 (experiment-engineer).
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: dataset-engineer writes the manifest with put-object `--if-none-match '*'` and the stub refuses unconditional writes, then a re-review
