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

  planned_dashboard_metrics = {
    "Hadoop records" = [
      "HadoopRecordsIn", "HadoopRecordsOut", "HadoopRejects", "HadoopConflicts", "HadoopOversizeBlocks",
    ]
    "Spark execution" = [
      "SparkStageDurationMs", "SparkTaskFailures", "SparkShuffleReadBytes", "SparkShuffleWriteBytes",
      "SparkExecutorCount", "SparkPartitionSkewRatio",
    ]
    "Graph requests"      = ["NeptuneQueryDurationMs", "NeptuneQueryErrors"]
    "Vector requests"     = ["VectorWrites", "VectorQueryDurationMs", "VectorRejected", "VectorRetries"]
    "API volume"          = ["ApiRequests", "ApiErrors", "ApiTimeouts"]
    "DynamoDB client"     = ["DynamoRequestDurationMs", "DynamoConditionalFailures"]
    "Model usage"         = ["ModelRequests", "ModelDurationMs", "ModelRetries", "ModelInputTokens", "ModelOutputTokens"]
    "Answer verification" = ["ClaimsVerified", "ClaimsRejected", "EvidenceBundleBytes", "AnswersAbstained"]
  }

  standard_dashboard_widgets = [{
    title = "EMR capacity and idle state"
    metrics = [
      ["AWS/ElasticMapReduce", "CoreNodesRunning", "JobFlowId", "unselected"],
      ["AWS/ElasticMapReduce", "CoreNodesPending", "JobFlowId", "unselected"],
      ["AWS/ElasticMapReduce", "IsIdle", "JobFlowId", "unselected"],
    ]
    }, {
    title = "Embedding backlog and dead letters"
    metrics = [
      ["AWS/SQS", "ApproximateNumberOfMessagesVisible", "QueueName", aws_sqs_queue.embedding.name],
      ["AWS/SQS", "ApproximateAgeOfOldestMessage", "QueueName", aws_sqs_queue.embedding.name],
      ["AWS/SQS", "ApproximateNumberOfMessagesVisible", "QueueName", aws_sqs_queue.embedding_dead_letter.name],
    ]
    }, {
    title = "ECS task status by route group"
    metrics = [for pair in setproduct(
      ["query", "evidence", "graph", "worker"],
      ["DesiredTaskCount", "PendingTaskCount", "RunningTaskCount"],
      ) : [
      "ECS/ContainerInsights", pair[1], "ClusterName", aws_ecs_cluster.runtime.name, "ServiceName", pair[0],
    ]]
    }, {
    title = "DynamoDB throughput and throttles"
    stat  = "Sum"
    metrics = [for pair in setproduct(
      keys(aws_dynamodb_table.data),
      ["ConsumedReadCapacityUnits", "ConsumedWriteCapacityUnits", "ReadThrottleEvents", "WriteThrottleEvents"],
      ) : [
      "AWS/DynamoDB", pair[1], "TableName", aws_dynamodb_table.data[pair[0]].name,
    ]]
    }, {
    title = "Pipeline execution outcomes"
    metrics = [
      ["AWS/States", "ExecutionsSucceeded", "StateMachineArn", aws_sfn_state_machine.bounded.arn],
      ["AWS/States", "ExecutionsFailed", "StateMachineArn", aws_sfn_state_machine.bounded.arn],
      ["AWS/States", "ExecutionsTimedOut", "StateMachineArn", aws_sfn_state_machine.bounded.arn],
    ]
  }]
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

resource "aws_cloudwatch_dashboard" "course" {
  dashboard_name = local.name_prefix
  dashboard_body = jsonencode({
    variables = [{
      type         = "property"
      property     = "JobFlowId"
      id           = "courseCluster"
      inputType    = "input"
      label        = "EMR cluster ID"
      defaultValue = "unselected"
      visible      = true
    }]
    widgets = concat([
      {
        type       = "text", width = 24, height = 2,
        properties = { markdown = "Select the EMR cluster ID from the run receipt. App metrics require the Phase 14 instrumentation binding and will remain empty until it emits data." }
      },
      ], [for widget in local.standard_dashboard_widgets : {
        type = "metric", width = 12, height = 5,
        properties = {
          region  = var.region
          title   = widget.title
          period  = 60
          stat    = try(widget.stat, "Maximum")
          metrics = widget.metrics
        }
        }], [for title, metrics in local.planned_dashboard_metrics : {
        type = "metric", width = 12, height = 5,
        properties = {
          region  = var.region
          title   = "${title} (application instrumentation)"
          period  = 60
          metrics = [for metric in metrics : ["ScholarChain", metric, "Environment", var.environment]]
        }
        }], [{
        type = "metric", width = 12, height = 5,
        properties = {
          region = var.region
          title  = "API latency (application instrumentation)"
          period = 60
          metrics = [for percentile in ["p50", "p95", "p99"] : [
            "ScholarChain", "ApiLatencyMs", "Environment", var.environment, { stat = percentile },
          ]]
        }
    }])
  })
}
