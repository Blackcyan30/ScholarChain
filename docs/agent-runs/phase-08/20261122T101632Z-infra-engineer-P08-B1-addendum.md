HARNESS: codex
MODEL: gpt-6.2-sol, high
STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P08-B1 reviewer repair.
FILES CREATED: this addendum to 20261122T100311Z-infra-engineer-P08-B1.md.
FILES MODIFIED: scripts/run-experiment.sh, scripts/tests/test_run_experiment.py.
COMMANDS RUN: targeted offline tests, full offline suite, bash -n, --help,
getconf NAME_MAX scripts, executable and whitespace checks.
TEST RESULTS: Two targeted tests reproduced four invalid manifest acceptances.
`python3 -B scripts/tests/test_run_experiment.py` - PASS, 10 tests.
VALIDATION RESULTS: `bash -n scripts/run-experiment.sh` - PASS.
`scripts/run-experiment.sh --help` - PASS.
`getconf NAME_MAX scripts` - 255 bytes on the local filesystem.
Executable and trailing whitespace checks - PASS.
ASSUMPTIONS: The 128-byte ASCII run ID cap leaves room below the local component limit.
An approved candidate must contain both timestamp keys with explicit null values.
RISKS: Live execution remains parked under P08-B1/P08-B2.
MANUAL ACTION REQUIRED: none for the offline repair.
BLOCKED-ON OWNER: none for the offline repair.
BLOCKED-ON EVIDENCE: none.
NEXT GATE: Fresh scoped review of the shell script and its offline tests.
