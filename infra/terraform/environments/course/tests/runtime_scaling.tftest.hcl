mock_provider "aws" {
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::111122223333:role/course-fixture" }
  }

  mock_resource "aws_cloudwatch_log_group" {
    defaults = { arn = "arn:aws:logs:us-east-2:111122223333:log-group:course-fixture" }
  }
}

variables {
  aws_account_id                     = "111122223333"
  evidence_archive_operator_role_arn = "arn:aws:iam::111122223333:role/managed/OperatorFixture"
  owner                              = "offline-fixture"
  expiration_date                    = "2027-01-01"
  enable_private_egress              = true
  enable_neptune                     = true
  runtime_components                 = ["query", "graph", "evidence", "worker"]
  runtime_image_git_sha              = "cccccccccccccccccccccccccccccccccccccccc"
  runtime_image_digest               = "sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
}

# The wiring of every scaling resource is proved offline here. Windowed bounds that
# depend on the clock are rendered by scripts/tests/test_runtime_dashboards.py.
run "idle_release_renders_zero_bounds_and_load_policies" {
  command = plan

  assert {
    condition = alltrue([
      for role, target in aws_appautoscaling_target.runtime :
      target.min_capacity == 0 && target.max_capacity == 0 && target.scalable_dimension == "ecs:service:DesiredCount"
    ])
    error_message = "A release without an approved window must keep every scaling range at zero."
  }

  assert {
    condition     = length(aws_appautoscaling_scheduled_action.runtime_stop) == 0
    error_message = "Only an active window schedules a stop."
  }

  assert {
    condition = (
      toset(keys(aws_appautoscaling_policy.runtime_cpu)) == toset(["query", "graph"]) &&
      alltrue([for policy in aws_appautoscaling_policy.runtime_cpu :
        policy.target_tracking_scaling_policy_configuration[0].target_value == 60 &&
        policy.target_tracking_scaling_policy_configuration[0].scale_in_cooldown == 120 &&
        policy.target_tracking_scaling_policy_configuration[0].predefined_metric_specification[0].predefined_metric_type == "ECSServiceAverageCPUUtilization"
      ])
    )
    error_message = "Query and graph track average CPU with a scale-in cooldown."
  }

  assert {
    condition = (
      toset(keys(aws_appautoscaling_policy.runtime_backlog)) == toset(["worker"]) &&
      aws_appautoscaling_policy.runtime_backlog["worker"].target_tracking_scaling_policy_configuration[0].target_value == 100 &&
      aws_appautoscaling_policy.runtime_backlog["worker"].target_tracking_scaling_policy_configuration[0].scale_in_cooldown == 120 &&
      length(aws_appautoscaling_policy.runtime_backlog["worker"].target_tracking_scaling_policy_configuration[0].customized_metric_specification[0].metrics) == 3 &&
      [for metric in aws_appautoscaling_policy.runtime_backlog["worker"].target_tracking_scaling_policy_configuration[0].customized_metric_specification[0].metrics :
        metric.expression if metric.id == "e1"
      ] == ["m1 / m2"]
    )
    error_message = "The worker tracks SQS backlog per running task through metric math."
  }

  assert {
    condition     = length(aws_appautoscaling_policy.runtime_wake) == 0 && length(aws_cloudwatch_metric_alarm.runtime_wake) == 0
    error_message = "Without the alarm opt-in no wake policy or alarm exists."
  }
}

run "alarm_opt_in_adds_a_wake_that_can_only_add_one_task" {
  command = plan

  variables {
    enable_course_alarms = true
  }

  assert {
    condition = (
      aws_appautoscaling_policy.runtime_wake["worker"].policy_type == "StepScaling" &&
      aws_appautoscaling_policy.runtime_wake["worker"].step_scaling_policy_configuration[0].adjustment_type == "ChangeInCapacity" &&
      aws_appautoscaling_policy.runtime_wake["worker"].step_scaling_policy_configuration[0].cooldown == 60 &&
      [for step in aws_appautoscaling_policy.runtime_wake["worker"].step_scaling_policy_configuration[0].step_adjustment : step.scaling_adjustment] == [1] &&
      aws_cloudwatch_metric_alarm.runtime_wake["worker"].threshold == 1 &&
      aws_cloudwatch_metric_alarm.runtime_wake["worker"].evaluation_periods == 1
    )
    error_message = "The wake only ever adds one task, so a missing RunningTaskCount datapoint can never scale a busy worker in."
  }

  assert {
    condition = (
      aws_cloudwatch_metric_alarm.course["query-errors"].statistic == "Sum" &&
      aws_cloudwatch_metric_alarm.course["query-errors"].metric_name == "ApiErrors" &&
      aws_cloudwatch_metric_alarm.course["query-errors"].namespace == "ScholarChain" &&
      length(aws_cloudwatch_metric_alarm.course["query-errors"].dimensions) == 1 &&
      aws_cloudwatch_metric_alarm.course["query-errors"].dimensions["Environment"] == "course" &&
      aws_cloudwatch_metric_alarm.course["query-errors"].threshold == 5
    )
    error_message = "The query error alarm sums the ApiErrors count the services emit per environment."
  }
}

run "all_zero_worker_bounds_create_no_wake_alarm" {
  command = plan

  variables {
    enable_course_alarms   = true
    runtime_scaling_bounds = { worker = { min_capacity = 0, max_capacity = 0 } }
  }

  assert {
    condition     = length(aws_appautoscaling_policy.runtime_wake) == 0 && length(aws_cloudwatch_metric_alarm.runtime_wake) == 0
    error_message = "A worker range of zero to zero never needs a wake alarm."
  }
}
