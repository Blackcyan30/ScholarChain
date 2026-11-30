# P15-T32: the human approved multi-Region Titan V2 for the ingestion worker (all data stays in
# var.region). The worker contract (storage P15-T31): SCHOLARCHAIN_EMBEDDING_REGIONS lists the
# Regions in order, primary first, and SCHOLARCHAIN_EMBEDDING_RPM is the same per-task rate in
# each. Each Region has its own 60 rpm quota that cannot be raised, so max_capacity x rate stays
# at most 55 in every Region. The list alone drives the worker's InvokeModel ARNs, so a Region
# the organization SCP later allows (us-west-1, ca-central-1) is a tfvars change only.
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

  mock_resource "aws_lb" {
    defaults = {
      arn        = "arn:aws:elasticloadbalancing:us-east-2:111122223333:loadbalancer/app/fixture/0123456789abcdef"
      arn_suffix = "app/fixture/0123456789abcdef"
    }
  }

  mock_resource "aws_lb_target_group" {
    defaults = {
      arn        = "arn:aws:elasticloadbalancing:us-east-2:111122223333:targetgroup/fixture/0123456789abcdef"
      arn_suffix = "targetgroup/fixture/0123456789abcdef"
    }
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

run "unset_regions_keep_one_region_and_no_region_variable" {
  command = apply

  assert {
    condition = length([
      for setting in jsondecode(aws_ecs_task_definition.runtime["worker"].container_definitions)[0].environment :
      setting if setting.name == "SCHOLARCHAIN_EMBEDDING_REGIONS"
    ]) == 0
    error_message = "Unset Regions must not render SCHOLARCHAIN_EMBEDDING_REGIONS."
  }

  assert {
    condition = jsondecode(aws_iam_role_policy.runtime_model["worker"].policy).Statement[0].Resource == [
      "arn:aws:bedrock:us-east-2::foundation-model/amazon.titan-embed-text-v2:0",
    ]
    error_message = "Without a Region list the worker invokes Titan in var.region only."
  }
}

run "three_regions_reach_the_worker_and_its_role_only" {
  command = apply

  variables {
    runtime_worker_embedding_regions = ["us-east-2", "us-east-1", "us-west-2"]
    runtime_worker_embedding_rpm     = 27
  }

  assert {
    condition = [
      for setting in jsondecode(aws_ecs_task_definition.runtime["worker"].container_definitions)[0].environment :
      setting.value if contains(["SCHOLARCHAIN_EMBEDDING_REGIONS", "SCHOLARCHAIN_EMBEDDING_RPM"], setting.name)
      ] == ["us-east-2,us-east-1,us-west-2", "27"] || [
      for setting in jsondecode(aws_ecs_task_definition.runtime["worker"].container_definitions)[0].environment :
      setting.value if contains(["SCHOLARCHAIN_EMBEDDING_REGIONS", "SCHOLARCHAIN_EMBEDDING_RPM"], setting.name)
    ] == ["27", "us-east-2,us-east-1,us-west-2"]
    error_message = "The worker must carry the ordered Regions, primary first, and the one per-Region rate."
  }

  assert {
    condition = jsondecode(aws_iam_role_policy.runtime_model["worker"].policy).Statement[0].Resource == [
      "arn:aws:bedrock:us-east-1::foundation-model/amazon.titan-embed-text-v2:0",
      "arn:aws:bedrock:us-east-2::foundation-model/amazon.titan-embed-text-v2:0",
      "arn:aws:bedrock:us-west-2::foundation-model/amazon.titan-embed-text-v2:0",
    ]
    error_message = "The worker may invoke Titan in exactly the three listed Regions."
  }

  assert {
    condition = jsondecode(aws_iam_role_policy.runtime_model["query"].policy).Statement[0].Resource == [
      "arn:aws:bedrock:us-east-2::foundation-model/amazon.titan-embed-text-v2:0",
    ]
    error_message = "The query path stays in var.region."
  }

  assert {
    condition = length([
      for setting in jsondecode(aws_ecs_task_definition.runtime["query"].container_definitions)[0].environment :
      setting if setting.name == "SCHOLARCHAIN_EMBEDDING_REGIONS"
    ]) == 0
    error_message = "Only the worker embeds across Regions."
  }
}

# Offline only (mocked provider): a later Region needs no code change, just the list.
run "a_fourth_region_is_data_driven" {
  command = apply

  variables {
    runtime_worker_embedding_regions = ["us-east-2", "us-east-1", "us-west-2", "ca-central-1"]
  }

  assert {
    condition = contains(
      jsondecode(aws_iam_role_policy.runtime_model["worker"].policy).Statement[0].Resource,
      "arn:aws:bedrock:ca-central-1::foundation-model/amazon.titan-embed-text-v2:0",
    ) && length(jsondecode(aws_iam_role_policy.runtime_model["worker"].policy).Statement[0].Resource) == 4
    error_message = "Each listed Region gets exactly one worker InvokeModel ARN."
  }
}

run "the_primary_must_come_first" {
  command = plan

  variables {
    runtime_worker_embedding_regions = ["us-east-1", "us-east-2"]
  }

  expect_failures = [var.runtime_worker_embedding_regions]
}

run "a_repeated_region_is_refused" {
  command = plan

  variables {
    runtime_worker_embedding_regions = ["us-east-2", "us-east-1", "us-east-1"]
  }

  expect_failures = [var.runtime_worker_embedding_regions]
}

run "a_malformed_region_code_is_refused" {
  command = plan

  variables {
    runtime_worker_embedding_regions = ["us-east-2", "us-east-1a"]
  }

  expect_failures = [var.runtime_worker_embedding_regions]
}

run "an_empty_region_list_is_refused" {
  command = plan

  variables {
    runtime_worker_embedding_regions = []
  }

  expect_failures = [var.runtime_worker_embedding_regions]
}

# The P15-T32 release: two workers at 27 rpm, 54 in each of three Regions.
run "window_accepts_two_workers_at_27_in_three_regions" {
  command = plan

  variables {
    runtime_desired_counts           = { worker = 1 }
    runtime_scaling_bounds           = { worker = { min_capacity = 0, max_capacity = 2 } }
    runtime_worker_embedding_regions = ["us-east-2", "us-east-1", "us-west-2"]
    runtime_worker_embedding_rpm     = 27
    runtime_stop_at                  = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "1h"))
  }

  assert {
    condition     = local.runtime_worker_region_fleet_rpm == { "us-east-2" = 54, "us-east-1" = 54, "us-west-2" = 54 }
    error_message = "Two workers at 27 rpm send 54 rpm in each Region."
  }
}

# The 55 rule holds in every listed Region, the extra ones included (storage P15-T31).
run "window_refuses_two_workers_at_28_in_three_regions" {
  command = plan

  variables {
    runtime_desired_counts           = { worker = 1 }
    runtime_scaling_bounds           = { worker = { min_capacity = 0, max_capacity = 2 } }
    runtime_worker_embedding_regions = ["us-east-2", "us-east-1", "us-west-2"]
    runtime_worker_embedding_rpm     = 28
    runtime_stop_at                  = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "1h"))
  }

  expect_failures = [aws_ecs_cluster.runtime]
}

run "window_refuses_the_default_rate_across_regions" {
  command = plan

  variables {
    runtime_desired_counts           = { worker = 1 }
    runtime_worker_embedding_regions = ["us-east-2", "us-east-1"]
    runtime_stop_at                  = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "1h"))
  }

  expect_failures = [aws_ecs_cluster.runtime]
}

# P15-T32-R1 release: the worker is single-threaded, so 4 workers x 13 rpm per Region (52 each,
# 156 in all, 4 calls in flight) replace 2 x 27.
run "window_accepts_four_workers_at_13_in_three_regions" {
  command = plan

  variables {
    runtime_desired_counts           = { worker = 1 }
    runtime_scaling_bounds           = { worker = { min_capacity = 0, max_capacity = 4 } }
    runtime_worker_embedding_regions = ["us-east-2", "us-east-1", "us-west-2"]
    runtime_worker_embedding_rpm     = 13
    runtime_stop_at                  = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "1h"))
  }

  assert {
    condition = (
      aws_appautoscaling_target.runtime["worker"].max_capacity == 4 &&
      local.runtime_worker_region_fleet_rpm == { "us-east-2" = 52, "us-east-1" = 52, "us-west-2" = 52 }
    )
    error_message = "Four workers at 13 rpm send 52 rpm in each Region, within the 55 rule."
  }
}

run "window_refuses_four_workers_at_14_in_three_regions" {
  command = plan

  variables {
    runtime_desired_counts           = { worker = 1 }
    runtime_scaling_bounds           = { worker = { min_capacity = 0, max_capacity = 4 } }
    runtime_worker_embedding_regions = ["us-east-2", "us-east-1", "us-west-2"]
    runtime_worker_embedding_rpm     = 14
    runtime_stop_at                  = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "1h"))
  }

  expect_failures = [aws_ecs_cluster.runtime]
}

# P15-T49: the query task replays the whole Spark export at startup in a 75% heap, so it runs at
# 2 vCPU and 16384 MiB (12288 MiB heap); the other roles keep 0.25 vCPU and 512 MiB.
run "query_task_has_room_for_the_export_replay" {
  command = apply

  assert {
    condition = (
      aws_ecs_task_definition.runtime["query"].memory == "16384" &&
      aws_ecs_task_definition.runtime["query"].cpu == "2048" &&
      aws_ecs_task_definition.runtime["worker"].memory == "512" &&
      aws_ecs_task_definition.runtime["worker"].cpu == "256"
    )
    error_message = "Only the query task grows, to 2 vCPU and 16384 MiB."
  }

  assert {
    condition     = aws_ecs_service.runtime["worker"].health_check_grace_period_seconds == null || aws_ecs_service.runtime["worker"].health_check_grace_period_seconds == 0
    error_message = "A service without a load balancer takes no health check grace period."
  }
}

run "the_public_query_service_waits_out_its_startup_replay" {
  command = apply

  variables {
    enable_public_ingress           = true
    ingress_ipv4_cidrs              = ["198.51.100.7/32"]
    runtime_ingress_certificate_arn = "arn:aws:acm:us-east-2:111122223333:certificate/11111111-1111-1111-1111-111111111111"
  }

  assert {
    condition = (
      aws_ecs_service.runtime["query"].health_check_grace_period_seconds == 600 &&
      (aws_ecs_service.runtime["worker"].health_check_grace_period_seconds == null ||
      aws_ecs_service.runtime["worker"].health_check_grace_period_seconds == 0)
    )
    error_message = "The query service behind the ALB gets 600 s of health check grace; the worker none."
  }
}

# P15-T49: the query graph replay scope hook, SCHOLARCHAIN_GRAPH_REPLAY_SCOPE (service-engineer's name).
run "the_default_replay_scope_is_full" {
  command = apply

  assert {
    condition = [
      for setting in jsondecode(aws_ecs_task_definition.runtime["query"].container_definitions)[0].environment :
      setting.value if setting.name == "SCHOLARCHAIN_GRAPH_REPLAY_SCOPE"
    ] == ["full"]
    error_message = "The query task defaults to the full graph replay."
  }
}

run "the_metrics_only_scope_reaches_only_the_query_task" {
  command = apply

  variables {
    runtime_graph_replay_scope = "metrics-only"
  }

  assert {
    condition = [
      for setting in jsondecode(aws_ecs_task_definition.runtime["query"].container_definitions)[0].environment :
      setting.value if setting.name == "SCHOLARCHAIN_GRAPH_REPLAY_SCOPE"
      ] == ["metrics-only"] && length([
        for setting in jsondecode(aws_ecs_task_definition.runtime["worker"].container_definitions)[0].environment :
        setting if setting.name == "SCHOLARCHAIN_GRAPH_REPLAY_SCOPE"
    ]) == 0
    error_message = "Only the query task carries SCHOLARCHAIN_GRAPH_REPLAY_SCOPE."
  }
}

run "an_unknown_replay_scope_is_refused" {
  command = plan

  variables {
    runtime_graph_replay_scope = "everything"
  }

  expect_failures = [var.runtime_graph_replay_scope]
}

# P15-T59: the service discovery services carry no deprecated health_check_custom_config, which
# Cloud Map drops and which would force a replacement on every later plan.
run "service_discovery_has_no_custom_health_check_block" {
  command = plan

  variables {
    enable_public_ingress           = true
    ingress_ipv4_cidrs              = ["198.51.100.7/32"]
    runtime_ingress_certificate_arn = "arn:aws:acm:us-east-2:111122223333:certificate/11111111-1111-1111-1111-111111111111"
  }

  assert {
    condition     = alltrue([for service in aws_service_discovery_service.runtime : length(service.health_check_custom_config) == 0])
    error_message = "Cloud Map services must not declare the deprecated custom health check."
  }
}
