HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P13-RELEASE-SCRIPTS R1, adds to the original 20261124T221239Z report
FILES CREATED: scripts/lib/release_schema_check.py
FILES MODIFIED: scripts/lib/release_tools.py, scripts/tests/test_release_tools.py
COMMANDS RUN: focused unittest, uv schema validator, shell syntax, Terraform, Docker preflight
TEST RESULTS:
- `SC_RUN_RELEASE_CLEAN=1 python3 -B -m unittest scripts.tests.test_release_tools`
  passed all 17 tests, including two actual C23-queued cleans in a scratch build.
- The scratch run removed transient outputs twice and retained verified releases and archives.
VALIDATION RESULTS:
- `uv run --offline --no-project --no-python-downloads --script` validated three schemas.
- `bash -n -- <file>` passed for 32 tracked and release shell paths.
- Terraform 1.17.2 recursive `fmt -check`, backend-disabled `init` and `validate` passed.
- Docker preflight accepted `desktop-linux` and uses the local native Docker driver.
ASSUMPTIONS: The validation dependency bootstraps in an isolated uv environment.
RISKS: The successful full package from the clean release checkout remains a later rehearsal.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent re-review and full release rehearsal.

The output paths supersede the original API note.
Packages use `scripts/target/release/<commit>` and archives use
`scripts/target/evidence/<commit>/<run>`.
Evidence selections and staged artifacts can use `target/` or `scripts/target/`.
The archive receipt, artifact schema, and verification options are unchanged.
