variable "enable_course_alarms" {
  description = "Enable metered CloudWatch alarms for an approved course run."
  type        = bool
  default     = false
}

variable "course_alarm_topic_arn" {
  description = "Optional pre-existing SNS alarm target in this account and region."
  type        = string
  default     = null

  validation {
    condition = var.course_alarm_topic_arn == null || can(regex(
      "^arn:aws:sns:${var.region}:${var.aws_account_id}:[A-Za-z0-9_-]+$", var.course_alarm_topic_arn,
    ))
    error_message = "Use an SNS topic ARN in this account and region."
  }
}

variable "enable_course_dashboards" {
  description = "Keep the three course dashboards enabled. Use the explicit delete setting after final evidence capture."
  type        = bool
  default     = true
  nullable    = false

  validation {
    condition     = var.enable_course_dashboards
    error_message = "Keep dashboards enabled. Use delete_course_dashboards only after final evidence capture."
  }
}

variable "delete_course_dashboards" {
  description = "Explicitly retire the dashboards in a human-reviewed cleanup plan with archived definitions and screenshots."
  type        = bool
  default     = false
  nullable    = false

  validation {
    condition = !var.delete_course_dashboards || (
      var.course_cleanup_enabled && var.ephemeral && var.environment == "course"
    )
    error_message = "Dashboard deletion requires explicit course cleanup after final evidence capture."
  }
}

resource "aws_cloudwatch_log_group" "runtime" {
  for_each = toset(["query", "evidence", "graph", "worker"])

  name              = "/scholarchain/${var.environment}/ecs/${each.value}"
  retention_in_days = var.ephemeral ? 7 : 30
}

resource "aws_cloudwatch_log_group" "pipeline" {
  name              = "/aws/vendedlogs/states/${local.pipeline_name}"
  retention_in_days = var.ephemeral ? 7 : 30
}

locals {
  alarm_targets = var.course_alarm_topic_arn == null ? [] : [var.course_alarm_topic_arn]
  course_alarms = {
    worker-dlq = {
      namespace   = "AWS/SQS"
      metric_name = "ApproximateNumberOfMessagesVisible"
      dimensions  = { QueueName = aws_sqs_queue.embedding_dead_letter.name }
      threshold   = 1
    }
    worker-age = {
      namespace   = "AWS/SQS"
      metric_name = "ApproximateAgeOfOldestMessage"
      dimensions  = { QueueName = aws_sqs_queue.embedding.name }
      threshold   = 300
    }
    pipeline-failed = {
      namespace   = "AWS/States"
      metric_name = "ExecutionsFailed"
      dimensions  = { StateMachineArn = aws_sfn_state_machine.bounded.arn }
      threshold   = 1
    }
    query-errors = {
      namespace   = "ScholarChain"
      metric_name = "ApiErrors"
      dimensions  = { Environment = var.environment }
      threshold   = 5
    }
  }

  dashboard_dimensions = {
    LoadBalancer = { label = "Application Load Balancer ARN suffix", defaultValue = "unselected" }
    ModelId      = { label = "Bedrock model ID", defaultValue = "amazon.titan-embed-text-v2:0" }
    JobFlowId    = { label = "EMR cluster ID", defaultValue = "unselected" }
  }
  dashboard_runtime_roles = ["query", "evidence", "graph", "worker"]
  dashboard_queue_widget = {
    title = "Embedding backlog and dead letters"
    metrics = [
      ["AWS/SQS", "ApproximateNumberOfMessagesVisible", "QueueName", aws_sqs_queue.embedding.name],
      ["AWS/SQS", "ApproximateNumberOfMessagesNotVisible", "QueueName", aws_sqs_queue.embedding.name],
      ["AWS/SQS", "ApproximateAgeOfOldestMessage", "QueueName", aws_sqs_queue.embedding.name],
      ["AWS/SQS", "ApproximateNumberOfMessagesVisible", "QueueName", aws_sqs_queue.embedding_dead_letter.name],
    ]
  }
  dashboard_definitions = {
    service-health = {
      # Keep the previous physical name and move its Terraform address in place.
      name       = local.name_prefix
      dimensions = ["LoadBalancer", "ModelId"]
      notes      = "Enter the Application Load Balancer ARN suffix and Bedrock model used by the smoke test. S3 Vectors client widgets require application metrics."
      widgets = [
        {
          title = "API request volume and errors"
          stat  = "Sum"
          metrics = [for metric in ["RequestCount", "HTTPCode_ELB_5XX_Count", "HTTPCode_Target_5XX_Count", "TargetConnectionErrorCount"] :
            ["AWS/ApplicationELB", metric, "LoadBalancer", "unselected"]
          ]
          }, {
          title = "API target response time"
          metrics = [for percentile in ["p50", "p95", "p99"] :
            ["AWS/ApplicationELB", "TargetResponseTime", "LoadBalancer", "unselected", { stat = percentile }]
          ]
          }, {
          title = "Neptune connections and request queue"
          metrics = [for metric in ["CPUUtilization", "DatabaseConnections", "MainRequestQueuePendingRequests"] :
            ["AWS/Neptune", metric, "DBClusterIdentifier", "${local.name_prefix}-graph"]
          ]
          }, {
          title = "Neptune query duration (p95)"
          stat  = "p95"
          metrics = [
            ["ScholarChain/Neptune", "QueryDurationMs", "Environment", var.environment],
          ]
          }, {
          title = "Neptune query errors"
          stat  = "Sum"
          metrics = [
            ["ScholarChain/Neptune", "QueryErrors", "Environment", var.environment],
          ]
          }, {
          title = "Query and evidence storage"
          stat  = "Sum"
          metrics = [for pair in setproduct(
            ["QuerySession", "EvidenceBundle"],
            ["ConsumedReadCapacityUnits", "ConsumedWriteCapacityUnits", "ReadThrottleEvents", "WriteThrottleEvents"],
            ) : ["AWS/DynamoDB", pair[1], "TableName", aws_dynamodb_table.data[pair[0]].name]
          ]
          }, {
          title = "Bedrock usage and errors"
          stat  = "Sum"
          metrics = [for metric in ["Invocations", "InvocationClientErrors", "InvocationServerErrors", "InvocationThrottles", "InputTokenCount", "OutputTokenCount"] :
            ["AWS/Bedrock", metric, "ModelId", local.dashboard_dimensions.ModelId.defaultValue]
          ]
          }, {
          title = "Bedrock invocation latency"
          stat  = "p95"
          metrics = [
            ["AWS/Bedrock", "InvocationLatency", "ModelId", local.dashboard_dimensions.ModelId.defaultValue],
          ]
          }, {
          title = "S3 Vectors client instrumentation"
          metrics = [for metric in ["VectorWrites", "VectorQueryDurationMs", "VectorRejected", "VectorRetries"] :
            ["ScholarChain", metric, "Environment", var.environment]
          ]
        },
      ]
    }
    pipeline = {
      name       = "${local.name_prefix}-pipeline"
      dimensions = ["JobFlowId"]
      notes      = "Enter the EMR cluster ID from the run receipt and select the execution time range. See the run receipt for Hadoop and Spark job counters."
      widgets = [
        {
          title = "Pipeline execution outcomes"
          stat  = "Sum"
          metrics = [for metric in ["ExecutionsStarted", "ExecutionsSucceeded", "ExecutionsFailed", "ExecutionsTimedOut", "ExecutionsAborted"] :
            ["AWS/States", metric, "StateMachineArn", aws_sfn_state_machine.bounded.arn]
          ]
          }, {
          title  = "EMR application state"
          period = 300
          metrics = [for metric in ["AppsRunning", "AppsCompleted", "AppsFailed", "IsIdle"] :
            ["AWS/ElasticMapReduce", metric, "JobFlowId", "unselected"]
          ]
        },
        local.dashboard_queue_widget,
      ]
    }
    elasticity = {
      name       = "${local.name_prefix}-elasticity"
      dimensions = ["JobFlowId"]
      notes      = "Enter the EMR cluster ID and select the experiment time range. Compare ECS task counts and queue backlog over the same interval."
      widgets = [
        {
          title  = "EMR core and task capacity"
          period = 300
          metrics = [for metric in ["CoreNodesRunning", "CoreNodesPending", "TaskNodesRunning", "TaskNodesPending", "ContainerPending"] :
            ["AWS/ElasticMapReduce", metric, "JobFlowId", "unselected"]
          ]
          }, {
          title = "ECS task status by service"
          metrics = [for pair in setproduct(local.dashboard_runtime_roles, ["DesiredTaskCount", "PendingTaskCount", "RunningTaskCount"]) :
            ["ECS/ContainerInsights", pair[1], "ClusterName", local.runtime_name, "ServiceName", pair[0]]
          ]
          }, {
          title = "ECS utilization by service"
          metrics = [for pair in setproduct(local.dashboard_runtime_roles, ["CPUUtilization", "MemoryUtilization"]) :
            ["AWS/ECS", pair[1], "ClusterName", local.runtime_name, "ServiceName", pair[0]]
          ]
        },
        local.dashboard_queue_widget,
      ]
    }
  }
  course_dashboards = {
    for purpose, config in local.dashboard_definitions : purpose => {
      name         = config.name
      metric_count = sum([for widget in config.widgets : length(widget.metrics)])
      body = {
        variables = [for dimension in config.dimensions : merge(local.dashboard_dimensions[dimension], {
          type      = "property"
          property  = dimension
          id        = dimension
          inputType = "input"
          visible   = true
        })]
        widgets = concat([{
          type       = "text", x = 0, y = 0, width = 24, height = 2,
          properties = { markdown = config.notes }
          }], [for index, widget in config.widgets : {
          type = "metric", x = 12 * (index % 2), y = 2 + 5 * floor(index / 2), width = 12, height = 5,
          properties = {
            region  = var.region
            title   = widget.title
            period  = try(widget.period, 60)
            stat    = try(widget.stat, "Maximum")
            metrics = widget.metrics
          }
        }])
      }
    } if var.enable_course_dashboards && !var.delete_course_dashboards
  }
}

resource "aws_cloudwatch_metric_alarm" "course" {
  for_each = var.enable_course_alarms ? local.course_alarms : {}

  alarm_name          = "${local.name_prefix}-${each.key}"
  comparison_operator = "GreaterThanOrEqualToThreshold"
  evaluation_periods  = 1
  metric_name         = each.value.metric_name
  namespace           = each.value.namespace
  dimensions          = each.value.dimensions
  period              = 60
  statistic           = "Maximum"
  threshold           = each.value.threshold
  treat_missing_data  = "notBreaching"
  alarm_actions       = local.alarm_targets
}

moved {
  from = aws_cloudwatch_dashboard.course
  to   = aws_cloudwatch_dashboard.course["service-health"]
}

resource "aws_cloudwatch_dashboard" "course" {
  for_each = toset(keys(local.course_dashboards))

  dashboard_name = local.course_dashboards[each.key].name
  dashboard_body = jsonencode(local.course_dashboards[each.key].body)

  lifecycle {
    precondition {
      condition     = length(local.dashboard_definitions) <= 3 && local.course_dashboards[each.key].metric_count <= 50
      error_message = "The course dashboard budget permits at most three dashboards of fifty metrics each."
    }
  }
}

output "course_dashboard_names" {
  description = "Physical dashboard names keyed by purpose for evidence capture and cleanup."
  value       = { for purpose, dashboard in aws_cloudwatch_dashboard.course : purpose => dashboard.dashboard_name }
}
