# P15-T16: the worker's share of the 60 rpm account-wide Titan V2 quota, which cannot be
# raised. runtime_worker_embedding_rpm reaches the worker as SCHOLARCHAIN_EMBEDDING_RPM
# only when set; unset, the binary paces at its own default of 50 rpm per process. While
# the worker can run tasks, its rendered max_capacity times that rate stays at most 55,
# so at least 5 rpm stay free for the unpaced query path.

# The rendered container JSON is known only after a (mocked) apply.
mock_provider "aws" {
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::111122223333:role/course-fixture" }
  }

  mock_resource "aws_iam_policy" {
    defaults = { arn = "arn:aws:iam::111122223333:policy/course-fixture" }
  }

  mock_resource "aws_service_discovery_service" {
    defaults = { arn = "arn:aws:servicediscovery:us-east-2:111122223333:service/srv-fixture" }
  }

  mock_resource "aws_appautoscaling_policy" {
    defaults = { arn = "arn:aws:autoscaling:us-east-2:111122223333:scalingPolicy:fixture:resource/ecs/service/fixture/worker:policyName/fixture" }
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
  enable_course_alarms               = true
  runtime_components                 = ["query", "worker"]
  runtime_image_git_sha              = "cccccccccccccccccccccccccccccccccccccccc"
  runtime_image_digest               = "sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
  runtime_embedding_model_id         = "amazon.titan-embed-text-v2:0"
}

run "unset_rate_passes_no_variable_and_keeps_the_binary_default" {
  command = apply

  assert {
    condition = length([
      for setting in jsondecode(aws_ecs_task_definition.runtime["worker"].container_definitions)[0].environment :
      setting if setting.name == "SCHOLARCHAIN_EMBEDDING_RPM"
    ]) == 0
    error_message = "An unset worker rate must not render SCHOLARCHAIN_EMBEDDING_RPM."
  }
}

run "set_rate_reaches_only_the_worker" {
  command = apply

  variables {
    runtime_worker_embedding_rpm = 55
  }

  assert {
    condition = [
      for setting in jsondecode(aws_ecs_task_definition.runtime["worker"].container_definitions)[0].environment :
      setting.value if setting.name == "SCHOLARCHAIN_EMBEDDING_RPM"
    ] == ["55"]
    error_message = "The worker must carry the signed rate as SCHOLARCHAIN_EMBEDDING_RPM."
  }

  assert {
    condition = length([
      for setting in jsondecode(aws_ecs_task_definition.runtime["query"].container_definitions)[0].environment :
      setting if setting.name == "SCHOLARCHAIN_EMBEDDING_RPM"
    ]) == 0
    error_message = "Only the worker paces embeddings by SCHOLARCHAIN_EMBEDDING_RPM."
  }
}

run "rate_below_one_is_refused" {
  command = plan

  variables {
    runtime_worker_embedding_rpm = 0
  }

  expect_failures = [var.runtime_worker_embedding_rpm]
}

# The worker gives each Titan call a 17 s deadline. Below 4 rpm the paced gap between calls
# (60 / rpm s, 20 s at 3 rpm) outlasts it; 4 rpm (15 s) matches the ServiceConfig floor.
run "rate_below_the_worker_deadline_floor_is_refused" {
  command = plan

  variables {
    runtime_worker_embedding_rpm = 3
  }

  expect_failures = [var.runtime_worker_embedding_rpm]
}

run "rate_at_the_worker_deadline_floor_is_accepted" {
  command = apply

  variables {
    runtime_worker_embedding_rpm = 4
  }

  assert {
    condition = [
      for setting in jsondecode(aws_ecs_task_definition.runtime["worker"].container_definitions)[0].environment :
      setting.value if setting.name == "SCHOLARCHAIN_EMBEDDING_RPM"
    ] == ["4"]
    error_message = "The 4 rpm floor must reach the worker as SCHOLARCHAIN_EMBEDDING_RPM."
  }
}

run "rate_above_the_quota_is_refused" {
  command = plan

  variables {
    runtime_worker_embedding_rpm = 61
  }

  expect_failures = [var.runtime_worker_embedding_rpm]
}

run "fractional_rate_is_refused" {
  command = plan

  variables {
    runtime_worker_embedding_rpm = 27.5
  }

  expect_failures = [var.runtime_worker_embedding_rpm]
}

# Outside a window the worker renders 0-0, so the default 0-2 range at 50 rpm is idle.
run "idle_worker_at_the_default_range_and_rate_plans" {
  command = plan

  assert {
    condition     = aws_appautoscaling_target.runtime["worker"].max_capacity == 0
    error_message = "Without a window the worker can start no task."
  }
}

# Today's default inside a window: two workers at 50 rpm could send 100 rpm.
run "window_refuses_two_workers_at_the_default_rate" {
  command = plan

  variables {
    runtime_desired_counts = { worker = 1 }
    runtime_stop_at        = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "1h"))
  }

  expect_failures = [aws_ecs_cluster.runtime]
}

run "window_refuses_one_worker_above_the_worker_ceiling" {
  command = plan

  variables {
    runtime_desired_counts       = { worker = 1 }
    runtime_scaling_bounds       = { worker = { min_capacity = 0, max_capacity = 1 } }
    runtime_worker_embedding_rpm = 56
    runtime_stop_at              = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "1h"))
  }

  expect_failures = [aws_ecs_cluster.runtime]
}

# One worker may take the whole 55 rpm worker share, though it cannot show a scale-out.
run "window_accepts_one_worker_at_55" {
  command = plan

  variables {
    runtime_desired_counts       = { worker = 1 }
    runtime_scaling_bounds       = { worker = { min_capacity = 0, max_capacity = 1 } }
    runtime_worker_embedding_rpm = 55
    runtime_stop_at              = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "1h"))
  }

  assert {
    condition     = aws_appautoscaling_target.runtime["worker"].max_capacity == 1
    error_message = "The release worker range must be 0-1."
  }
}

# The Phase 15 release: two workers at 27 rpm (54 <= 55) keep experiment C's 0 to 2 scale-out.
run "window_accepts_the_release_two_workers_at_27" {
  command = plan

  variables {
    runtime_desired_counts       = { worker = 1 }
    runtime_scaling_bounds       = { worker = { min_capacity = 0, max_capacity = 2 } }
    runtime_worker_embedding_rpm = 27
    runtime_stop_at              = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "1h"))
  }

  assert {
    condition     = aws_appautoscaling_target.runtime["worker"].min_capacity == 0 && aws_appautoscaling_target.runtime["worker"].max_capacity == 2
    error_message = "The release worker range must be 0-2."
  }

  assert {
    condition     = local.runtime_worker_fleet_embedding_rpm == 54
    error_message = "Two release workers at 27 rpm must send at most 54 rpm."
  }
}

run "window_refuses_two_workers_one_rpm_over_the_share" {
  command = plan

  variables {
    runtime_desired_counts       = { worker = 1 }
    runtime_scaling_bounds       = { worker = { min_capacity = 0, max_capacity = 2 } }
    runtime_worker_embedding_rpm = 28
    runtime_stop_at              = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "1h"))
  }

  expect_failures = [aws_ecs_cluster.runtime]
}
