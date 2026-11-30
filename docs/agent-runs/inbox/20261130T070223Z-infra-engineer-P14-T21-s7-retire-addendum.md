# P14-T21 S7 retire template: addendum (infra-engineer, P14-T22)

Original: `20261130T064445Z-infra-engineer-P14-T21-s7-retire.md`.
Written by human ruling instead of an edit; the original stays unchanged.

## Correction to "Checks before signing", bullet 3

The original bullet reads:
"The saved plan deletes only NAT, EIP, Neptune, writer, routes and the private HTTPS rules,
and updates only capacity; `teardown-window.sh plan` refuses anything else."
That list is incomplete.

Corrected bullet:

- Desired counts 0 leave `runtime_stop_actions` empty (`runtime.tf:84`), so the saved plan
  also deletes `aws_appautoscaling_scheduled_action.runtime_stop["<role>"]` for each role
  that ran at S6.
  `teardown-window.sh plan` accepts that deletion (`ADDITIONAL_DELETIONS`,
  `window_teardown.py:47`) when its physical ID is
  `<role>-course-stop-ecs-service/scholarchain-course-runtime/<role>`
  (`retirement_core.py:194`).
- So the expected deletions are: NAT, EIP, Neptune cluster, writer, the app egress routes,
  the private HTTPS rules and the runtime stop schedules; everything else is a capacity
  update or no change.
  The script refuses any loader or ECS service deletion.

Everything else in the original template stands.
