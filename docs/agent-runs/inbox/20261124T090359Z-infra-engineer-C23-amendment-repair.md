HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: C22 repair of two C23 memory admission findings.
FILES CREATED: this report.
FILES MODIFIED: scripts/lib/locked_check.py, scripts/tests/test_locked_check.py.
COMMANDS RUN: python3 -B -m unittest -v scripts.tests.test_locked_check;
bash -n scripts/locked-check.sh; scripts/locked-check.sh -Dsbt.task.cpus=1 sbtVersion;
test ! -e /tmp/scholarchain-sbt.lock.
TEST RESULTS: The transient probe timeout and process startup overrun both failed
before repair: exit 1 and launch at simulated t=603, respectively.
`python3 -B -m unittest -v scripts.tests.test_locked_check` passed 14/14.
The deadline cases launched at t=600 with the requested message. Invalid and missing
initial pressure failed closed. TERM during a critical wait released the lock.
VALIDATION RESULTS: `bash -n scripts/locked-check.sh` passed.
`scripts/locked-check.sh -Dsbt.task.cpus=1 sbtVersion` exited 0 on Darwin with sbt 1.13.1.
`test ! -e /tmp/scholarchain-sbt.lock` passed afterward.
The native kernel read is at scripts/lib/locked_check.py:43 and the timeout handling
is at line 214. Regression tests start at scripts/tests/test_locked_check.py:233.
ASSUMPTIONS: none.
RISKS: The aggregate retains the existing P10-T7 failure from the amendment run.
MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: none.
NEXT GATE: Fresh C22 re-review of the two repairs.
