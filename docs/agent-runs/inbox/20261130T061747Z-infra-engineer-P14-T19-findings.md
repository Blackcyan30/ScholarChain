# P14-T19 findings: F2 tested offline (infra-engineer)

Report: `20261130T061747Z-infra-engineer-P14-T19.md`.
Kept tests: `infra/terraform/environments/course/tests/loader_window_sequence.tftest.hcl`
(10 runs) and `scripts/tests/test_loader_window_sequence.py` (8 tests).
Refused set (fails by design, so not in `tests/`):
`target/infra-engineer/p14-t19/refused/*.tftest.hcl` (5 files), output in
`target/infra-engineer/p14-t19/refused-output.txt`.
Guards were run on plan documents built from the addresses each run asserts, because
`terraform test` cannot save a plan; "test" below means one of these, "reading" means code.

## 0. Corrections to F2 as written in T18

- The loader holds 12 addresses, not 6: 7 resources (2 roles, 2 role policies, the log
  group, the task definition, the security group) and 5 rules keyed `neptune_loader`
  (`graph_client`, `neptune_client`, `aws_gateway` s3 and dynamodb, `private_https`).
- A plan outside the window with the loader kept does not reach `:229`.
  `neptune_loader_app_policy` becomes null and the provider rejects
  `aws_iam_role_policy.neptune_loader[0]` ("invalid JSON policy: not a JSON object",
  `neptune_loader.tf:186`), before the task definition is planned.
- The cleanup plan from the last deployed file fails first at the variable check
  `foundation_variables.tf:84`, not at `:229`.

## (a) A new admission after the loader window: CONFIRMED (test)

- a1: new run ID, loader kept, window open: refused (`expect_failures` on the task
  definition). The discriminator, the same plan with a view naming the new run, passes,
  so the check that refuses is `:233` (window match) alone.
- a3: the same after S7 (Neptune recreated): refused at `:233`, same discriminator.
  Reading: in AWS the new cluster has a new resource ID, so `:237` also fails at apply.
- a2: loader dropped: Terraform plans the 12 deletions plus a graph bucket policy update
  (the `FreezeApprovedNeptuneCsv` statement leaves).
  `change_summary` refuses it for foundation and release, first at
  `aws_cloudwatch_log_group.neptune_loader[0]` (`phase12_ops.py:393`).
- a4 (refused set): admission removed, loader kept: provider error above, plus
  `workflow.tf:624` while window retirement stays on.
- So after S6 no later EMR run in this state passes, with or without a window: Experiment
  B can run only before S6 (consequence 3 is wider than T18 says).
- The only way around `:233` is a view naming a run that has not happened yet: fake data.

## (b) The human cleanup plan after a loader window: CONFIRMED for cleanup.sh (test)

- b1: the S7 retire file plus the `plan.sh --cleanup` overrides: refused at
  `foundation_variables.tf:84` (window retirement with cleanup).
- b2, b2b (refused set): window variables removed by hand, loader kept, with or without
  the image: the provider error above.
- b3: loader removed as well: Terraform plans the loader deletions, the ALB deletion and
  two updates (graph bucket policy, and `aws_iam_policy.data_graph_loader[0]`, whose
  `SubmitAndPollLoad` grant leaves with the unlock, `data_access.tf:9`).
  Guards (test): `_counts` refuses both updates, `_protected_touch` names the bucket
  policy, and the allowlist refuses each of the 11 loader deletions
  (`course_cleanup.py:45-67`); the ALB alone is allowed (control).
- Reading: the state machine also changes when starts go off (`workflow.tf:601`), a third
  non-delete change; this holds after any enabled window, loader or not.
- PARTLY open: b3 is also the human's documented prep plan (`course_cleanup_plan.py`
  help), which the human may apply by hand.
  That apply would remove the loader and the ALB, but outside the guarded cleanup chain:
  no allowlist, no archive binding, no before and after inventory.

## (c) The S7 retirement after a loader window: PASSES, with a new defect F3 (test)

- c2: the retire file with the image pins: Terraform plans; the loader's image, load
  config and freeze statement equal S6's, so it stays unchanged (inputs equal; the mock
  cannot show the action itself).
  `inspect_plan` accepts the kept loader and the `private_https["neptune_loader"]`
  deletion, and refuses any loader deletion ("window cannot delete").
- F3, c1 and c1b (refused set): the runbook's retire file ("the release file with every
  desired count 0") lacks `runtime_image_git_sha` and `runtime_image_digest`, because
  `plan.sh` passed them by `-var`, while `teardown-window.sh` passes only `-var-file`
  (`window_teardown.py:1543`).
  Result: the provider error above, and `runtime.tf:159` when counts stay.
  Without a loader the ECS services would be planned for deletion, which `inspect_plan`
  refuses (test).

## Smallest reviewed fixes (none applied)

1. F3, owner infra-engineer, the S7 sheet only: the retire tfvars carries both image
   pins. No code or check change; weakens nothing.
2. F2 (a), owner infra-engineer, `neptune_loader.tf` and its tests: pin the loader to its
   own window. Add `window_run_id` and `launch_by` to `runtime_neptune_loader`; derive
   its lease (`:96`) and config from them, never from the current admission; arm
   `:229`, `:233` and `:241` only while the admission names that run.
   The launch output already requires the armed window (`:44-48`).
   Safety: stronger, since a later admission can no longer extend a stale loader's
   lease. A new view reuses the same addresses (task replace, policy update), which
   `change_summary` allows. The config's image should be pinned too, for (b).
3. F2 (b), owner infra-engineer, after fix 2: a starts-off foundation deploy with the
   window variables off before `plan.sh --cleanup`, so the cleanup plan sees only
   deletions. No allowlist change. Unverified until fix 2 has its own test.
   Alternative without fix 2: allowlist the 11 loader addresses with exact identities
   and handle the two policy updates. That widens a safety check, so the human decides.
