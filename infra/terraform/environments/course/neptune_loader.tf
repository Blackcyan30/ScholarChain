variable "runtime_neptune_loader" {
  description = "Opt into one private load of a verified Spark graph view during its own approved course window, pinned by run, deadline and image."
  type = object({
    tenant                   = string
    publication_index_sha256 = string
    window_run_id            = string
    launch_by                = string
    image_digest             = string
    # The loader's whole-advance bound in seconds (SCHOLARCHAIN_NEPTUNE_LOAD_MAX_SECONDS,
    # 35 to 1200). Null keeps the binary default of 35 s and the lease at launch_by.
    load_max_seconds = optional(number)
  })
  default = null

  validation {
    condition = var.runtime_neptune_loader == null || try(
      can(regex("^[A-Za-z0-9][A-Za-z0-9._@:-]{0,127}$", var.runtime_neptune_loader.tenant)) &&
      can(regex("^[0-9a-f]{64}$", var.runtime_neptune_loader.publication_index_sha256)) &&
      can(regex("^[a-z0-9][a-z0-9-]{0,47}$", var.runtime_neptune_loader.window_run_id)) &&
      can(regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$", var.runtime_neptune_loader.launch_by)) &&
      can(timecmp(var.runtime_neptune_loader.launch_by, var.runtime_neptune_loader.launch_by)) &&
      can(regex("^sha256:[0-9a-f]{64}$", var.runtime_neptune_loader.image_digest)) &&
      (var.runtime_neptune_loader.load_max_seconds == null || try(
        floor(var.runtime_neptune_loader.load_max_seconds) == var.runtime_neptune_loader.load_max_seconds &&
        var.runtime_neptune_loader.load_max_seconds >= 35 && var.runtime_neptune_loader.load_max_seconds <= 1200, false,
      )), false,
    )
    error_message = "Select one approved Spark view, its bare lowercase publication index SHA-256, the window run ID and UTC launch_by it was loaded in, the immutable sha256 image digest, and an optional whole load_max_seconds from 35 to 1200."
  }
}

locals {
  neptune_loader_configured = var.runtime_neptune_loader != null
  neptune_loader_view       = try(var.runtime_graph_views[var.runtime_neptune_loader.tenant], null)
  neptune_loader_export_key = try(local.runtime_spark_publication_prefixes[var.runtime_neptune_loader.tenant], null)
  neptune_loader_csv_prefix = local.neptune_loader_export_key == null ? null : "${local.neptune_loader_export_key}/replay/neptune/"
  neptune_loader_bucket     = aws_s3_bucket.lake["graph"]
  neptune_loader_export_uri = local.neptune_loader_export_key == null ? null : "s3://${local.neptune_loader_bucket.bucket}/${local.neptune_loader_export_key}"
  neptune_loader_name       = "${local.name_prefix}-neptune-loader"
  # The loader view pins its own image, so a later release or a cleanup without the
  # runtime image variables does not rewrite the approved definition.
  neptune_loader_image    = local.neptune_loader_configured ? "${aws_ecr_repository.runtime.repository_url}@${var.runtime_neptune_loader.image_digest}" : null
  neptune_loader_retiring = var.course_retire_nat || var.course_retire_neptune || var.course_unlock_neptune_deletion
  # The private course network a loader with a live lease may exist in, armed or not.
  neptune_loader_private_network = (
    var.environment == "course" && var.ephemeral && var.enable_neptune && var.enable_private_egress &&
    var.course_window_retirement_enabled && var.course_window_neptune_deletion_waiver &&
    !var.course_cleanup_enabled &&
    var.runtime_neptune_connection != null && local.neptune_loader_view != null
  )
  neptune_loader_private_window = (
    local.neptune_loader_private_network &&
    var.runtime_image_digest != null && var.runtime_image_git_sha != null &&
    try(var.runtime_image_digest == var.runtime_neptune_loader.image_digest, false) &&
    var.course_window_admission != null
  )
  # The loader is pinned to its own window. Its window checks arm only while the current
  # admission names that run; a later admission leaves a stale loader as it is.
  neptune_loader_window_armed = try(
    var.course_window_admission.run_id == var.runtime_neptune_loader.window_run_id, false,
  )
  neptune_loader_window_matches = try(
    local.neptune_loader_view.workflow_run_id == var.runtime_neptune_loader.window_run_id &&
    (!local.neptune_loader_window_armed || var.course_window_admission.launch_by == var.runtime_neptune_loader.launch_by),
    false,
  )
  neptune_loader_writer_matches = try(
    var.runtime_neptune_connection.endpoint == local.neptune_endpoint &&
    var.runtime_neptune_connection.cluster_resource_id == one(aws_neptune_cluster.graph[*].cluster_resource_id),
    false,
  )
  neptune_loader_launch_eligible = (
    local.neptune_loader_configured && !local.neptune_loader_retiring &&
    local.neptune_loader_window_armed && local.neptune_loader_private_window &&
    local.neptune_loader_window_matches && local.neptune_loader_writer_matches
  )
  neptune_loader_window_deadline   = try(var.runtime_neptune_loader.launch_by, null)
  neptune_loader_load_max_seconds  = try(var.runtime_neptune_loader.load_max_seconds, null)
  neptune_loader_load_max_duration = try("${local.neptune_loader_load_max_seconds}s", null)
  # P15-T8: a signed load bound extends the IAM lease that far past launch_by, so a load the
  # launcher starts at the cutoff can finish its whole advance inside it. Without a bound
  # the lease ends at launch_by and the launcher's first-launch margin covers the 35 s.
  neptune_loader_lease_end = (
    local.neptune_loader_load_max_seconds == null ? local.neptune_loader_window_deadline :
    timeadd(local.neptune_loader_window_deadline, local.neptune_loader_load_max_duration)
  )
  neptune_loader_window_valid = try(
    timecmp(local.neptune_loader_window_deadline, plantimestamp()) > 0 &&
    timecmp(local.neptune_loader_lease_end, timeadd(plantimestamp(), "8h")) <= 0,
    false,
  )
  # The lease and the window's runtime_stop_at both reach the bound past launch_by; a
  # missing or unreadable stop time fails closed.
  neptune_loader_load_bound_fits = local.neptune_loader_load_max_seconds == null || try(
    timecmp(local.neptune_loader_lease_end, timeadd(local.neptune_loader_window_deadline, local.neptune_loader_load_max_duration)) >= 0 &&
    timecmp(var.runtime_stop_at, local.neptune_loader_lease_end) >= 0,
    false,
  )
  neptune_loader_lease_live = try(timecmp(local.neptune_loader_lease_end, plantimestamp()) > 0, true)
  # Outside its window a loader's lease must already have ended, or end no later than the
  # current window, so no admission extends it; while that lease is live the loader must
  # still sit in a private course window (P14-T22), so none is born live outside one.
  # Fix 3 (F2 b) note: a cleanup plan has no admission (foundation_variables.tf:85,101), so
  # it takes the first branch and refuses a kept loader until the loader's launch_by (the
  # S4 admission deadline, at most 8 h after the S4 plan) has passed. Plan cleanup after it.
  neptune_loader_lease_settled = try(
    var.course_window_admission == null ?
    timecmp(local.neptune_loader_lease_end, plantimestamp()) <= 0 :
    timecmp(local.neptune_loader_lease_end, var.course_window_admission.launch_by) <= 0,
    false,
  )

  # Retain the approved task and policies through retirement and later windows. Derive the
  # pins from the loader view and the verified inputs, never from the current admission,
  # so retiring the writer or admitting a later run does not rewrite this definition.
  neptune_loader_config = (
    local.neptune_loader_configured && local.neptune_loader_view != null &&
    local.neptune_loader_export_key != null && var.runtime_neptune_connection != null
    ) ? {
    version              = 1
    accountId            = var.aws_account_id
    clusterResourceId    = var.runtime_neptune_connection.cluster_resource_id
    writerEndpoint       = var.runtime_neptune_connection.endpoint
    bulkRoleArn          = one(aws_iam_role.neptune_bulk_read[*].arn)
    dynamoTables         = { for name, table in aws_dynamodb_table.data : name => table.name }
    runId                = local.neptune_loader_view.run_id
    exportUri            = local.neptune_loader_export_uri
    publicationIndexHash = "sha256:${var.runtime_neptune_loader.publication_index_sha256}"
    loadManifestsHash    = "sha256:${local.neptune_loader_view.manifest_sha256}"
  } : null
  neptune_loader_container = local.neptune_loader_config == null ? null : {
    name                   = "neptune-loader"
    command                = ["neptune-load"]
    image                  = local.neptune_loader_image
    essential              = true
    user                   = "10001:10001"
    readonlyRootFilesystem = true
    environment = concat([
      { name = "AWS_REGION", value = var.region },
      { name = "SCHOLARCHAIN_NEPTUNE_LOAD_CONFIG", value = jsonencode(local.neptune_loader_config) },
      ], local.neptune_loader_load_max_seconds == null ? [] : [
      { name = "SCHOLARCHAIN_NEPTUNE_LOAD_MAX_SECONDS", value = tostring(local.neptune_loader_load_max_seconds) },
    ])
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = one(aws_cloudwatch_log_group.neptune_loader[*].name)
        "awslogs-region"        = var.region
        "awslogs-stream-prefix" = "loader"
      }
    }
  }

  neptune_loader_ledger_key = local.neptune_loader_config == null ? null : join(":", [
    "neptune", var.aws_account_id, var.region, var.runtime_neptune_connection.cluster_resource_id,
    sha256("${local.neptune_loader_bucket.bucket}/${local.neptune_loader_csv_prefix}"),
  ])
  neptune_loader_lease = {
    DateLessThan = { "aws:CurrentTime" = local.neptune_loader_lease_end }
  }
  neptune_loader_app_policy = local.neptune_loader_config == null ? null : {
    Version = "2012-10-17"
    Statement = [
      {
        Sid      = "ListCsv"
        Effect   = "Allow"
        Action   = ["s3:ListBucket"]
        Resource = local.neptune_loader_bucket.arn
        Condition = merge(local.neptune_loader_lease, {
          StringEquals = { "s3:prefix" = local.neptune_loader_csv_prefix }
        })
      },
      {
        Sid    = "ReadSparkPublication"
        Effect = "Allow"
        Action = ["s3:GetObject"]
        Resource = [for path in [
          "_SUCCESS", "_publication-index.ndjson", "_load-manifests.ndjson",
          "replay/neptune-files.ndjson", "replay/graph/part-*",
          "replay/neptune/vertices-part-*.csv", "replay/neptune/edges-part-*.csv",
        ] : "${local.neptune_loader_bucket.arn}/${local.neptune_loader_export_key}/${path}"]
        Condition = local.neptune_loader_lease
      },
      {
        Sid      = "RecordSubmission"
        Effect   = "Allow"
        Action   = ["dynamodb:GetItem", "dynamodb:PutItem"]
        Resource = aws_dynamodb_table.data["ArtifactRegistry"].arn
        Condition = merge(local.neptune_loader_lease, {
          "ForAllValues:StringEquals" = { "dynamodb:LeadingKeys" = [local.neptune_loader_ledger_key] }
          Null                        = { "dynamodb:LeadingKeys" = "false" }
        })
      },
      {
        Sid       = "LoadGraph"
        Effect    = "Allow"
        Action    = ["neptune-db:StartLoaderJob", "neptune-db:GetLoaderJobStatus"]
        Resource  = "arn:aws:neptune-db:${var.region}:${var.aws_account_id}:${var.runtime_neptune_connection.cluster_resource_id}/*"
        Condition = local.neptune_loader_lease
      },
    ]
  }
  neptune_loader_execution_policy = local.neptune_loader_configured ? {
    Version = "2012-10-17"
    Statement = [
      {
        Sid      = "EcrLogin"
        Effect   = "Allow"
        Action   = ["ecr:GetAuthorizationToken"]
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
        Sid      = "WriteLoaderLogs"
        Effect   = "Allow"
        Action   = ["logs:CreateLogStream", "logs:PutLogEvents"]
        Resource = "${one(aws_cloudwatch_log_group.neptune_loader[*].arn)}:log-stream:loader/*"
      },
    ]
  } : null
}

resource "aws_iam_role" "neptune_loader" {
  count = local.neptune_loader_configured ? 1 : 0

  name               = local.neptune_loader_name
  assume_role_policy = local.runtime_trust
}

resource "aws_iam_role" "neptune_loader_execution" {
  count = local.neptune_loader_configured ? 1 : 0

  name               = "${local.neptune_loader_name}-execution"
  assume_role_policy = local.runtime_trust
}

resource "aws_iam_role_policy" "neptune_loader" {
  count = local.neptune_loader_configured ? 1 : 0

  name   = "verify-and-load-pinned-publication"
  role   = aws_iam_role.neptune_loader[0].name
  policy = jsonencode(local.neptune_loader_app_policy)
}

resource "aws_iam_role_policy" "neptune_loader_execution" {
  count = local.neptune_loader_configured ? 1 : 0

  name   = "pull-image-and-send-loader-logs"
  role   = aws_iam_role.neptune_loader_execution[0].name
  policy = jsonencode(local.neptune_loader_execution_policy)
}

resource "aws_cloudwatch_log_group" "neptune_loader" {
  count = local.neptune_loader_configured ? 1 : 0

  name              = "/scholarchain/${var.environment}/ecs/neptune-loader"
  retention_in_days = 7
}

resource "aws_ecs_task_definition" "neptune_loader" {
  count = local.neptune_loader_configured ? 1 : 0

  family                   = local.neptune_loader_name
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  # 1 vCPU and 6 GB: the 75 % heap (4.5 GiB) covers the typed graph of the signed
  # 102,000-work bound (P15-T5 limits, section 3); billed only while the one-shot task runs.
  cpu                   = "1024"
  memory                = "6144"
  execution_role_arn    = aws_iam_role.neptune_loader_execution[0].arn
  task_role_arn         = aws_iam_role.neptune_loader[0].arn
  container_definitions = jsonencode([local.neptune_loader_container])

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "ARM64"
  }

  depends_on = [
    aws_iam_role_policy.neptune_loader,
    aws_iam_role_policy.neptune_loader_execution,
    aws_s3_bucket_policy.lake_tls["graph"],
  ]

  lifecycle {
    precondition {
      condition     = !local.neptune_loader_window_armed || local.neptune_loader_private_window
      error_message = "The Neptune loader requires a private course window, approved graph view, image and writer pin."
    }
    precondition {
      condition     = local.neptune_loader_window_matches
      error_message = "The Neptune loader window must match the approved Spark workflow run."
    }
    precondition {
      condition     = local.neptune_loader_retiring || local.neptune_loader_writer_matches
      error_message = "The Neptune loader writer and cluster pins must match the provisioned Neptune writer."
    }
    precondition {
      condition     = local.neptune_loader_retiring || !local.neptune_loader_window_armed || local.neptune_loader_window_valid
      error_message = "The Neptune loader lease must end within the next eight hours."
    }
    precondition {
      condition     = local.neptune_loader_retiring || !local.neptune_loader_window_armed || local.neptune_loader_load_bound_fits
      error_message = "A Neptune loader with load_max_seconds needs its lease and runtime_stop_at at least that many seconds past launch_by."
    }
    precondition {
      condition     = local.neptune_loader_window_armed || local.neptune_loader_lease_settled
      error_message = "A Neptune loader outside its own window must hold a lease that has ended or ends by the current window deadline."
    }
    precondition {
      condition     = local.neptune_loader_window_armed || !local.neptune_loader_lease_live || local.neptune_loader_private_network
      error_message = "A Neptune loader with a live lease outside its own window requires a private course window."
    }
  }
}

output "neptune_loader_launch" {
  description = "Exact task and private networking for a separately signed loader launch. Verify the lease again at execution."
  value = local.neptune_loader_launch_eligible ? {
    schemaVersion     = 1
    accountId         = var.aws_account_id
    region            = var.region
    environment       = var.environment
    launchBy          = local.neptune_loader_window_deadline
    windowRunId       = var.course_window_admission.run_id
    releaseRevision   = var.runtime_image_git_sha
    image             = local.neptune_loader_image
    clusterArn        = aws_ecs_cluster.runtime.arn
    taskDefinitionArn = one(aws_ecs_task_definition.neptune_loader[*].arn)
    taskRoleArn       = one(aws_iam_role.neptune_loader[*].arn)
    executionRoleArn  = one(aws_iam_role.neptune_loader_execution[*].arn)
    launchType        = "FARGATE"
    taskCount         = 1
    publication       = local.neptune_loader_config
    networkConfiguration = {
      awsvpcConfiguration = {
        assignPublicIp = "DISABLED"
        subnets        = sort(local.app_subnet_ids)
        securityGroups = aws_security_group.neptune_loader[*].id
      }
    }
  } : null
}
