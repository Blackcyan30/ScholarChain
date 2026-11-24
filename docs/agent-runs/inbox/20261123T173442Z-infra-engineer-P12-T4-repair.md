HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P12-T4 first repair, independent release and pipeline scope
FILES CREATED: none
FILES MODIFIED:
- scripts/lib/phase12_ops.py
- scripts/tests/test_phase12_ops.py
COMMANDS RUN:
- `python3 -B -m unittest discover -s scripts/tests -p test_phase12_ops.py`
- Focused aging and missing-manifest reproductions with `unittest -k`.
TEST RESULTS: Original red 14 tests with eight failures, including subtests.
Aging red six invalid accepted values and missing receipt evidence.
The missing-manifest fixture reproduced a false success independently.
Final green 18/18 mocked tests including rollback isolation and zero-task foundation.
VALIDATION RESULTS: Preflight binds exact approved repository@digest and smoke origin.
Active saved plans recheck UTC stop time at apply, with a 10-minute to 8-hour window.
Pipeline accepts only the scoped approved run ID and verifies required receipt pointers.
AWS terminal status and local output validation are separate fields.
ASSUMPTIONS: Main contains the human-authored approval at invocation time.
Run approval names `APPROVED-RUN-ID`, `APPROVED-AWS-ACCOUNT`,
`APPROVED-AWS-PROFILE`, `APPROVED-STATE-MACHINE-ARN`, `APPROVED-RUN-LIMIT-USD`,
commit, environment, estimate and remaining budget.
Smoke approval adds `APPROVED-SMOKE-ORIGIN` to the release gate.
RISKS: C19 holds live plan, application and AWS readback.
P12-B2/B3 remain parked.
MANUAL ACTION REQUIRED: Review and sign the later live plan and one-step spend.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent repair review and Phase 12 local checkpoint.
