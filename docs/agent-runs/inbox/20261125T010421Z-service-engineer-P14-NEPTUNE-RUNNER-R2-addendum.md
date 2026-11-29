HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P14-NEPTUNE-RUNNER R2 native response validation
FILES CREATED: This addendum to
`20261125T004700Z-service-engineer-P14-NEPTUNE-RUNNER.md`.
FILES MODIFIED: Service runtime `NeptuneLoadCommand.scala` and its
`tests/module-unit/services/packaged_neptune_load.py` fixture.
COMMANDS RUN:
- `bash scripts/locked-check.sh 'services/testOnly *NeptuneLoadConfigSuite'`
- `bash scripts/locked-check.sh 'services/assembly' check`
- `python3 -I -B tests/module-unit/services/packaged_neptune_load.py` with the sealed
  Spark sample, pinned JDK and newly assembled JAR.
- `python3 -I -B tests/module-unit/services/packaged_smoke.py` with the same JAR.
TEST RESULTS:
- Four focused tests passed and assembly succeeded.
- Full check exited 0 at 19:04:21 CST November 24 in 306 seconds.
- 1,486 passed, three ignored, zero failures.
VALIDATION RESULTS:
- Eight pre-start refusals passed.
- Four malformed acknowledgements each held after one POST and zero status reads.
- Seven invalid status reads preserved the known load ID without another POST.
- Absent and empty failed-feed diagnostics gave the same verified 334-row receipt.
- JAR SHA-256 `aaf0135e882c20b25d918ea383fdf8ee744a598c6fb3f260a9e7c3e916e92505`.
- Packaged query, graph, evidence and worker passed with local stand-ins.
- The query returned and retrieved `evidence:062a161a574f8576fedd8979974e6129`.
ASSUMPTIONS: The native status guard follows the AWS [start][start] and
[status][status] response documentation.
RISKS: Dedicated ECS wiring and managed Neptune execution remain unverified.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent R2 re-review.

[start]: https://docs.aws.amazon.com/neptune/latest/userguide/load-api-reference-load.html
[status]:
  https://docs.aws.amazon.com/neptune/latest/userguide/load-api-reference-status-response.html
