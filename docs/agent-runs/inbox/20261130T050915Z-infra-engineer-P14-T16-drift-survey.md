# P14-T16 server-side rewrite survey, S2 to S7

Report: `20261130T050915Z-infra-engineer-P14-T16.md`.
Read-only; nothing here changed AWS.

## 1. The fix and its doc basis

- Terraform lifecycle docs, `replace_triggered_by`:
  https://developer.hashicorp.com/terraform/language/meta-arguments/lifecycle
  "If the reference is to a single resource instance, a plan to update or replace that
  instance triggers a replacement."
  A create is neither, so the plan that first creates the intent record does not replace
  the configuration.
- The trigger names the whole instance (`terraform_data.emr_security_configuration_intent[count.index]`),
  not `.input`; the attribute form ("any change to the attribute value") is not used.
- terraform_data docs: https://developer.hashicorp.com/terraform/language/resources/terraform-data
  ("terraform_data resources plan an action each time the input value changes").
- Pinned offline by `tests/emr_security_configuration_drift.tftest.hcl` (8 runs).
  Mutation checks: no trigger fails 2 runs (hop limit, tag change); no `ignore_changes`
  fails 3 runs (first plan, first apply, later plan); the `.input` form also passes in
  1.17.2.

## 2. Order this forces (not in my scope to change)

- `scripts/lib/phase12_ops.py:366-373`: a NAT-off plan refuses every change that is not a
  NAT or egress delete.
  The first plan at the fix commit adds `terraform_data.emr_security_configuration_intent[0]`,
  so a NAT-off plan made before plan B is applied fails with
  `NAT-off plan includes a non-egress change: terraform_data.emr_security_configuration_intent[0]`.
  Plan B at the fix commit, applied, comes first; after that the NAT-off plan is clean.
- Predicted plan B at the fix commit: 1 add (the record, $0.00), 2 change (the two IAM
  updates), 0 destroy. Plan C stays 0 add, 2 change.

## 3. Other resources (none blocks plan B or C)

| Resource | Rewrite or drift | Evidence | When it matters |
|---|---|---|---|
| Foundation, S1 and S2 step A resources, including both KMS key policies, the S3 bucket policies and `aws_sfn_state_machine.bounded` (publish true) | none seen | plan B planned only the configuration replace and two IAM updates on top of them | already live |
| `aws_ecs_service.runtime` `desired_count` | target tracking and step scaling move DesiredCount server-side; no `ignore_changes` (`runtime.tf:303`) | `runtime.tf:349-420`, Application Auto Scaling owns the count | S6 to S7 mid-window plans show an in-place update; an apply resets the count |
| `aws_appautoscaling_target.runtime` min and max | the one-time `runtime_stop` action sets both to 0 (`runtime.tf:84-91`, `359-372`) | config keeps the configured bounds while desired counts are above 0 | any plan after the stop with nonzero desired counts raises capacity again (cost); S7 retirement tfvars with counts 0 match the stopped state |
| `aws_ecs_task_definition` `container_definitions` (forces replace) | ECS adds defaults (hostPort in awsvpc, empty arrays) | provider docs do not describe normalization; not live (`list-task-definitions` is empty) | first S6 re-plan; a task definition replace is the one replace the gate allows |
| `aws_neptune_cluster` `engine_version` `1.4.7.1` | a maintenance-window minor upgrade would change it | `data.tf:371`; not live (no parameter group) | low within a one-day window |
| `aws_neptune_cluster_parameter_group` | none expected: one dynamic user parameter, `immediate` | `data.tf:353-364`; not live | S6 |
| `aws_kms_grant.emr_spot` (forces replace) | unverified grantee form for the Spot service-linked role | `emr.tf:441-451`; Spot is off (P15-D1) | the first Spot run |
| `aws_ssm_parameter.pipeline_window_version` | none: Terraform is the only writer of the value | `workflow.tf:652-661` | S7 |

Fix now: only the EMR security configuration (the one item that blocks plans B, C and
NAT-off).
