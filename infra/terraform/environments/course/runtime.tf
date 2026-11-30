locals {
  runtime_name       = "${local.name_prefix}-runtime"
  runtime_roles      = var.runtime_image_digest == null ? toset([]) : var.runtime_components
  runtime_http_roles = setsubtract(local.runtime_roles, ["worker"])
  runtime_active     = toset([for component in local.runtime_roles : component if lookup(var.runtime_desired_counts, component, 0) > 0])
  runtime_public     = var.enable_public_ingress && var.runtime_image_digest != null
  runtime_retired    = var.course_retire_nat || var.course_retire_neptune
  runtime_env = {
    AWS_REGION               = var.region
    SCHOLARCHAIN_ENVIRONMENT = var.environment
    SCHOLARCHAIN_PORT        = tostring(var.service_port)
    SCHOLARCHAIN_REVISION    = coalesce(var.runtime_image_git_sha, "unconfigured")
  }
  runtime_vector_env = {
    SCHOLARCHAIN_VECTOR_BUCKET    = aws_s3vectors_vector_bucket.semantic.vector_bucket_name
    SCHOLARCHAIN_VECTOR_DIMENSION = tostring(var.vector_dimension)
    SCHOLARCHAIN_EMBEDDING_MODEL  = var.runtime_embedding_model_id == null ? "" : var.runtime_embedding_model_id
    SCHOLARCHAIN_RAG_BUCKET       = aws_s3_bucket.lake["graph"].bucket
  }
  runtime_spark_publication_prefixes = {
    for tenant, view in var.runtime_graph_views : tenant =>
    "${local.emr_pipeline_work_prefix}/${view.workflow_run_id}/spark/run_id=${trimprefix(view.run_id, "run:")}/window=${view.year_from}-${view.year_to}"
  }
  runtime_graph_env = {
    SCHOLARCHAIN_NEPTUNE_ENDPOINT = var.runtime_neptune_connection == null ? "" : var.runtime_neptune_connection.endpoint
    SCHOLARCHAIN_GRAPH_CONFIG = jsonencode({
      version = 1
      tenants = {
        for tenant, view in var.runtime_graph_views : tenant => {
          runId             = view.run_id
          snapshotId        = view.snapshot_id
          metricVersion     = view.metric_version
          yearFrom          = view.year_from
          yearTo            = view.year_to
          additionalWindows = [for window in view.additional_windows : [window.year_from, window.year_to]]
          manifestUri       = "s3://${aws_s3_bucket.lake["graph"].bucket}/${local.runtime_spark_publication_prefixes[tenant]}/_load-manifests.ndjson"
          manifestSha256    = "sha256:${view.manifest_sha256}"
        }
      }
    })
  }
  runtime_component_env = {
    query = merge(local.runtime_graph_env, local.runtime_vector_env, {
      SCHOLARCHAIN_ANSWER_MODEL         = var.runtime_answer_model_id == null ? "" : var.runtime_answer_model_id
      SCHOLARCHAIN_ANSWER_MODEL_VERSION = var.runtime_answer_model_version == null ? "" : var.runtime_answer_model_version
      SCHOLARCHAIN_LLM_MAX_INFLIGHT     = "1"
      SCHOLARCHAIN_LLM_MAX_TOKENS       = "2048"
      }, local.runtime_mantle_env,
      # P15-T49: the query service's graph replay scope (service-engineer's name; absent means
      # full): full for paths, or metrics-only (rag P15-T47-R1 fallback, about 0.65 to 0.8 GB peak
      # heap), so a fallback is a tfvars change.
      { SCHOLARCHAIN_GRAPH_REPLAY_SCOPE = var.runtime_graph_replay_scope },
    )
    graph    = local.runtime_graph_env
    evidence = {}
    worker = merge(local.runtime_vector_env, {
      SCHOLARCHAIN_EMBEDDING_QUEUE = aws_sqs_queue.embedding.url
      SCHOLARCHAIN_DYNAMO_TABLES   = jsonencode({ for name, table in aws_dynamodb_table.data : name => table.name })
      },
      var.runtime_worker_embedding_rpm == null ? {} : { SCHOLARCHAIN_EMBEDDING_RPM = tostring(var.runtime_worker_embedding_rpm) },
      # P15-T32 (storage P15-T31 contract): the ordered Regions, primary first, comma-separated;
      # SCHOLARCHAIN_EMBEDDING_RPM above is the per-task rate in each of them.
      var.runtime_worker_embedding_regions == null ? {} : {
        SCHOLARCHAIN_EMBEDDING_REGIONS = join(",", var.runtime_worker_embedding_regions)
      },
    )
  }
  # Titan V2 allows 60 rpm per account and the quota cannot be raised. Every worker task paces
  # itself at the signed rate, or at the binary default (ServiceConfig.embeddingRpm) when
  # unset, so the worker fleet can send max_capacity x that rate. It may use at most 55 rpm,
  # leaving 5 for the unpaced query path. The rendered range is 0 outside an approved window
  # and after retirement, so only a worker that can run tasks is bounded.
  # P15-T32: with runtime_worker_embedding_regions each listed Region is its own 60 rpm quota and
  # every worker task sends the same rate to each, so the 55 ceiling holds in every Region
  # (storage P15-T31 EmbeddingRegions.MaxPerRegionRate); var.region keeps 5 rpm for queries.
  # P15-T49: the image sets -XX:MaxRAMPercentage=75 (docker/services/Dockerfile:23). The query task
  # replays the Spark export at startup (BoundedGraphReaders.load in bindQuery). Paths need the full
  # replay of p15-spark-100k-2 (about 2.5 GB, 3.83 M rows; rag P15-T47-R1), so it runs at 2 vCPU
  # and 16384 MiB (the largest Fargate memory at 2 vCPU), a 12288 MiB heap. Every other role keeps
  # 0.25 vCPU and 512 MiB (384 MiB heap).
  runtime_task_cpu    = { query = "2048" }
  runtime_task_memory = { query = "16384" }
  # The query task is listening (and /readyz healthy) only after that replay, so ALB health checks
  # get a grace period instead of killing a task that is still loading.
  runtime_health_check_grace_seconds   = 600
  runtime_worker_default_embedding_rpm = 50
  runtime_worker_embedding_rpm_ceiling = 55
  runtime_worker_embedding_rpm         = coalesce(var.runtime_worker_embedding_rpm, local.runtime_worker_default_embedding_rpm)
  runtime_worker_embedding_regions     = coalesce(var.runtime_worker_embedding_regions, [var.region])
  runtime_worker_fleet_embedding_rpm   = try(local.runtime_scaling_limits["worker"].max_capacity, 0) * local.runtime_worker_embedding_rpm
  runtime_worker_region_fleet_rpm = {
    for region in local.runtime_worker_embedding_regions : region => local.runtime_worker_fleet_embedding_rpm
  }
  # Nova over bedrock-converse stays the default and adds no variable. Only bedrock-mantle
  # names its provider, its SigV4 auth (the one wired mode) and any approved request tuning.
  runtime_mantle = var.runtime_answer_provider == "bedrock-mantle"
  runtime_mantle_env = local.runtime_mantle ? merge({
    SCHOLARCHAIN_ANSWER_PROVIDER = "bedrock-mantle"
    SCHOLARCHAIN_MANTLE_AUTH     = "sigv4"
    },
    var.runtime_mantle_token_parameter == null ? {} : { SCHOLARCHAIN_MANTLE_TOKEN_PARAMETER = var.runtime_mantle_token_parameter },
    var.runtime_mantle_reasoning_effort == null ? {} : { SCHOLARCHAIN_MANTLE_REASONING_EFFORT = var.runtime_mantle_reasoning_effort },
  ) : {}
  runtime_scaling_defaults = {
    query    = { min_capacity = 1, max_capacity = 3 }
    graph    = { min_capacity = 1, max_capacity = 2 }
    worker   = { min_capacity = 0, max_capacity = 2 }
    evidence = { min_capacity = 0, max_capacity = 1 }
  }
  runtime_scaling_configured = {
    for role in var.runtime_components : role => lookup(var.runtime_scaling_bounds, role, local.runtime_scaling_defaults[role])
  }
  # Only services with an approved nonzero count inside the stop-timed window get a
  # range. Every other service, and a retired course, renders 0-0, so no policy can
  # start a task outside the window. The stop action below then lowers both bounds.
  runtime_scaling_limits = {
    for role in local.runtime_roles : role => {
      min_capacity = contains(local.runtime_active, role) ? local.runtime_scaling_configured[role].min_capacity : 0
      max_capacity = contains(local.runtime_active, role) && !local.runtime_retired ? local.runtime_scaling_configured[role].max_capacity : 0
    }
  }
  runtime_stop_actions = {
    for role in local.runtime_active : role => {
      name         = "${role}-course-stop"
      schedule     = "at(${trimsuffix(var.runtime_stop_at, "Z")})"
      min_capacity = 0
      max_capacity = 0
    }
  }
  runtime_cpu_policies = {
    for role in setintersection(local.runtime_roles, ["query", "graph"]) : role => {
      name               = "${role}-cpu-target"
      metric             = "ECSServiceAverageCPUUtilization"
      target_value       = var.runtime_cpu_target_percent
      scale_out_cooldown = var.runtime_scale_out_cooldown_seconds
      scale_in_cooldown  = var.runtime_scale_in_cooldown_seconds
    }
  }
  runtime_backlog_expression = var.runtime_worker_backlog_counts_in_flight ? "(m1 + m3) / m2" : "m1 / m2"
  # Backlog per task divides the visible embedding messages by the running worker tasks;
  # with runtime_worker_backlog_counts_in_flight the shards workers hold (m3) count too.
  # The wake alarm covers the empty fleet, where that division has no data and target
  # tracking cannot add the first task; it adds one task (ChangeInCapacity +1), so a missing
  # or late RunningTaskCount datapoint can raise a busy worker by at most one task per
  # cooldown and can never scale it in.
  runtime_backlog_policies = {
    for role in setintersection(local.runtime_roles, ["worker"]) : role => {
      name               = "${role}-backlog-target"
      wake_name          = "${role}-wake-from-zero"
      target_value       = var.runtime_worker_backlog_target
      scale_out_cooldown = var.runtime_scale_out_cooldown_seconds
      scale_in_cooldown  = var.runtime_scale_in_cooldown_seconds
      queue_name         = aws_sqs_queue.embedding.name
      cluster_name       = local.runtime_name
      service_name       = role
      backlog_expression = local.runtime_backlog_expression
      wake_expression    = "IF(FILL(m2, 0) < 1, m1, 0)"
    }
  }
  # The wake alarm is metered, so it follows the alarm opt-in, and it needs a worker range
  # above zero. It reads the configured range, not the window-rendered one, so a window
  # opening or retiring never creates or deletes it.
  runtime_wake_policies = var.enable_course_alarms ? {
    for role, policy in local.runtime_backlog_policies : role => policy
    if local.runtime_scaling_configured[role].max_capacity > 0
  } : {}
}

resource "aws_ecr_repository" "runtime" {
  name                 = local.runtime_name
  image_tag_mutability = "IMMUTABLE"
  force_delete         = false

  encryption_configuration {
    encryption_type = "AES256"
  }

  image_scanning_configuration {
    scan_on_push = true
  }
}

resource "aws_ecs_cluster" "runtime" {
  name = local.runtime_name

  setting {
    name  = "containerInsights"
    value = var.runtime_image_digest == null ? "disabled" : "enabled"
  }

  lifecycle {
    precondition {
      condition     = (var.runtime_image_git_sha == null) == (var.runtime_image_digest == null)
      error_message = "Configure the reviewed runtime Git SHA and digest together."
    }
    precondition {
      condition     = length(var.runtime_desired_counts) == 0 || var.runtime_image_digest != null
      error_message = "Set desired counts only alongside an approved runtime image."
    }
    precondition {
      condition = alltrue([
        for role in local.runtime_active :
        var.runtime_desired_counts[role] >= local.runtime_scaling_configured[role].min_capacity &&
        var.runtime_desired_counts[role] <= local.runtime_scaling_configured[role].max_capacity
      ])
      error_message = "Each active runtime desired count must lie within its scaling bounds."
    }
    precondition {
      condition = alltrue([
        for role in local.runtime_active :
        local.runtime_scaling_configured[role].min_capacity > 0 || !contains(keys(local.runtime_backlog_policies), role) || var.enable_course_alarms
      ])
      error_message = "An active worker that may scale to zero needs enable_course_alarms: target tracking can drain it to zero and only the wake alarm restarts it."
    }
    precondition {
      condition = alltrue([
        for region, fleet in local.runtime_worker_region_fleet_rpm :
        fleet <= local.runtime_worker_embedding_rpm_ceiling
      ])
      error_message = "An active worker's max_capacity times its embedding rate (runtime_worker_embedding_rpm, 50 when unset, in each runtime_worker_embedding_regions Region) must be at most 55 rpm of the 60 rpm Titan quota; set worker max_capacity 1 or lower the rate."
    }
    precondition {
      condition     = !local.runtime_retired || length(local.runtime_active) == 0
      error_message = "Retiring course NAT or Neptune requires every ECS task count to be zero."
    }
    precondition {
      condition = length(local.runtime_active) == 0 || try(
        var.enable_private_egress &&
        timecmp(var.runtime_stop_at, plantimestamp()) > 0 &&
        timecmp(var.runtime_stop_at, timeadd(plantimestamp(), "8h")) <= 0, false
      )
      error_message = "Running tasks require approved private egress and a stop time within eight hours."
    }
    precondition {
      condition     = length(setintersection(local.runtime_active, local.runtime_http_roles)) == 0 || var.runtime_api_secret_arn != null
      error_message = "Active API components require an approved configuration secret ARN."
    }
    precondition {
      condition = length(setintersection(local.runtime_active, ["query", "graph"])) == 0 || (
        length(var.runtime_graph_views) > 0 &&
        length(local.runtime_graph_env.SCHOLARCHAIN_GRAPH_CONFIG) <= 32768
      )
      error_message = "An active query or graph service needs pinned graph publications within the runtime configuration size limit."
    }
    precondition {
      condition = length(setintersection(local.runtime_active, ["query", "graph"])) == 0 || try(
        var.runtime_neptune_connection.endpoint == local.neptune_endpoint &&
        var.runtime_neptune_connection.cluster_resource_id == one(aws_neptune_cluster.graph[*].cluster_resource_id), false,
      )
      error_message = "An active query or graph service must pin the actual course Neptune writer endpoint and cluster resource ID."
    }
    precondition {
      condition = !contains(local.runtime_active, "query") || try(
        length(var.runtime_answer_model_id) + length(var.runtime_answer_model_version) < 160, false,
      )
      error_message = "An active query service needs the approved synthesis model and version, under 160 characters combined."
    }
    precondition {
      condition     = length(setintersection(local.runtime_active, ["query", "worker"])) == 0 || var.runtime_embedding_model_id != null
      error_message = "An active query service or worker needs the approved regional embedding model."
    }
    precondition {
      condition = length(var.runtime_bedrock_model_ids) == 0 || alltrue([
        for id in compact([local.runtime_mantle ? null : var.runtime_answer_model_id, var.runtime_embedding_model_id]) :
        contains(var.runtime_bedrock_model_ids, id)
      ])
      error_message = "Configured model IDs must appear in the release model approval list if provided."
    }
    precondition {
      condition     = !local.runtime_public || (contains(local.runtime_http_roles, "query") && var.runtime_ingress_certificate_arn != null)
      error_message = "Public HTTPS ingress requires the query service and an ACM certificate ARN."
    }
  }
}

resource "aws_service_discovery_private_dns_namespace" "runtime" {
  count = length(local.runtime_http_roles) > 0 ? 1 : 0

  name = "${local.name_prefix}.internal"
  vpc  = aws_vpc.course.id
}

resource "aws_service_discovery_service" "runtime" {
  for_each = local.runtime_http_roles

  name = each.value

  dns_config {
    namespace_id   = aws_service_discovery_private_dns_namespace.runtime[0].id
    routing_policy = "MULTIVALUE"

    dns_records {
      ttl  = 10
      type = "A"
    }
  }

  # P15-T59: no health_check_custom_config. The block is deprecated and forces replacement, and
  # Cloud Map no longer returns it (get-service shows HealthCheckCustomConfig null for the services
  # created on 2026-11-30), so keeping it planned a replacement of every service on each plan,
  # which plan.sh and the window retirement refuse. ECS still reports task health to Cloud Map.
}

resource "aws_ecs_task_definition" "runtime" {
  for_each = local.runtime_roles

  family                   = "${local.name_prefix}-${each.value}"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = lookup(local.runtime_task_cpu, each.value, "256")
  memory                   = lookup(local.runtime_task_memory, each.value, "512")
  execution_role_arn       = aws_iam_role.runtime_execution.arn
  task_role_arn            = aws_iam_role.runtime_component[each.value].arn

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "ARM64"
  }

  container_definitions = jsonencode([merge({
    name      = each.value
    image     = "${aws_ecr_repository.runtime.repository_url}@${var.runtime_image_digest}"
    essential = true
    user      = "10001:10001"
    environment = [for name, value in merge(local.runtime_env, local.runtime_component_env[each.value], {
      SCHOLARCHAIN_COMPONENT = each.value
    }) : { name = name, value = value }]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.runtime[each.value].name
        "awslogs-region"        = var.region
        "awslogs-stream-prefix" = "runtime"
      }
    }
    }, each.value == "worker" ? {} : {
    portMappings = [{ containerPort = var.service_port, protocol = "tcp" }]
    }, each.value == "worker" || var.runtime_api_secret_arn == null ? {} : {
    secrets = [{ name = "SCHOLARCHAIN_API_CONFIG", valueFrom = var.runtime_api_secret_arn }]
  })])
}

resource "aws_ecs_service" "runtime" {
  for_each = local.runtime_roles

  name                               = each.value
  cluster                            = aws_ecs_cluster.runtime.arn
  task_definition                    = aws_ecs_task_definition.runtime[each.value].arn
  launch_type                        = "FARGATE"
  platform_version                   = "1.4.0"
  desired_count                      = lookup(var.runtime_desired_counts, each.value, 0)
  deployment_maximum_percent         = 100
  deployment_minimum_healthy_percent = 0
  # Only a service behind the ALB takes a grace period (ECS refuses it without a load balancer).
  health_check_grace_period_seconds = local.runtime_public && each.value != "worker" ? local.runtime_health_check_grace_seconds : null
  propagate_tags                    = "SERVICE"
  enable_execute_command            = false

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  network_configuration {
    subnets          = local.app_subnet_ids
    security_groups  = [each.value == "worker" ? aws_security_group.worker.id : aws_security_group.runtime.id]
    assign_public_ip = false
  }

  dynamic "service_registries" {
    for_each = each.value == "worker" ? [] : [aws_service_discovery_service.runtime[each.value].arn]
    content {
      registry_arn = service_registries.value
    }
  }

  dynamic "load_balancer" {
    for_each = local.runtime_public && each.value != "worker" ? [aws_lb_target_group.runtime[each.value].arn] : []
    content {
      target_group_arn = load_balancer.value
      container_name   = each.value
      container_port   = var.service_port
    }
  }

  depends_on = [
    aws_lb_listener.https,
    aws_lb_listener_rule.runtime,
    aws_iam_role_policy.runtime_execution,
    aws_iam_role_policy_attachment.runtime_data,
    aws_iam_role_policy.runtime_queue,
    aws_iam_role_policy.runtime_model,
    aws_iam_role_policy.runtime_mantle,
    aws_iam_role_policy.runtime_evidence,
    aws_iam_role_policy.runtime_graph,
  ]
}

resource "aws_appautoscaling_target" "runtime" {
  for_each = local.runtime_roles

  service_namespace  = "ecs"
  scalable_dimension = "ecs:service:DesiredCount"
  resource_id        = "service/${aws_ecs_cluster.runtime.name}/${aws_ecs_service.runtime[each.value].name}"
  min_capacity       = local.runtime_scaling_limits[each.value].min_capacity
  max_capacity       = local.runtime_scaling_limits[each.value].max_capacity
}

resource "aws_appautoscaling_scheduled_action" "runtime_stop" {
  for_each = local.runtime_stop_actions

  name               = each.value.name
  service_namespace  = aws_appautoscaling_target.runtime[each.key].service_namespace
  scalable_dimension = aws_appautoscaling_target.runtime[each.key].scalable_dimension
  resource_id        = aws_appautoscaling_target.runtime[each.key].resource_id
  schedule           = each.value.schedule
  timezone           = "UTC"

  scalable_target_action {
    min_capacity = each.value.min_capacity
    max_capacity = each.value.max_capacity
  }
}

# Policies can only move the count inside the target bounds above, so the scheduled
# stop, which sets both bounds to zero, always wins over them.
resource "aws_appautoscaling_policy" "runtime_cpu" {
  for_each = local.runtime_cpu_policies

  name               = each.value.name
  policy_type        = "TargetTrackingScaling"
  service_namespace  = aws_appautoscaling_target.runtime[each.key].service_namespace
  scalable_dimension = aws_appautoscaling_target.runtime[each.key].scalable_dimension
  resource_id        = aws_appautoscaling_target.runtime[each.key].resource_id

  target_tracking_scaling_policy_configuration {
    target_value       = each.value.target_value
    scale_out_cooldown = each.value.scale_out_cooldown
    scale_in_cooldown  = each.value.scale_in_cooldown

    predefined_metric_specification {
      predefined_metric_type = each.value.metric
    }
  }
}

resource "aws_appautoscaling_policy" "runtime_backlog" {
  for_each = local.runtime_backlog_policies

  name               = each.value.name
  policy_type        = "TargetTrackingScaling"
  service_namespace  = aws_appautoscaling_target.runtime[each.key].service_namespace
  scalable_dimension = aws_appautoscaling_target.runtime[each.key].scalable_dimension
  resource_id        = aws_appautoscaling_target.runtime[each.key].resource_id

  target_tracking_scaling_policy_configuration {
    target_value       = each.value.target_value
    scale_out_cooldown = each.value.scale_out_cooldown
    scale_in_cooldown  = each.value.scale_in_cooldown

    customized_metric_specification {
      metrics {
        id          = "m1"
        label       = "Visible embedding messages"
        return_data = false

        metric_stat {
          stat = "Sum"

          metric {
            namespace   = "AWS/SQS"
            metric_name = "ApproximateNumberOfMessagesVisible"

            dimensions {
              name  = "QueueName"
              value = each.value.queue_name
            }
          }
        }
      }

      metrics {
        id          = "m2"
        label       = "Running worker tasks"
        return_data = false

        metric_stat {
          stat = "Average"

          metric {
            namespace   = "ECS/ContainerInsights"
            metric_name = "RunningTaskCount"

            dimensions {
              name  = "ClusterName"
              value = each.value.cluster_name
            }

            dimensions {
              name  = "ServiceName"
              value = each.value.service_name
            }
          }
        }
      }

      dynamic "metrics" {
        for_each = var.runtime_worker_backlog_counts_in_flight ? ["m3"] : []

        content {
          id          = metrics.value
          label       = "In-flight embedding messages"
          return_data = false

          metric_stat {
            stat = "Sum"

            metric {
              namespace   = "AWS/SQS"
              metric_name = "ApproximateNumberOfMessagesNotVisible"

              dimensions {
                name  = "QueueName"
                value = each.value.queue_name
              }
            }
          }
        }
      }

      metrics {
        id          = "e1"
        label       = "Backlog per running worker task"
        expression  = each.value.backlog_expression
        return_data = true
      }
    }
  }
}

resource "aws_appautoscaling_policy" "runtime_wake" {
  for_each = local.runtime_wake_policies

  name               = each.value.wake_name
  policy_type        = "StepScaling"
  service_namespace  = aws_appautoscaling_target.runtime[each.key].service_namespace
  scalable_dimension = aws_appautoscaling_target.runtime[each.key].scalable_dimension
  resource_id        = aws_appautoscaling_target.runtime[each.key].resource_id

  step_scaling_policy_configuration {
    adjustment_type         = "ChangeInCapacity"
    cooldown                = each.value.scale_out_cooldown
    metric_aggregation_type = "Maximum"

    step_adjustment {
      metric_interval_lower_bound = 0
      scaling_adjustment          = 1
    }
  }
}

resource "aws_cloudwatch_metric_alarm" "runtime_wake" {
  for_each = local.runtime_wake_policies

  alarm_name          = "${local.name_prefix}-${each.value.wake_name}"
  alarm_description   = "Messages wait while no worker task runs; adds one worker task within the target bounds."
  comparison_operator = "GreaterThanOrEqualToThreshold"
  evaluation_periods  = 1
  threshold           = 1
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_appautoscaling_policy.runtime_wake[each.key].arn]

  metric_query {
    id          = "m1"
    label       = "Visible embedding messages"
    return_data = false

    metric {
      namespace   = "AWS/SQS"
      metric_name = "ApproximateNumberOfMessagesVisible"
      period      = 60
      stat        = "Sum"
      dimensions  = { QueueName = each.value.queue_name }
    }
  }

  metric_query {
    id          = "m2"
    label       = "Running worker tasks"
    return_data = false

    metric {
      namespace   = "ECS/ContainerInsights"
      metric_name = "RunningTaskCount"
      period      = 60
      stat        = "Average"
      dimensions  = { ClusterName = each.value.cluster_name, ServiceName = each.value.service_name }
    }
  }

  metric_query {
    id          = "e1"
    label       = "Backlog while no worker runs"
    expression  = each.value.wake_expression
    return_data = true
  }
}

output "runtime_repository_url" {
  value = aws_ecr_repository.runtime.repository_url
}

output "neptune_cluster_resource_id" {
  description = "Provisioned Neptune cluster resource ID to pin with the writer endpoint when deploying query and graph."
  value       = one(aws_neptune_cluster.graph[*].cluster_resource_id)
}

output "ecs_cluster_name" {
  value = aws_ecs_cluster.runtime.name
}

output "query_service_name" {
  value = try(aws_ecs_service.runtime["query"].name, null)
}

output "runtime_service_names" {
  value = { for component, service in aws_ecs_service.runtime : component => service.name }
}
