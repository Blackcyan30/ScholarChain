locals {
  runtime_trust = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "sts:AssumeRole"
      Principal = { Service = "ecs-tasks.amazonaws.com" }
      Condition = {
        StringEquals = { "aws:SourceAccount" = var.aws_account_id }
        ArnLike      = { "aws:SourceArn" = "arn:aws:ecs:${var.region}:${var.aws_account_id}:*" }
      }
    }]
  })
  bedrock_model_arns = {
    query = [
      # A mantle answer model is not a bedrock:InvokeModel resource; it has its own statement below.
      for id in sort(distinct(compact([var.runtime_answer_provider == "bedrock-mantle" ? null : var.runtime_answer_model_id, var.runtime_embedding_model_id]))) :
      "arn:aws:bedrock:${var.region}::foundation-model/${id}"
    ]
    # P15-T32: the worker may embed in each listed Region (var.region alone when unset); the
    # query path stays in var.region.
    worker = var.runtime_embedding_model_id == null ? [] : [
      for region in sort(local.runtime_worker_embedding_regions) :
      "arn:aws:bedrock:${region}::foundation-model/${var.runtime_embedding_model_id}"
    ]
  }
  runtime_neptune_data_arns = var.runtime_neptune_connection == null ? [] : [
    "arn:aws:neptune-db:${var.region}:${var.aws_account_id}:${var.runtime_neptune_connection.cluster_resource_id}/*",
  ]
  runtime_text_paths = ["texts/*.txt", "texts/*.txt.sources.json"]
  runtime_query_export_paths = concat([
    "_SUCCESS",
    "_publication-index.ndjson",
    "_run-manifest.json",
    "_load-manifests.ndjson",
    "replay/runtime-metrics/part-*",
    "replay/runtime-researchers/part-*",
    "replay/dynamodb/part-*",
    "replay/graph/part-*",
  ], local.runtime_text_paths)
  runtime_query_graph_object_arns = sort(distinct(flatten([
    for prefix in values(local.runtime_spark_publication_prefixes) : [
      for path in local.runtime_query_export_paths : "${aws_s3_bucket.lake["graph"].arn}/${prefix}/${path}"
    ]
  ])))
  # Shard and text patterns also permit their lineage sidecars read by S3BoundedTextReader.
  runtime_worker_graph_object_arns = [
    for path in concat(["replay/vector-jobs/part-*"], local.runtime_text_paths) :
    "${aws_s3_bucket.lake["graph"].arn}/${local.emr_pipeline_work_prefix}/*/spark/run_id=*/window=*/${path}"
  ]
}

resource "aws_iam_role" "runtime_execution" {
  name               = "${local.name_prefix}-ecs-execution"
  assume_role_policy = local.runtime_trust
}

resource "aws_iam_role_policy" "runtime_execution" {
  name = "pull-image-and-send-logs"
  role = aws_iam_role.runtime_execution.name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = concat([
      {
        Sid      = "EcrLogin"
        Effect   = "Allow"
        Action   = "ecr:GetAuthorizationToken"
        Resource = "*"
      },
      {
        Sid    = "PullRuntimeImage"
        Effect = "Allow"
        Action = [
          "ecr:BatchCheckLayerAvailability", "ecr:BatchGetImage", "ecr:GetDownloadUrlForLayer",
        ]
        Resource = aws_ecr_repository.runtime.arn
      },
      {
        Sid      = "WriteRuntimeLogs"
        Effect   = "Allow"
        Action   = ["logs:CreateLogStream", "logs:PutLogEvents"]
        Resource = [for group in aws_cloudwatch_log_group.runtime : "${group.arn}:log-stream:runtime/*"]
      },
      ], var.runtime_api_secret_arn == null ? [] : [{
        Sid      = "ReadApiConfiguration"
        Effect   = "Allow"
        Action   = "secretsmanager:GetSecretValue"
        Resource = var.runtime_api_secret_arn
    }])
  })
}

resource "aws_iam_role" "runtime_component" {
  for_each = local.runtime_roles

  name               = "${local.name_prefix}-ecs-${each.value}"
  assume_role_policy = local.runtime_trust
}

resource "aws_iam_role_policy_attachment" "runtime_data" {
  for_each = setintersection(local.runtime_roles, ["query", "worker"])

  role       = aws_iam_role.runtime_component[each.value].name
  policy_arn = each.value == "query" ? aws_iam_policy.data_runtime.arn : aws_iam_policy.data_worker.arn
}

resource "aws_iam_role_policy" "runtime_evidence" {
  count = contains(local.runtime_roles, "evidence") ? 1 : 0

  name = "read-query-and-evidence"
  role = aws_iam_role.runtime_component["evidence"].name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect = "Allow"
        Action = "dynamodb:GetItem"
        Resource = [
          aws_dynamodb_table.data["QuerySession"].arn,
          aws_dynamodb_table.data["EvidenceBundle"].arn,
        ]
      },
      {
        Effect   = "Allow"
        Action   = "dynamodb:PutItem"
        Resource = aws_dynamodb_table.data["EvidenceBundle"].arn
        Condition = {
          "ForAllValues:StringLike" = { "dynamodb:LeadingKeys" = ["service-evidence:*"] }
          Null                      = { "dynamodb:LeadingKeys" = "false" }
        }
      },
    ]
  })
}

resource "aws_iam_role_policy" "runtime_graph" {
  count = contains(local.runtime_roles, "graph") && var.runtime_neptune_connection != null ? 1 : 0

  name = "read-course-graph"
  role = aws_iam_role.runtime_component["graph"].name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "neptune-db:ReadDataViaQuery"
      Resource  = local.runtime_neptune_data_arns
      Condition = { StringEquals = { "neptune-db:QueryLanguage" = "OpenCypher" } }
    }]
  })
}

resource "aws_iam_role_policy" "runtime_model" {
  for_each = {
    for component, arns in local.bedrock_model_arns : component => arns
    if length(arns) > 0 && contains(local.runtime_roles, component)
  }

  name = "invoke-approved-bedrock-models"
  role = aws_iam_role.runtime_component[each.key].name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = "bedrock:InvokeModel"
      Resource = each.value
    }]
  })
}

# bedrock-mantle authorizes CreateInference on a Mantle project, and the project ARN is not
# known to this stack, so the statement uses Resource "*" and is bounded by the exact model
# through the bedrock-mantle:Model condition key. It never grants bearer-token calls or any
# other bedrock-mantle action.
# https://docs.aws.amazon.com/service-authorization/latest/reference/list_bedrock-mantle.html
resource "aws_iam_role_policy" "runtime_mantle" {
  count = local.runtime_mantle && var.runtime_answer_model_id != null && contains(local.runtime_roles, "query") ? 1 : 0

  name = "invoke-approved-mantle-model"
  role = aws_iam_role.runtime_component["query"].name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "bedrock-mantle:CreateInference"
      Resource  = "*"
      Condition = { StringEquals = { "bedrock-mantle:Model" = var.runtime_answer_model_id } }
    }]
  })
}

resource "aws_iam_role_policy" "runtime_queue" {
  count = contains(local.runtime_roles, "worker") ? 1 : 0

  name = "consume-embedding-work"
  role = aws_iam_role.runtime_component["worker"].name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect = "Allow"
      Action = [
        "sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:ChangeMessageVisibility", "sqs:GetQueueAttributes",
      ]
      Resource = aws_sqs_queue.embedding.arn
    }]
  })
}

variable "release_principal_arn" {
  description = "Optional existing IAM role allowed to assume the scoped artifact and release verification role."
  type        = string
  default     = null

  validation {
    condition = var.release_principal_arn == null || can(regex(
      "^arn:aws:iam::${var.aws_account_id}:role/[A-Za-z0-9_+=,.@/-]+$", var.release_principal_arn,
    ))
    error_message = "Provide an existing IAM role ARN in this account."
  }
}

resource "aws_iam_role" "release" {
  count = var.release_principal_arn == null ? 0 : 1

  name = "${local.name_prefix}-release"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "sts:AssumeRole"
      Principal = { AWS = var.release_principal_arn }
    }]
  })
}

resource "aws_iam_role_policy" "release" {
  count = length(aws_iam_role.release)

  name = "publish-and-verify-release-artifacts"
  role = aws_iam_role.release[0].name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid      = "EcrLogin"
        Effect   = "Allow"
        Action   = "ecr:GetAuthorizationToken"
        Resource = "*"
      },
      {
        Sid    = "PublishAndVerifyRuntimeDigest"
        Effect = "Allow"
        Action = [
          "ecr:BatchCheckLayerAvailability", "ecr:InitiateLayerUpload", "ecr:UploadLayerPart",
          "ecr:CompleteLayerUpload", "ecr:PutImage", "ecr:DescribeImages",
        ]
        Resource = aws_ecr_repository.runtime.arn
      },
      {
        Sid      = "PublishApprovedPackageObjects"
        Effect   = "Allow"
        Action   = ["s3:GetObject", "s3:PutObject", "s3:AbortMultipartUpload"]
        Resource = "${aws_s3_bucket.lake["artifact"].arn}/releases/*"
      },
      {
        Sid    = "VerifyCourseRunningRevision"
        Effect = "Allow"
        Action = ["ecs:DescribeServices", "ecs:DescribeTasks"]
        Resource = [
          "arn:aws:ecs:${var.region}:${var.aws_account_id}:service/${local.runtime_name}/*",
          "arn:aws:ecs:${var.region}:${var.aws_account_id}:task/${local.runtime_name}/*",
        ]
      },
      {
        Sid       = "ListCourseTasks"
        Effect    = "Allow"
        Action    = "ecs:ListTasks"
        Resource  = "*"
        Condition = { ArnEquals = { "ecs:cluster" = aws_ecs_cluster.runtime.arn } }
      },
      {
        Sid      = "DescribeTaskDefinitionForRevisionVerification"
        Effect   = "Allow"
        Action   = "ecs:DescribeTaskDefinition"
        Resource = "*"
      },
    ]
  })
}
