HARNESS: claude-code
MODEL: opus (claude-opus-5-5), effort high, per the work order

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P14-SWEEP-INFRA (C22 rule 8 sweep, HEAD aaa119e)
FILES CREATED: none
FILES MODIFIED: scripts/lib/neptune_loader_launch.py, scripts/lib/course_cleanup.py,
scripts/lib/window_teardown.py, infra/terraform/environments/course/workflow.tf,
scripts/tests/test_neptune_loader_launch.py, scripts/tests/test_course_cleanup.py,
scripts/tests/test_window_teardown.py, scripts/tests/test_bounded_workflow_render.py
COMMANDS RUN: unittest per module (each new test failed first), unittest discovery,
bash -n, bash scripts/locked-check.sh check. No AWS calls.

| Item | Result | Test |
|---|---|---|
| 1 OperationError after RunTask | fixed: transient poll; held (4) once a task record exists | test_an_unreachable_aws_cli..., test_a_malformed_reply... |
| 2 aged-out MISSING | fixed: MISSING 15 min after the attempt record is an operator stop citing the log stream and outcome | test_a_task_aged_out... |
| 3 KMS ARN vs UUID | fixed: protected set also holds key UUIDs | test_a_kms_deletion_by_uuid... |
| 4 symlink write_bytes | fixed: refuse linked dir or file, O_NOFOLLOW | test_companion_status_refuses_a_symlink... |
| 5 depends_on | fixed: aws_emr_security_configuration.bounded | test_the_state_machine_waits... |
| 6 P14-D2 infra, P14-D7 | closed, not applicable while Luna is off (human, 2026-11-29); D2 needs a service-side omit value first | none |

TEST RESULTS:
python3 -B -m unittest discover -s scripts/tests - Ran 474, OK (skipped=67).
bash scripts/locked-check.sh check - markTestRun: 10 project test runs passed (434 s).
VALIDATION RESULTS: no plan (offline). bash -n on 16 scripts - pass.
terraform fmt -check and validate - not run: no terraform binary on this Mac.
ASSUMPTIONS: 15 minutes of MISSING cannot be RunTask eventual consistency.
RISKS: terraform is missing, so fmt, validate, terraform test and 64 render tests did not
run; workflow.tf gained one depends_on line and a comment.
The check tree held other agents' uncommitted services edits.
MANUAL ACTION REQUIRED: install terraform (toolchain-engineer); run fmt -check, validate
and terraform test before the deploy.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code review of the sweep diff, then the phase 14 deploy gate
