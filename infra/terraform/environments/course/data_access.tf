locals {
  vector_index_arns = [for index in local.semantic_indexes : index.index_arn]
  neptune_data_arns = [
    for cluster in aws_neptune_cluster.graph :
    "arn:aws:neptune-db:${var.region}:${var.aws_account_id}:${cluster.cluster_resource_id}/*"
  ]
  # The human removes loader access during preparation. A window keeps its verified
  # physical pin through retirement, so the saved delete plan has no IAM update.
  graph_loader_neptune_arns = var.course_unlock_neptune_deletion ? [] : (
    var.course_window_retirement_enabled ? local.runtime_neptune_data_arns : local.neptune_data_arns
  )
  graph_loader_csv_prefixes = sort(distinct([
    for prefix in values(local.runtime_spark_publication_prefixes) : "${prefix}/replay/neptune/"
  ]))
  graph_loader_csv_objects = sort(distinct(flatten([
    for prefix in local.graph_loader_csv_prefixes : [for kind in ["vertices", "edges"] :
      "${aws_s3_bucket.lake["graph"].arn}/${prefix}${kind}-part-*.csv"
    ]
  ])))
  graph_loader_proof_objects = sort(distinct(flatten([
    for prefix in values(local.runtime_spark_publication_prefixes) : [for path in [
      "_SUCCESS", "_publication-index.ndjson", "_load-manifests.ndjson",
      "replay/neptune-files.ndjson", "replay/graph/part-*",
      ] : "${aws_s3_bucket.lake["graph"].arn}/${prefix}/${path}"
    ]
  ])))
  # These policies retain their addresses before any graph view has been approved.
  # The shared TLS deny is valid IAM but grants no read or loader permission.
  graph_loader_tls = {
    Sid       = "RequireTlsForGraphLoadSource"
    Effect    = "Deny"
    Action    = ["s3:GetBucketLocation", "s3:ListBucket", "s3:GetObject"]
    Resource  = [aws_s3_bucket.lake["graph"].arn, "${aws_s3_bucket.lake["graph"].arn}/*"]
    Condition = { Bool = { "aws:SecureTransport" = "false" } }
  }
  graph_loader_list = {
    Sid       = "ListApprovedNeptuneCsvPrefixes"
    Effect    = "Allow"
    Action    = "s3:ListBucket"
    Resource  = aws_s3_bucket.lake["graph"].arn
    Condition = { StringEquals = { "s3:prefix" = local.graph_loader_csv_prefixes } }
  }
  emr_pipeline_work_prefix = "pipeline-work"
  emr_bucket_arns          = [for zone in ["raw", "curated", "artifact", "log"] : aws_s3_bucket.lake[zone].arn]
  emr_work_object_arns = [
    for stage in ["hadoop", "spark"] :
    "${aws_s3_bucket.lake["curated"].arn}/${local.emr_pipeline_work_prefix}/*/${stage}/*"
  ]
  # Legacy Hadoop writes snapshot directories. Seal only the four-stage evidence keys.
  emr_hadoop_proof_arns = [for name in [
    "j09/*", "stages/*", "_driver-result.json", "_publication-index.json", "_PUBLICATION_SUCCESS",
  ] : "${aws_s3_bucket.lake["curated"].arn}/${local.emr_pipeline_work_prefix}/*/hadoop/${name}"]
  emr_input_object_arns = [
    "${aws_s3_bucket.lake["raw"].arn}/bounded/dblp/*",
    "${aws_s3_bucket.lake["artifact"].arn}/releases/*/jobs/*",
  ]
  emr_log_object_arn = "${aws_s3_bucket.lake["log"].arn}/emr/*"
}

locals {
  runtime_query_data_policy = jsonencode({
    Version = "2012-10-17"
    Statement = concat([
      {
        Sid    = "QueryAndEvidenceState"
        Effect = "Allow"
        Action = ["dynamodb:GetItem", "dynamodb:PutItem"]
        Resource = [
          aws_dynamodb_table.data["QuerySession"].arn,
          aws_dynamodb_table.data["EvidenceBundle"].arn,
        ]
      },
      {
        Sid      = "QueryVectorsWithMetadata"
        Effect   = "Allow"
        Action   = ["s3vectors:QueryVectors", "s3vectors:GetVectors"]
        Resource = local.vector_index_arns
      },
      ], length(local.runtime_query_graph_object_arns) == 0 ? [] : [{
        Sid      = "ReadApprovedGraphPublication"
        Effect   = "Allow"
        Action   = "s3:GetObject"
        Resource = local.runtime_query_graph_object_arns
        }], [for arn in local.runtime_neptune_data_arns : {
        Sid       = "ReadGraph"
        Effect    = "Allow"
        Action    = "neptune-db:ReadDataViaQuery"
        Resource  = arn
        Condition = { StringEquals = { "neptune-db:QueryLanguage" = "OpenCypher" } }
    }])
  })
}

resource "aws_iam_policy" "data_runtime" {
  name        = "${local.name_prefix}-runtime-data"
  description = "Query sessions, receipts, evidence, similarity reads and graph reads."
  policy      = local.runtime_query_data_policy

  lifecycle {
    precondition {
      condition     = length(local.runtime_query_data_policy) <= 6144
      error_message = "The approved graph publications exceed the IAM managed policy size limit."
    }
  }
}

resource "aws_iam_policy" "data_worker" {
  name        = "${local.name_prefix}-embedding-data"
  description = "Read source text, track embedding attempts and publish vectors."

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid    = "EmbeddingReceipts"
        Effect = "Allow"
        Action = ["dynamodb:GetItem", "dynamodb:PutItem"]
        Resource = [
          aws_dynamodb_table.data["RunLedger"].arn,
          aws_dynamodb_table.data["ArtifactRegistry"].arn,
        ]
      },
      {
        Sid      = "ReadEmbeddingInput"
        Effect   = "Allow"
        Action   = "s3:GetObject"
        Resource = local.runtime_worker_graph_object_arns
      },
      {
        Sid      = "PublishAndVerifyVectors"
        Effect   = "Allow"
        Action   = ["s3vectors:PutVectors", "s3vectors:GetVectors"]
        Resource = local.vector_index_arns
      },
    ]
  })
}

resource "aws_iam_policy" "data_emr" {
  name        = "${local.name_prefix}-emr-data"
  description = "Scoped EMR application access to its lake inputs, outputs and staging keys."

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = jsondecode(local.pipeline_spark_stage ? jsonencode([
      {
        Sid    = "ReadVerifiedSparkInputsAndOutputs"
        Effect = "Allow"
        Action = "s3:GetObject"
        Resource = [
          "${aws_s3_bucket.lake["artifact"].arn}/${local.pipeline_spark_jar}",
          "${aws_s3_bucket.lake["curated"].arn}/${local.pipeline_spark_input}j09/*",
          local.emr_spark_proof_arn,
        ]
      },
      {
        Sid      = "LocateSparkBuckets"
        Effect   = "Allow"
        Action   = "s3:GetBucketLocation"
        Resource = [for zone in ["artifact", "curated", "graph", "log"] : aws_s3_bucket.lake[zone].arn]
      },
      {
        # S3A probes implicit input directories and new output with HEAD.
        # S3 requires bucket list permission to report a missing marker as 404.
        Sid      = "ProbeAbsentSparkDirectoryKeys"
        Effect   = "Allow"
        Action   = "s3:ListBucket"
        Resource = [for zone in ["curated", "graph"] : aws_s3_bucket.lake[zone].arn]
      },
      {
        Sid      = "WriteSparkOutputAndLogs"
        Effect   = "Allow"
        Action   = ["s3:PutObject", "s3:AbortMultipartUpload", "s3:ListMultipartUploadParts"]
        Resource = [local.emr_spark_proof_arn, local.emr_log_object_arn]
      },
      {
        Sid      = "ListPendingSparkUploads"
        Effect   = "Allow"
        Action   = "s3:ListBucketMultipartUploads"
        Resource = [for zone in ["graph", "log"] : aws_s3_bucket.lake[zone].arn]
      },
      ]) : local.pipeline_four_stage ? jsonencode([
      {
        Sid    = "ReadOnlyApprovedHadoopInputsAndRun"
        Effect = "Allow"
        Action = "s3:GetObject"
        Resource = concat([
          "${aws_s3_bucket.lake["raw"].arn}/${var.bounded_pipeline.source_key}",
          "${aws_s3_bucket.lake["artifact"].arn}/${local.pipeline_hadoop}",
          ], local.emr_hadoop_proof_arns,
        [for key in local.pipeline_hadoop_script_keys : "${aws_s3_bucket.lake["artifact"].arn}/${key}"])
      },
      {
        Sid      = "LocateCourseBuckets"
        Effect   = "Allow"
        Action   = "s3:GetBucketLocation"
        Resource = local.emr_bucket_arns
      },
      {
        Sid       = "ListHadoopRun"
        Effect    = "Allow"
        Action    = "s3:ListBucket"
        Resource  = aws_s3_bucket.lake["curated"].arn
        Condition = { StringLike = { "s3:prefix" = "${local.emr_pipeline_work_prefix}/*/hadoop/" } }
      },
      {
        Sid       = "CreateHadoopRunObjects"
        Effect    = "Allow"
        Action    = "s3:PutObject"
        Resource  = local.emr_hadoop_proof_arns
        Condition = { StringEquals = { "s3:if-none-match" = "*" } }
      },
      {
        Sid      = "WriteEmrLogs"
        Effect   = "Allow"
        Action   = ["s3:PutObject", "s3:AbortMultipartUpload", "s3:ListMultipartUploadParts"]
        Resource = local.emr_log_object_arn
      },
      {
        Sid      = "ListPendingLogUploads"
        Effect   = "Allow"
        Action   = "s3:ListBucketMultipartUploads"
        Resource = aws_s3_bucket.lake["log"].arn
      },
      ]) : jsonencode([
      {
        Sid      = "ListPipelineBuckets"
        Effect   = "Allow"
        Action   = ["s3:GetBucketLocation", "s3:ListBucket"]
        Resource = local.emr_bucket_arns
      },
      {
        Sid      = "ReadPipelineInputsAndWork"
        Effect   = "Allow"
        Action   = "s3:GetObject"
        Resource = concat(local.emr_input_object_arns, local.emr_work_object_arns)
      },
      {
        Sid      = "WritePipelineOutputs"
        Effect   = "Allow"
        Action   = ["s3:PutObject", "s3:AbortMultipartUpload", "s3:ListMultipartUploadParts"]
        Resource = concat(local.emr_work_object_arns, [local.emr_log_object_arn])
      },
      {
        Sid      = "ListPendingOutputUploads"
        Effect   = "Allow"
        Action   = "s3:ListBucketMultipartUploads"
        Resource = [aws_s3_bucket.lake["curated"].arn, aws_s3_bucket.lake["log"].arn]
      },
      {
        # Hadoop retries clear failed output and rename the pending manifest.
        Sid      = "RetryAndCommitRunWork"
        Effect   = "Allow"
        Action   = "s3:DeleteObject"
        Resource = local.emr_work_object_arns
      },
    ]))
  })
}

# AWS Neptune's bulk loader uses an associated RDS service role to read S3.
# https://docs.aws.amazon.com/neptune/latest/userguide/bulk-load-tutorial-IAM-CreateRole.html
resource "aws_iam_role" "neptune_bulk_read" {
  count = var.enable_neptune ? 1 : 0

  name = "${local.name_prefix}-neptune-bulk-read"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "sts:AssumeRole"
      Principal = { Service = "rds.amazonaws.com" }
    }]
  })
}

resource "aws_iam_role_policy" "neptune_bulk_read" {
  count = var.enable_neptune ? 1 : 0

  name = "graph-source-read"
  role = aws_iam_role.neptune_bulk_read[0].name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = concat([local.graph_loader_tls], [for statement in [
      local.graph_loader_list,
      {
        Sid      = "LocateGraphBucket"
        Effect   = "Allow"
        Action   = "s3:GetBucketLocation"
        Resource = aws_s3_bucket.lake["graph"].arn
      },
      {
        Sid      = "ReadApprovedNeptuneCsvObjects"
        Effect   = "Allow"
        Action   = "s3:GetObject"
        Resource = local.graph_loader_csv_objects
      },
    ] : statement if length(local.graph_loader_csv_prefixes) > 0])
  })
}

resource "aws_iam_policy" "data_graph_loader" {
  count = var.enable_neptune ? 1 : 0

  name        = "${local.name_prefix}-graph-loader-data"
  description = "Verify graph CSV artifacts and run bulk loads against the course database."

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = concat([local.graph_loader_tls], [for statement in [
      local.graph_loader_list,
      {
        Sid      = "VerifyApprovedGraphLoadObjects"
        Effect   = "Allow"
        Action   = "s3:GetObject"
        Resource = sort(concat(local.graph_loader_csv_objects, local.graph_loader_proof_objects))
      },
      ] : statement if length(local.graph_loader_csv_prefixes) > 0
      ], length(local.graph_loader_csv_prefixes) == 0 || length(local.graph_loader_neptune_arns) == 0 ? [] : [{
        Sid      = "SubmitAndPollLoad"
        Effect   = "Allow"
        Action   = ["neptune-db:StartLoaderJob", "neptune-db:GetLoaderJobStatus"]
        Resource = local.graph_loader_neptune_arns
    }])
  })

  lifecycle {
    precondition {
      condition = !var.course_window_retirement_enabled || var.course_retire_neptune || var.runtime_neptune_connection == null || try(
        var.runtime_neptune_connection.endpoint == local.neptune_endpoint &&
        var.runtime_neptune_connection.cluster_resource_id == one(aws_neptune_cluster.graph[*].cluster_resource_id), false,
      )
      error_message = "The window loader pin must match the configured Neptune writer and cluster resource ID."
    }
  }
}
