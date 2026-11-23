locals {
  runtime_name       = "${local.name_prefix}-runtime"
  runtime_roles      = var.runtime_image_digest == null ? toset([]) : var.runtime_components
  runtime_http_roles = setsubtract(local.runtime_roles, ["worker"])
  runtime_active     = toset([for component in local.runtime_roles : component if lookup(var.runtime_desired_counts, component, 0) > 0])
  runtime_public     = var.enable_public_ingress && var.runtime_image_digest != null
  runtime_env = {
    AWS_REGION                    = var.region
    SCHOLARCHAIN_ENVIRONMENT      = var.environment
    SCHOLARCHAIN_PORT             = tostring(var.service_port)
    SCHOLARCHAIN_REVISION         = coalesce(var.runtime_image_git_sha, "unconfigured")
    SCHOLARCHAIN_VECTOR_BUCKET    = aws_s3vectors_vector_bucket.semantic.vector_bucket_name
    SCHOLARCHAIN_VECTOR_DIMENSION = tostring(var.vector_dimension)
    SCHOLARCHAIN_NEPTUNE_ENDPOINT = local.neptune_endpoint == null ? "" : local.neptune_endpoint
  }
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
      condition     = !contains(local.runtime_active, "worker") || var.runtime_embedding_model_id != null
      error_message = "An active embedding worker needs an approved regional embedding model."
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

  health_check_custom_config {}
}

resource "aws_ecs_task_definition" "runtime" {
  for_each = local.runtime_roles

  family                   = "${local.name_prefix}-${each.value}"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = "256"
  memory                   = "512"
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
    environment = [for name, value in merge(local.runtime_env, {
      SCHOLARCHAIN_COMPONENT        = each.value
      SCHOLARCHAIN_LLM_MAX_INFLIGHT = "1"
      SCHOLARCHAIN_LLM_MAX_TOKENS   = "2048"
      }, each.value == "worker" ? {
      SCHOLARCHAIN_EMBEDDING_QUEUE = aws_sqs_queue.embedding.url
      SCHOLARCHAIN_EMBEDDING_MODEL = var.runtime_embedding_model_id == null ? "" : var.runtime_embedding_model_id
    } : {}) : { name = name, value = value }]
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
  propagate_tags                     = "SERVICE"
  enable_execute_command             = false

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
    aws_iam_role_policy.runtime_evidence,
    aws_iam_role_policy.runtime_graph,
  ]
}

resource "aws_appautoscaling_target" "runtime" {
  for_each = local.runtime_roles

  service_namespace  = "ecs"
  scalable_dimension = "ecs:service:DesiredCount"
  resource_id        = "service/${aws_ecs_cluster.runtime.name}/${aws_ecs_service.runtime[each.value].name}"
  min_capacity       = 0
  max_capacity       = 1
}

resource "aws_appautoscaling_scheduled_action" "runtime_stop" {
  for_each = local.runtime_active

  name               = "${each.value}-course-stop"
  service_namespace  = aws_appautoscaling_target.runtime[each.value].service_namespace
  scalable_dimension = aws_appautoscaling_target.runtime[each.value].scalable_dimension
  resource_id        = aws_appautoscaling_target.runtime[each.value].resource_id
  schedule           = "at(${trimsuffix(var.runtime_stop_at, "Z")})"
  timezone           = "UTC"

  scalable_target_action {
    min_capacity = 0
    max_capacity = 0
  }
}

output "runtime_repository_url" {
  value = aws_ecr_repository.runtime.repository_url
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
