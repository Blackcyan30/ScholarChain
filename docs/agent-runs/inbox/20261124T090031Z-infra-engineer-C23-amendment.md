HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: BLOCKED-ON
OWNER: infra-engineer
WORK ORDER: C23 memory admission amendment.
FILES CREATED: this report.
FILES MODIFIED: scripts/lib/locked_check.py, scripts/tests/test_locked_check.py.
COMMANDS RUN: python3 -B -m unittest -v scripts.tests.test_locked_check;
bash -n scripts/locked-check.sh; scripts/locked-check.sh -Dsbt.task.cpus=1 check;
test ! -e /tmp/scholarchain-sbt.lock.
TEST RESULTS:
- The three focused memory regressions failed against the original rule.
- `python3 -B -m unittest -v scripts.tests.test_locked_check` passed 10/10.
  Fake time verified immediate warning admission, early relief, and the exact
  600-second critical cutoff with `memory critical for 10 min, running anyway`.
- `scripts/locked-check.sh -Dsbt.task.cpus=1 check` exited 1.
  Formatting and compilation passed. Hadoop passed 132/132. Services passed 61/62.
VALIDATION RESULTS: `bash -n scripts/locked-check.sh` passed.
At host level 2 the wrapper acquired its slot without a pressure wait.
`test ! -e /tmp/scholarchain-sbt.lock` passed after the aggregate.
ASSUMPTIONS: none.
RISKS: The aggregate success marker remains unchanged.
MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: service-engineer.
BLOCKED-ON EVIDENCE: `PackagedStartupSuite.scala:232` expected `(503, 6)` and
obtained `(504, 8)` in the explain evidence-circuit cleanup case.
NEXT GATE: C22 scope review and orchestrator disposition of the existing service test.
