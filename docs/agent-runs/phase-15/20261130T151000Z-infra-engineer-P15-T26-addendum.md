HARNESS: claude-code
MODEL: claude-opus-5-5, effort per work order

Addendum to `20261130T145500Z-infra-engineer-P15-T26.md`.

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P15-T26 addendum: client-mode driver; review MINORs 1 and 2; spark P15-T24 sizing
FILES CREATED: none
FILES MODIFIED: infra/terraform/environments/course/emr.tf, workflow.tf, course.tfvars.example,
tests/pipeline_vector_floor.tftest.hcl; scripts/tests/test_bounded_workflow_render.py
COMMANDS RUN: terraform fmt -check, validate, test (1.17.2); python3 -B -m unittest; bash -n
TEST RESULTS:
- New client-mode tftest run, with integrated set back to cluster mode - Failure! 6 passed, 1 failed
  (it goes red without the fix); restored.
- terraform test (course) - Success! 88 passed, 0 failed
- unittest discover scripts/tests - Ran 552 tests, OK (skipped=3)
VALIDATION RESULTS:
- fmt -check -recursive - FMT-PASS; validate - Success! The configuration is valid.
- bash -n on 17 scripts - pass
- Integrated only: `--deploy-mode client --driver-memory 3g`, 4 x 1 core x 2400m.
  Core node: 4 x (2400 + 384) = 11136 of 11712 MiB, 4 of 4 vCores.
  Primary, 16 GiB, no NodeManager: daemons and OS about 11.7 GiB worst case (NameNode 1.7 GB
  measured); driver 3g + about 0.75 GiB native (64 copy threads) gives about 15.5 GiB.
  Sample, baseline and burst are unchanged (cluster mode, no `--driver-memory`).
- Logs: the driver output moves to `<LogUri>/<cluster>/steps/<step>/stderr.gz`, which
  experiment-engineer already syncs. No script reads container 000001.
- MINOR 1: the guard base is now 15.62 + 0.271 = 15.89, which covers the 0.255 worst-case increase;
  combined stays at most 20.
- MINOR 2: the comments now name the minChunks pins in experiment-engineer's files.
ASSUMPTIONS: Primary daemon heaps other than the NameNode are about 1 GiB each; they were not measured.
RISKS: If the primary runs short of memory, the driver dies with the step. Nothing committed.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer re-review of this delta.
