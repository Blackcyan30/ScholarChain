HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P13-CLEAN-CHECK-SMOKE
FILES CREATED: `scripts/lib/release_smoke.py`, `scripts/tests/test_release_smoke.py`
FILES MODIFIED: `scripts/lib/release_tools.py`, `scripts/tests/test_release_tools.py`,
`scripts/smoke-test.sh`
COMMANDS RUN: Focused Python regressions, Bash syntax, three CLI help paths and diff.
TEST RESULTS: `python3 -B -m unittest scripts.tests.test_release_smoke
scripts.tests.test_release_tools scripts.tests.test_phase12_ops` - 77 run, 76 passed,
one opt-in queue test skipped.
The missing scratch directory and both Docker digest regressions failed before repair.
VALIDATION RESULTS: Scoped `git diff --check` and `bash -n scripts/smoke-test.sh` passed.
`bash scripts/smoke-test.sh --offline --help` and `--release-live --help` passed.
The local image records its verified configuration digest and an independently exposed
manifest digest when available.
ASSUMPTIONS: The exact package comes from the clean checkout's `scripts/package.sh`.
Offline smoke publishes `scripts/target/smoke/<commit>/offline-smoke.json` by default.
RISKS: Shared Scala check and exact clean release replay are with the orchestrator.
No live HTTP, Terraform plan or AWS verification was performed.
MANUAL ACTION REQUIRED: Separate signed approval is required for `--release-live`.
It binds the exact question, HTTPS origin, image digest and verified deployment receipt.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent source review and exact clean checkout rehearsal.
