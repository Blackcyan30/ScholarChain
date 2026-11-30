# Addendum to `20261130T050915Z-infra-engineer-P14-T16-drift-survey.md` (P14-T16-R1)

Adds to section 3 of the original survey (review P14-T16-R0, MINOR).
Line numbers are `scripts/lib/phase12_ops.py` after the R1 change.

## ECS capacity drift while services are live

- `aws_ecs_service.runtime` `desired_count` (moved by target tracking and step scaling) and
  `aws_appautoscaling_target.runtime` min and max (set to 0 by the one-time
  `runtime_stop` action) plan as in-place updates once AWS has changed them.
- NAT-off plan with services live: each such update is refused at :377-378
  (`NAT-off plan includes a non-egress change`).
  A NAT-off plan also requires zero planned active tasks (:544), so NAT-off is
  only possible after the services scale to zero.
- Rollback plan: a drifted `desired_count` is refused at :397-400 (`rollback may not create
  services or change desired count`).
  A drifted scaling target is refused at :395 (`rollback includes a non-runtime change`).
  A rollback therefore needs the config's desired counts to equal the live counts at plan time.
- Unaffected: plan B, plan C and the S2 to S5 plans (no ECS service is live; the course
  cluster has no services and `list-task-definitions` is empty).
- Not fixed here; a fix (for example `ignore_changes = [desired_count]` on the service)
  changes the release and rollback gates and needs its own work order and review.
