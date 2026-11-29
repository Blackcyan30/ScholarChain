HARNESS: claude-code
MODEL: opus (claude-opus-5-5), effort high

All seven findings from the first review are closed and the repair caused no regressions, so I approve.

- **F1 CLOSED.** The bounds are now 102,000 and 255,000, the same in the script, the producer, the manifest and `validate_drafts.py`. Nobody has built the gate that checks Hadoop accepted at least 100,000 works yet; it belongs to infra-engineer's launcher, so it is yours to route.
- **F2 CLOSED.** The fetch script now has 13 offline tests with stub `curl` and `aws`.
- **F3 CLOSED.** After the upload, `head-object` checks the size, the manifest is written last, and the "verified" claim is reworded.
- **F4 CLOSED.** Only the pinned URL or the pinned s3:// copy is accepted, and the copy's size is checked.
- **F5 CLOSED.** curl has a stall limit and a time limit, and Python 3.7 is checked.
- **F6 CLOSED.** The manifest wording and the exit comment are fixed.
- **F7 CLOSED.** A new test checks the sample comes back byte for byte.

The `common.sh` md5 change does not weaken the cloud-only guard. The `SCHOLARCHAIN_CLOUD_JOB=1` check and the s3:// destination check still run first. `stream_md5` and `md5_of` already accepted `md5`.

The new limits combined with `--retry 3` held. If curl stalls and retries, it either fails or sends corrupted gzip. The producer then exits with 2 or 3, the staging object is removed and nothing is promoted.

Deferred:
- `--source-sha256` is recorded in the manifest without being checked.
- The final object is not re-checked after `aws s3 mv`.
- The `common.sh` edit should be listed as a shared change in `STATUS.md`.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P15-B1-DATASET-R1
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: unittest discover, validate-manifest.sh, bash -n, git diff, grep, man curl
TEST RESULTS: python3 -B -m unittest discover -s tests/module-unit/datasets - OK (47 tests)
VALIDATION RESULTS: APPROVE. bash datasets/scripts/validate-manifest.sh - RESULT: PASS (183 passed, 0 failed); bash -n datasets/scripts/fetch-dblp-subset.sh - OK
ASSUMPTIONS: The curl retry-to-stdout behaviour is inferred; the man page does not say.
RISKS: A probe of `--source` and the cloud guard with a stub `aws` was blocked: "Permission for this action was denied by the Claude Code auto mode classifier. Reason: [Destructive or Unwanted Actions]". It was outside the allowed commands and I did not retry it; I read the code instead.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: orchestrator routes the Hadoop accepted-works gate to infra-engineer
