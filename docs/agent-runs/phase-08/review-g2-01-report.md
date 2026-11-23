HARNESS: codex  
MODEL: gpt-6.2-sol (high)  
STATUS: COMPLETE  
OWNER: code-reviewer  
WORK ORDER: P08-G2  
FILES CREATED: none  
FILES MODIFIED: none  
COMMANDS RUN: `git status --short`, scoped `git diff`, `rg -n`, `nl -ba`, `awk`  
TEST RESULTS: none. The orchestrator owns the local test run.  
VALIDATION RESULTS: REQUEST_CHANGES (NEEDS-REPAIR)

- **MAJOR** `AwsStorageIntegrationSuite.scala:48,90` and `build.sbt:283`. Run `sbt check` with valid Phase 15 variables exported. The check invokes `contractTests/Test/test` and can write AWS fixtures and submit a Neptune load. Require a dedicated live invocation in addition to the profile. Owners: test-engineer for the suite, build-engineer for task isolation.
- **MAJOR** `AwsStorageIntegrationSuite.scala:319,336`. After a successful vector write, let `DeleteVectors` fail before deleting the fixture. `withCleanup` still deletes the S3 object, leaving a vector with a broken provenance URI. Preserve the object and report its identity when vector cleanup is unresolved. Owner: test-engineer.

Read-only probes confirmed that a blank profile skips client creation and an unresolved Neptune load preserves its inputs. Runbook line-length check passed.

ASSUMPTIONS: none  
RISKS: Live AWS behavior and provisioning were outside scope.  
MANUAL ACTION REQUIRED: none  
BLOCKED-ON OWNER: none  
BLOCKED-ON EVIDENCE: none  
NEXT GATE: Repair both findings and verify that `sbt check` stays offline with fixture settings present.
