locals {
  lake_zones = toset(["raw", "curated", "graph", "rag", "artifact", "log", "report"])
  dynamodb_tables = {
    RunLedger        = "run-ledger"
    EntityLinkCache  = "entity-link-cache"
    QuerySession     = "query-session"
    EvidenceBundle   = "evidence-bundle"
    ArtifactRegistry = "artifact-registry"
  }
  vector_indexes = toset([
    "researcher-profile-v1",
    "collaboration-community-v1",
    "paper-abstract-v1",
    "collaboration-path-v1",
    "topic-institution-summary-v1",
  ])
  vector_non_filterable_fields = ["sourcePointersHash", "textHash", "textS3Uri"]
  semantic_indexes = merge(
    aws_s3vectors_index.semantic,
    aws_s3vectors_index.semantic_persistent,
  )
  raw_staging_objects = setunion(
    toset([
      "dblp/snapshot_date=2026-11-01/dblp-2023-06-28.dtd.staging",
      "dblp/snapshot_date=2026-11-01/dblp-2026-11-01.xml.gz.staging",
    ]),
    toset([
      for part in concat([for n in range(10) : "activities_${n}"], ["activities_X", "summaries"]) :
      "orcid/snapshot_date=2026-10-22/ORCID_2026_10_${part}.tar.gz.staging"
    ]),
    var.additional_raw_staging_objects,
  )
  neptune_deletion_protection = !(var.course_unlock_neptune_deletion || var.course_window_neptune_deletion_waiver)
  neptune_endpoint            = var.course_unlock_neptune_deletion ? null : one(aws_neptune_cluster.graph[*].endpoint)
  neptune_final_snapshot = var.course_window_neptune_deletion_waiver && var.course_window_admission != null ? (
    "${local.name_prefix}-graph-final-${substr(sha256(var.course_window_admission.run_id), 0, 12)}"
  ) : "${local.name_prefix}-graph-final"

  emr_spark_proof_arn = "${aws_s3_bucket.lake["graph"].arn}/${local.emr_pipeline_work_prefix}/*/spark/*"
  pipeline_immutable_objects = {
    # The signed larger input and its producer manifest live under dblp-subset/ and stay create-only.
    raw     = ["${aws_s3_bucket.lake["raw"].arn}/bounded/dblp/*", "${aws_s3_bucket.lake["raw"].arn}/dblp-subset/*"]
    curated = local.emr_hadoop_proof_arns
    graph   = [local.emr_spark_proof_arn]
    artifact = [
      "${aws_s3_bucket.lake["artifact"].arn}/releases/*/jobs/*",
      "${aws_s3_bucket.lake["artifact"].arn}/releases/*/bootstrap/*",
    ]
    report = ["${aws_s3_bucket.lake["report"].arn}/windows/*"]
  }
}

variable "enable_neptune" {
  description = "Enable the private, continuously metered Neptune writer for an approved run."
  type        = bool
  default     = false
}

variable "vector_dimension" {
  description = "Titan Text Embeddings V2 output length shared by writers and readers."
  type        = number
  default     = 1024

  validation {
    condition     = contains([256, 512, 1024], var.vector_dimension)
    error_message = "Use a supported Titan V2 dimension: 256, 512, or 1024."
  }
}

variable "additional_raw_staging_objects" {
  description = "At most 100 full staging names from the approved bounded dataset manifest."
  type        = set(string)
  default     = []

  validation {
    condition = length(var.additional_raw_staging_objects) <= 100 && alltrue([
      for name in var.additional_raw_staging_objects : length(name) <= 512 && can(regex(
        "^(dblp|openalex|orcid)/snapshot_date=[0-9]{4}-[0-9]{2}-[0-9]{2}/([A-Za-z0-9][A-Za-z0-9._=+-]*/)*[A-Za-z0-9][A-Za-z0-9._=+-]*\\.(gz|dtd)\\.staging$",
        name,
      )) && !strcontains(trimsuffix(name, ".staging"), ".staging")
    ])
    error_message = "Use up to 100 full approved snapshot object names ending in .gz.staging or .dtd.staging."
  }
}

resource "aws_s3_bucket" "lake" {
  for_each = local.lake_zones

  bucket        = "${local.name_prefix}-${var.aws_account_id}-${var.region}-${each.key}"
  force_destroy = false
  tags          = merge(local.tags, { DataZone = each.key })
}

resource "aws_s3_bucket_ownership_controls" "lake" {
  for_each = aws_s3_bucket.lake
  bucket   = each.value.id

  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

resource "aws_s3_bucket_public_access_block" "lake" {
  for_each = aws_s3_bucket.lake
  bucket   = each.value.id

  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_versioning" "lake" {
  for_each = aws_s3_bucket.lake
  bucket   = each.value.id

  versioning_configuration {
    status = "Enabled"
  }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "lake" {
  for_each = aws_s3_bucket.lake
  bucket   = each.value.id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

resource "aws_s3_bucket_policy" "lake_tls" {
  for_each = aws_s3_bucket.lake
  bucket   = each.value.id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = concat([
      {
        Sid       = "RequireTls"
        Effect    = "Deny"
        Principal = "*"
        Action    = "s3:*"
        Resource  = [each.value.arn, "${each.value.arn}/*"]
        Condition = { Bool = { "aws:SecureTransport" = "false" } }
      },
      ], [for arns in [lookup(local.pipeline_immutable_objects, each.key, [])] : {
        # PutObject and CompleteMultipartUpload must be create-only.
        # Multipart setup and part uploads cannot send this header.
        Sid       = "RequireCreateOnlyPipelineWrites"
        Effect    = "Deny"
        Principal = "*"
        Action    = "s3:PutObject"
        Resource  = arns
        Condition = {
          Null = { "s3:if-none-match" = "true" }
          Bool = { "s3:ObjectCreationOperation" = "true" }
        }
        } if length(arns) > 0], [for arns in [lookup(local.pipeline_immutable_objects, each.key, [])] : {
        Sid       = "ProtectApprovedPipelineObjects"
        Effect    = "Deny"
        Principal = "*"
        Action    = ["s3:DeleteObject", "s3:DeleteObjectVersion"]
        Resource  = arns
        } if length(arns) > 0], [for prefix in [local.neptune_loader_csv_prefix] : {
        # The loader resolves this prefix asynchronously. Freeze every key in it
        # after the approved Spark publication already exists.
        Sid       = "FreezeApprovedNeptuneCsv"
        Effect    = "Deny"
        Principal = "*"
        Action    = ["s3:PutObject", "s3:DeleteObject", "s3:DeleteObjectVersion", "s3:ReplicateObject", "s3:ReplicateDelete"]
        Resource  = "${each.value.arn}/${prefix}*"
    } if each.key == "graph" && prefix != null])
  })

  depends_on = [aws_s3_bucket_public_access_block.lake, aws_s3_bucket_versioning.lake]
}

resource "aws_s3_bucket_lifecycle_configuration" "lake" {
  for_each = aws_s3_bucket.lake
  bucket   = each.value.id

  rule {
    id     = "abort-incomplete-multipart"
    status = "Enabled"
    filter {}

    abort_incomplete_multipart_upload {
      days_after_initiation = 7
    }
  }

  # The committed fetcher appends .staging to each durable object name.
  # A full staging name is a safe prefix under that reserved suffix convention.
  # S3 Lifecycle has no suffix filter. Dynamic full-corpus inputs need a staging lane.
  dynamic "rule" {
    for_each = each.key == "raw" ? local.raw_staging_objects : toset([])
    iterator = staging

    content {
      id     = "expire-raw-staging-${substr(sha256(staging.value), 0, 20)}"
      status = "Enabled"

      filter {
        prefix = staging.value
      }

      expiration {
        days = 3
      }

      noncurrent_version_expiration {
        noncurrent_days = 1
      }
    }
  }

  dynamic "rule" {
    for_each = each.key == "curated" ? [1] : []

    content {
      id     = "expire-noncurrent-pipeline-work"
      status = "Enabled"

      filter {
        prefix = "${local.emr_pipeline_work_prefix}/"
      }

      # Hadoop promotion and retry delete staging keys in this versioned work lane.
      noncurrent_version_expiration {
        noncurrent_days = 1
      }
    }
  }

  dynamic "rule" {
    for_each = each.key == "log" && var.ephemeral ? [1] : []

    content {
      id     = "expire-course-logs"
      status = "Enabled"
      filter {}

      expiration {
        days = 30
      }

      noncurrent_version_expiration {
        noncurrent_days = 30
      }
    }
  }

  depends_on = [aws_s3_bucket_versioning.lake]
}

# This primary key matches AwsDynamoPort. The committed port uses point operations.
resource "aws_dynamodb_table" "data" {
  for_each = local.dynamodb_tables

  name                        = "${local.name_prefix}-${each.value}"
  billing_mode                = "PAY_PER_REQUEST"
  hash_key                    = "pk"
  range_key                   = "sk"
  deletion_protection_enabled = true

  attribute {
    name = "pk"
    type = "S"
  }

  attribute {
    name = "sk"
    type = "S"
  }

  # Bound the per-table request rate while avoiding idle provisioned throughput.
  on_demand_throughput {
    max_read_request_units  = 50
    max_write_request_units = 25
  }

  server_side_encryption {
    enabled = true
  }

  point_in_time_recovery {
    enabled = !var.ephemeral
  }

  dynamic "ttl" {
    for_each = each.key == "QuerySession" ? [1] : []

    content {
      attribute_name = "expiresAt"
      enabled        = true
    }
  }
}

# S3 Vectors resources use the pinned HashiCorp AWS provider's native API.
resource "aws_s3vectors_vector_bucket" "semantic" {
  vector_bucket_name = "${local.name_prefix}-${var.aws_account_id}-vectors"

  encryption_configuration {
    sse_type = "AES256"
  }
}

resource "aws_s3vectors_index" "semantic" {
  for_each = var.ephemeral ? local.vector_indexes : toset([])

  vector_bucket_name = aws_s3vectors_vector_bucket.semantic.vector_bucket_name
  index_name         = each.key
  data_type          = "float32"
  dimension          = var.vector_dimension
  distance_metric    = "cosine"

  metadata_configuration {
    # These provenance fields are returned, while query selectors remain filterable.
    non_filterable_metadata_keys = local.vector_non_filterable_fields
  }
}

# The protected address is distinct because lifecycle settings must be literal.
# Persistent dimension changes require an explicit parallel index migration.
resource "aws_s3vectors_index" "semantic_persistent" {
  for_each = var.ephemeral ? toset([]) : local.vector_indexes

  vector_bucket_name = aws_s3vectors_vector_bucket.semantic.vector_bucket_name
  index_name         = each.key
  data_type          = "float32"
  dimension          = var.vector_dimension
  distance_metric    = "cosine"

  metadata_configuration {
    non_filterable_metadata_keys = local.vector_non_filterable_fields
  }

  lifecycle {
    prevent_destroy = true
  }
}

resource "aws_neptune_subnet_group" "graph" {
  count = var.enable_neptune ? 1 : 0

  name       = "${local.name_prefix}-graph"
  subnet_ids = local.data_subnet_ids
}

resource "aws_neptune_cluster_parameter_group" "graph" {
  count = var.enable_neptune ? 1 : 0

  name   = "${local.name_prefix}-graph"
  family = "neptune1.4"

  # neptune_query_timeout is static, so Neptune accepts only pending-reboot; immediate fails
  # with InvalidParameterCombination. A new cluster's first instance starts with the value.
  # https://docs.aws.amazon.com/neptune/latest/userguide/parameters.html
  parameter {
    name         = "neptune_query_timeout"
    value        = "30000"
    apply_method = "pending-reboot"
  }
}

resource "aws_neptune_cluster" "graph" {
  count = var.enable_neptune && !var.course_retire_neptune ? 1 : 0

  cluster_identifier                   = "${local.name_prefix}-graph"
  engine                               = "neptune"
  engine_version                       = "1.4.7.1"
  neptune_subnet_group_name            = aws_neptune_subnet_group.graph[0].name
  neptune_cluster_parameter_group_name = aws_neptune_cluster_parameter_group.graph[0].name
  vpc_security_group_ids               = [aws_security_group.neptune.id]
  port                                 = 8182
  iam_database_authentication_enabled  = true
  iam_roles                            = [aws_iam_role.neptune_bulk_read[0].arn]
  storage_encrypted                    = true
  backup_retention_period              = var.ephemeral ? 1 : 7
  deletion_protection                  = local.neptune_deletion_protection
  copy_tags_to_snapshot                = true
  skip_final_snapshot                  = false
  final_snapshot_identifier            = local.neptune_final_snapshot

  # Neptune accepts a maximum of 2.5 to 128 NCU (CreateDBCluster rejects 2); 1 to 2.5 is the
  # cheapest accepted range.
  # https://docs.aws.amazon.com/neptune/latest/userguide/neptune-serverless-capacity-scaling.html
  serverless_v2_scaling_configuration {
    min_capacity = 1
    max_capacity = 2.5
  }

  depends_on = [aws_iam_role_policy.neptune_bulk_read]
}

resource "aws_neptune_cluster_instance" "graph" {
  count = var.enable_neptune && !var.course_retire_neptune ? 1 : 0

  identifier                = "${local.name_prefix}-graph-writer"
  cluster_identifier        = aws_neptune_cluster.graph[0].id
  instance_class            = "db.serverless"
  engine                    = aws_neptune_cluster.graph[0].engine
  neptune_subnet_group_name = aws_neptune_subnet_group.graph[0].name
  publicly_accessible       = false
}

output "artifact_bucket" {
  description = "Bucket for immutable job artifacts and reviewed revision receipts."
  value       = aws_s3_bucket.lake["artifact"].bucket
}

output "lake_buckets" {
  description = "S3 bucket names keyed by lake zone."
  value       = { for zone, bucket in aws_s3_bucket.lake : zone => bucket.bucket }
}

output "dynamodb_table_names" {
  description = "Physical table names indexed by the storage Table enum."
  value       = { for logical, table in aws_dynamodb_table.data : logical => table.name }
}

output "vector_bucket" {
  description = "S3 Vectors bucket name."
  value       = aws_s3vectors_vector_bucket.semantic.vector_bucket_name
}

output "vector_indexes" {
  description = "Native v1 index ARNs keyed by the committed index names."
  value       = { for name, index in local.semantic_indexes : name => index.index_arn }
}

output "neptune_endpoint" {
  description = "Private Neptune writer endpoint when the graph database is enabled."
  value       = local.neptune_endpoint
}

output "neptune_bulk_read_role_arn" {
  description = "Neptune loader role for graph objects when the database is enabled."
  value       = one(aws_iam_role.neptune_bulk_read[*].arn)
}
