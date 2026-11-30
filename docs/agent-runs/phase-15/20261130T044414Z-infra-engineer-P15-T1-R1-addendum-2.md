HARNESS: claude-code
MODEL: opus (claude-opus-5-5), high tier
Second addendum to 20261130T040547Z-infra-engineer-P15-T1-R1.md (C14 overrides P15-B3, P15-B4)

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P15-T1-R1, findings 1 to 6, plus the loader sweep items and demo gaps G5 and G6
FILES CREATED: scripts/tests/test_recording_gate.py; inbox/20261130T044414Z-infra-engineer-P15-T1-R1-addendum-2-run-sheet.md
FILES MODIFIED: scripts/lib/{course_window.py, corpus_fetch.py, window_teardown.py}; scripts/tests/{test_course_window.py, test_corpus_fetch.py}; infra/terraform/execution.md; course/{runtime_variables.tf, course.tfvars.example, tests/phase15_operations.tftest.hcl}
COMMANDS RUN: terraform fmt -check, init -backend=false, validate, test; unittest discover; bash -n scripts/*.sh
TEST RESULTS:
- unittest discover -s scripts/tests (SC_TERRAFORM set) - Ran 511 tests, OK (skipped=3)
- terraform test - Success! 42 passed, 0 failed.
- The new corpus-fetch drift tests and the recording-gate test failed first, then passed.
  The window tests followed the code (see the R1 report).
VALIDATION RESULTS: no stateful change; no plan (offline order); no IAM change in this repair.
- terraform validate - Success! The configuration is valid.
- fmt -check passed; bash -n passed for every script.
ASSUMPTIONS: the real-generator rehearsal reads the HEAD blobs of load-tests/phase15-query-load.
RISKS:
- Finding 3 is fixed by correcting the claim, not by a guard.
  Target tracking can still stop one of two busy tasks; the guard would be ECS task
  scale-in protection, which is service-engineer work.
- Finding 4 is fixed by dropping the "set null" claim.
  The fetch resources stay retained and inert until a reviewed cleanup change adds them.
- G6: the worker needs desired count 1 to get its range, and the ingestion refuses until it
  has scaled in to 0.
- The CA bundle test file is a runtime temp `ca-bundle.txt`, never in the repo.
- Both C14 override edits were used only as approved.
MANUAL ACTION REQUIRED: none now. At the Phase 15 gate, use the run-sheet lines in the
companion file, and sign `RECORDING-DONE-UTC` before the teardown.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: adversarial re-review of P15-T1-R1.
