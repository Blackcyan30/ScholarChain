resource "aws_iam_role" "pipeline" {
  name = "${local.name_prefix}-bounded-pipeline"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "sts:AssumeRole"
      Principal = { Service = "states.amazonaws.com" }
      Condition = {
        StringEquals = { "aws:SourceAccount" = var.aws_account_id }
        ArnEquals    = { "aws:SourceArn" = local.pipeline_arn }
      }
    }]
  })
}

resource "aws_iam_role_policy" "pipeline_logs" {
  name = "deliver-pipeline-logs"
  role = aws_iam_role.pipeline.name

  # Step Functions log-delivery actions do not support resource-level IAM permissions.
  # https://docs.aws.amazon.com/step-functions/latest/dg/cw-logs.html
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect = "Allow"
      Action = [
        "logs:CreateLogDelivery", "logs:GetLogDelivery", "logs:UpdateLogDelivery",
        "logs:DeleteLogDelivery", "logs:ListLogDeliveries", "logs:PutResourcePolicy",
        "logs:DescribeResourcePolicies", "logs:DescribeLogGroups",
      ]
      Resource = "*"
    }]
  })
}

locals {
  pipeline_create_tag_conditions = {
    StringEquals                = { for name, value in local.pipeline_launch_labels : "aws:RequestTag/${name}" => value }
    "ForAllValues:StringEquals" = { "aws:TagKeys" = keys(local.pipeline_launch_labels) }
  }
}

resource "aws_iam_role_policy" "pipeline_emr" {
  count = local.pipeline_on ? 1 : 0

  name = "run-and-terminate-course-emr"
  role = aws_iam_role.pipeline.name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = concat([
      {
        # The EMR authorization reference lists no resource type for RunJobFlow.
        Sid       = "CreateOnlyProjectClusters"
        Effect    = "Allow"
        Action    = "elasticmapreduce:RunJobFlow"
        Resource  = "*"
        Condition = local.pipeline_create_tag_conditions
      },
      {
        Sid       = "ApplyOnlyApprovedClusterTags"
        Effect    = "Allow"
        Action    = "elasticmapreduce:AddTags"
        Resource  = local.cluster_scope
        Condition = local.pipeline_create_tag_conditions
      },
      {
        Sid    = "OperateOnlyProjectClusters"
        Effect = "Allow"
        Action = [
          "elasticmapreduce:DescribeCluster", "elasticmapreduce:AddJobFlowSteps",
          "elasticmapreduce:DescribeStep", "elasticmapreduce:CancelSteps",
          "elasticmapreduce:TerminateJobFlows",
        ]
        Resource  = local.cluster_scope
        Condition = { StringEquals = { "aws:ResourceTag/ScholarChainWorkflow" = local.pipeline_name } }
      },
      {
        Sid      = "PassCourseRolesToEmr"
        Effect   = "Allow"
        Action   = "iam:PassRole"
        Resource = [aws_iam_role.emr_service[0].arn, aws_iam_role.emr_ec2[0].arn]
        Condition = {
          StringEquals = { "iam:PassedToService" = ["elasticmapreduce.amazonaws.com", "ec2.amazonaws.com"] }
        }
      },
      {
        Sid      = "AllowOnlyEmrCleanupServiceLinkedRole"
        Effect   = "Allow"
        Action   = "iam:CreateServiceLinkedRole"
        Resource = "arn:aws:iam::${var.aws_account_id}:role/aws-service-role/elasticmapreduce.amazonaws.com/AWSServiceRoleForEMRCleanup"
        Condition = {
          StringEquals = { "iam:AWSServiceName" = "elasticmapreduce.amazonaws.com" }
        }
      },
      ], local.pipeline_spark_stage ? [] : [{
        Sid      = "ReadApprovedSampleMetadata"
        Effect   = "Allow"
        Action   = "s3:GetObject"
        Resource = "${aws_s3_bucket.lake["raw"].arn}/${var.bounded_pipeline.source_key}"
        }], local.pipeline_four_stage ? [] : [{
        Sid      = "VerifyPipelineOutputExists"
        Effect   = "Allow"
        Action   = "s3:ListBucket"
        Resource = aws_s3_bucket.lake[local.pipeline_spark_stage ? "graph" : "curated"].arn
        Condition = {
          StringLike = { "s3:prefix" = "${local.emr_pipeline_work_prefix}/*/${local.pipeline_spark_stage ? "spark" : "hadoop"}/" }
        }
        }], local.pipeline_four_stage ? [{
        Sid      = "CheckCanonicalHadoopSeal"
        Effect   = "Allow"
        Action   = "s3:GetObject"
        Resource = "${aws_s3_bucket.lake["curated"].arn}/${local.emr_pipeline_work_prefix}/*/hadoop/_PUBLICATION_SUCCESS"
        }] : [], local.pipeline_spark_stage ? [{
        Sid      = "CheckSparkPublicationSeal"
        Effect   = "Allow"
        Action   = "s3:GetObject"
        Resource = "${local.emr_spark_proof_arn}/_SUCCESS"
        }] : [], local.pipeline_four_stage || local.pipeline_spark_stage ? [{
        Sid    = "ReadPinnedPipelineMetadata"
        Effect = "Allow"
        Action = "s3:GetObject"
        Resource = [for asset in local.pipeline_verified_assets :
          "${aws_s3_bucket.lake[asset.bucket].arn}/${asset.key}"
        ]
        }] : [], local.pipeline_runs_enabled ? [] : [{
        Sid      = "DenyHistoricalWorkflowClusterStarts"
        Effect   = "Deny"
        Action   = "elasticmapreduce:RunJobFlow"
        Resource = "*"
      }], local.pipeline_runs_enabled && var.course_window_admission != null ? [
      {
        Sid       = "DenyExpiredWindowClusterStarts"
        Effect    = "Deny"
        Action    = "elasticmapreduce:RunJobFlow"
        Resource  = "*"
        Condition = { DateGreaterThanEquals = { "aws:CurrentTime" = var.course_window_admission.launch_by } }
      },
      {
        Sid       = "DenyUnapprovedWindowClusterStarts"
        Effect    = "Deny"
        Action    = "elasticmapreduce:RunJobFlow"
        Resource  = "*"
        Condition = { StringNotEquals = { "aws:RequestTag/ScholarChainRun" = var.course_window_admission.run_id } }
      }] : [], local.pipeline_runs_enabled && var.course_window_admission != null ? [
      {
        Sid      = "DescribeOnlyApprovedWindowExecution"
        Effect   = "Allow"
        Action   = "states:DescribeExecution"
        Resource = "arn:aws:states:${var.region}:${var.aws_account_id}:execution:${local.pipeline_name}:${var.course_window_admission.run_id}"
      },
      {
        Sid      = "ReadOnlyApprovedWindowVersion"
        Effect   = "Allow"
        Action   = "ssm:GetParameter"
        Resource = "arn:aws:ssm:${var.region}:${var.aws_account_id}:parameter${local.pipeline_window_version_parameter}"
    }] : [])
  })
}

resource "aws_sqs_queue" "embedding_dead_letter" {
  name                      = "${local.name_prefix}-embedding-dlq"
  message_retention_seconds = 1209600
  sqs_managed_sse_enabled   = true
}

resource "aws_sqs_queue" "embedding" {
  name                       = "${local.name_prefix}-embedding"
  message_retention_seconds  = 345600
  visibility_timeout_seconds = 180
  receive_wait_time_seconds  = 20
  sqs_managed_sse_enabled    = true

  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.embedding_dead_letter.arn
    maxReceiveCount     = local.embedding_max_receive_count
  })
}

resource "aws_sqs_queue_redrive_allow_policy" "embedding_dead_letter" {
  queue_url = aws_sqs_queue.embedding_dead_letter.url
  redrive_allow_policy = jsonencode({
    redrivePermission = "byQueue"
    sourceQueueArns   = [aws_sqs_queue.embedding.arn]
  })
}

resource "aws_sqs_queue_policy" "require_tls" {
  for_each = {
    source      = aws_sqs_queue.embedding
    dead_letter = aws_sqs_queue.embedding_dead_letter
  }

  queue_url = each.value.url
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Sid       = "RequireTransportEncryption"
      Effect    = "Deny"
      Action    = "sqs:*"
      Resource  = each.value.arn
      Principal = "*"
      Condition = { Bool = { "aws:SecureTransport" = "false" } }
    }]
  })
}

output "embedding_queue_url" {
  value = aws_sqs_queue.embedding.url
}
