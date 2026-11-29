# Phase 11 findings deferred

Format: ID, severity, file:line, one sentence, review path.
"n/a" means the review gives no line.
Source: the code-reviewer reports saved as `review-NN-*.md` in this folder, from the
P11-CLEANUP C22 rounds (task closed APPROVE at round R2).
Owner of every item: infra-engineer.

- P11-D1 | MINOR | `scripts/lib/course_cleanup_cli.py:n/a` | `--inventory` does not
  check the `.tfplan` suffix. [Review][r2]
- P11-D2 | MINOR | `scripts/lib/course_cleanup.py:n/a` (`_counts`) | If `terraform plan`
  or `show` fails, or an action is unknown (`["forget"]` raises KeyError), the plan and
  overrides stay on disk and a rerun on the same path says "expected a new .tfplan";
  it fails closed. [Review][r3]
- P11-D3 | MINOR | `scripts/plan.sh:n/a` | There is no script for the Neptune
  preparation plan the runbook needs; Neptune is opt-in (`enable_neptune` defaults to
  false). [Review][r3]
- P11-D4 | MINOR | `scripts/lib/course_cleanup_cli.py:n/a` | Receipt `retirements`
  leaves out retirements set in the tfvars file itself. [Review][r3]

[r2]: review-02-P11-CLEANUP-R1.md
[r3]: review-03-P11-CLEANUP-R2.md
