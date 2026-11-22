HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5)
STATUS: COMPLETE
OWNER: dataset-engineer
WORK ORDER: P03-T5c (group B)
FILES CREATED: none
FILES MODIFIED: datasets/dataset-manifest.yaml, datasets/README.md, datasets/scripts/{common.sh,fetch-dblp.sh,fetch-openalex.sh,fetch-crossref.sh,fetch-orcid.sh,make-samples.sh,validate_manifest.py,selftest-validate-manifest.sh}
COMMANDS RUN:
- dry runs and refusal cases of the fetch scripts (no --full executed)
- bash -n on every script
- curl HEAD on the OpenAlex bucket
- validator and self-test
TEST RESULTS:
- bash datasets/scripts/validate-manifest.sh: PASS (179 passed, 0 failed)
- bash datasets/scripts/selftest-validate-manifest.sh: PASS (10 cases; 3 new for cloud-only and cap)
- bash -n datasets/scripts/*.sh: PASS
VALIDATION RESULTS:
- Six decisions are recorded in the manifest's `resolved_questions` with decision and date 2026-11-21. They are removed from unresolved, which now has 9 questions.
- OpenAlex region: anonymous HEAD of https://openalex.s3.amazonaws.com/ returned x-amz-bucket-region us-east-1 (bucket-root URL only). Reads from us-east-2 are therefore cross-region.
- The cross-region rate was not read at a source; I recorded it as counted at the phase 15 sign-off.
- Every `--full` now requires `--dest s3://${RAW_BUCKET}/...` plus SCHOLARCHAIN_CLOUD_JOB=1, and refuses local paths and `--out`.
- Local cap is 100 MiB per run (`enforce_local_cap`); the sample ceiling is 32 MiB. Dry runs print where data would land.
- Each manifest entry has `retrieval.cheapest_bounded_plan`.
ASSUMPTIONS:
- The "inbound internet transfer is free" claim was not re-read this phase; the manifest says so.
RISKS:
- The cloud streaming path (`aws s3 cp -`) is untested, as ordered.
- The Crossref `--full` uses cloud scratch disk plus `aws s3 sync`.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-review, then the phase 15 cost sign-off