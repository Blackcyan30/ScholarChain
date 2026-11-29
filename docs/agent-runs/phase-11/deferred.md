# Phase 11 findings deferred

Format: ID, severity, file:line, one sentence, review path.
"n/a" means the review gives no line.
Outcomes: the C22 deferred sweep, commit `ca5a664`.
Source: the code-reviewer reports saved as `review-NN-*.md` in this folder, from the
P11-CLEANUP C22 rounds (task closed APPROVE at round R2).
Owner of every item: infra-engineer.

- P11-D1 | MINOR | `scripts/lib/course_cleanup_cli.py:n/a` | `--inventory` does not
  check the `.tfplan` suffix. [Review][r2]
  Outcome: closed as stale, the `.tfplan` suffix is already required (cli:510).
  [sweep report](20261129T120332Z-infra-engineer-P11-P13-DEFERRED-SWEEP.md), approved in
  [review-04](review-04-P11-P13-DEFERRED-SWEEP.md).
- P11-D2 | MINOR | `scripts/lib/course_cleanup.py:n/a` (`_counts`) | If `terraform plan`
  or `show` fails, or an action is unknown (`["forget"]` raises KeyError), the plan and
  overrides stay on disk and a rerun on the same path says "expected a new .tfplan";
  it fails closed. [Review][r3]
  Outcome: fixed, a failed plan or an unknown action now removes the plan files.
  [sweep report](20261129T120332Z-infra-engineer-P11-P13-DEFERRED-SWEEP.md), approved in
  [review-04](review-04-P11-P13-DEFERRED-SWEEP.md).
- P11-D3 | MINOR | `scripts/plan.sh:n/a` | There is no script for the Neptune
  preparation plan the runbook needs; Neptune is opt-in (`enable_neptune` defaults to
  false). [Review][r3]
  Outcome: limitation, the manual commands are in `plan.sh --cleanup --help`.
  [sweep report](20261129T120332Z-infra-engineer-P11-P13-DEFERRED-SWEEP.md), approved in
  [review-04](review-04-P11-P13-DEFERRED-SWEEP.md).
- P11-D4 | MINOR | `scripts/lib/course_cleanup_cli.py:n/a` | Receipt `retirements`
  leaves out retirements set in the tfvars file itself. [Review][r3]
  Outcome: fixed, the receipt now includes tfvars retirements.
  [sweep report](20261129T120332Z-infra-engineer-P11-P13-DEFERRED-SWEEP.md), approved in
  [review-04](review-04-P11-P13-DEFERRED-SWEEP.md).
- P11-D5 | MINOR | `scripts/lib/course_cleanup_plan.py:206-213` | The help says to run
  from the repository root, but `-chdir` resolves relative `-var-file`, `-out` and
  `-backend-config` paths against the course root, giving a file-not-found error.
  Outcome: limitation, no cost. [Review][r4]
- P11-D6 | MINOR | `scripts/lib/course_cleanup_plan.py:55` | `any()` counts retire_neptune
  when only `course_unlock_neptune_deletion = true` is set, so the receipt over-reports;
  `deletions` stays correct.
  Outcome: limitation, nothing reads the field. [Review][r4]


[r2]: review-02-P11-CLEANUP-R1.md
[r3]: review-03-P11-CLEANUP-R2.md
[r4]: review-04-P11-P13-DEFERRED-SWEEP.md
