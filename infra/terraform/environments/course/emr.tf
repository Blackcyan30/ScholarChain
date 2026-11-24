variable "bounded_pipeline" {
  description = "Approved EMR execution inputs. Null disables cluster creation."
  type = object({
    revision        = string
    source_key      = string
    source_etag     = string
    snapshot_label  = string
    hadoop_jar      = string
    ebs_kms_key_arn = string
    bootstrap       = optional(string)
    spark = optional(object({
      jar        = string
      main_class = string
      arguments  = list(string)
    }))
  })
  default = null

  validation {
    condition = var.bounded_pipeline == null ? true : (
      can(regex("^[a-f0-9]{40}$", var.bounded_pipeline.revision)) &&
      can(regex("^bounded/dblp/[A-Za-z0-9_-]+/[A-Za-z0-9_-]+[.]xml$", var.bounded_pipeline.source_key)) &&
      can(regex("^[a-f0-9]{32}(-[1-9][0-9]*)?$", var.bounded_pipeline.source_etag)) &&
      can(regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$", var.bounded_pipeline.snapshot_label)) &&
      can(regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}[.]jar$", var.bounded_pipeline.hadoop_jar)) &&
      can(regex("^arn:aws:kms:${var.region}:${var.aws_account_id}:key/[a-f0-9-]{36}$", var.bounded_pipeline.ebs_kms_key_arn)) &&
      (var.bounded_pipeline.bootstrap == null || can(regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}[.]sh$", var.bounded_pipeline.bootstrap)))
    )
    error_message = "Pin the approved small DBLP XML object, ETag, released JAR, revision and regional EBS key."
  }

  validation {
    condition = try(var.bounded_pipeline.spark, null) == null ? true : (
      can(regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}[.]jar$", var.bounded_pipeline.spark.jar)) &&
      can(regex("^scholarchain[.]spark[.][A-Za-z0-9_.]+$", var.bounded_pipeline.spark.main_class)) &&
      length(var.bounded_pipeline.spark.arguments) <= 24 && alltrue([
        for argument in var.bounded_pipeline.spark.arguments : length(argument) <= 512 && can(regex("^[[:print:]]+$", argument))
      ])
    )
    error_message = "The optional Spark entry point must be an approved ScholarChain job with bounded arguments."
  }
}

locals {
  pipeline_on        = var.bounded_pipeline != null
  pipeline_name      = "${local.name_prefix}-bounded-pipeline"
  pipeline_arn       = "arn:aws:states:${var.region}:${var.aws_account_id}:stateMachine:${local.pipeline_name}"
  pipeline_log_uri   = "s3://${aws_s3_bucket.lake["log"].bucket}/emr/"
  pipeline_work_uri  = "s3://${aws_s3_bucket.lake["curated"].bucket}/${local.emr_pipeline_work_prefix}/"
  pipeline_artifacts = local.pipeline_on ? "releases/${var.bounded_pipeline.revision}" : null
  pipeline_hadoop    = local.pipeline_on ? "${local.pipeline_artifacts}/jobs/${var.bounded_pipeline.hadoop_jar}" : null
  pipeline_spark     = try(var.bounded_pipeline.spark, null)
  pipeline_bootstrap = try(var.bounded_pipeline.bootstrap, null)
  pipeline_bootstrap_key = local.pipeline_bootstrap == null ? null : (
    "${local.pipeline_artifacts}/bootstrap/${local.pipeline_bootstrap}"
  )
  pipeline_labels = merge(local.tags, { ScholarChainWorkflow = local.pipeline_name })
  cluster_scope   = "arn:aws:elasticmapreduce:${var.region}:${var.aws_account_id}:cluster/*"
}

resource "aws_iam_role" "emr_service" {
  count = local.pipeline_on ? 1 : 0

  name = "${local.name_prefix}-emr-service"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "sts:AssumeRole"
      Principal = { Service = "elasticmapreduce.amazonaws.com" }
      Condition = {
        StringEquals = { "aws:SourceAccount" = var.aws_account_id }
        ArnLike      = { "aws:SourceArn" = local.cluster_scope }
      }
    }]
  })
}

resource "aws_iam_role_policy_attachment" "emr_service" {
  count = length(aws_iam_role.emr_service)

  role       = aws_iam_role.emr_service[0].name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonEMRServicePolicy_v2"
}

resource "aws_iam_role" "emr_ec2" {
  count = local.pipeline_on ? 1 : 0

  name = "${local.name_prefix}-emr-ec2"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "sts:AssumeRole"
      Principal = { Service = "ec2.amazonaws.com" }
    }]
  })
}

resource "aws_iam_instance_profile" "emr_ec2" {
  count = length(aws_iam_role.emr_ec2)

  name = aws_iam_role.emr_ec2[0].name
  role = aws_iam_role.emr_ec2[0].name
}

resource "aws_iam_role_policy_attachment" "emr_ec2" {
  count = length(aws_iam_role.emr_ec2)

  role       = aws_iam_role.emr_ec2[0].name
  policy_arn = aws_iam_policy.data_emr.arn
}

resource "aws_iam_role_policy" "emr_bootstrap" {
  count = local.pipeline_bootstrap_key == null ? 0 : 1

  name = "read-exact-release-bootstrap"
  role = aws_iam_role.emr_ec2[0].name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = "s3:GetObject"
      Resource = "${aws_s3_bucket.lake["artifact"].arn}/${local.pipeline_bootstrap_key}"
    }]
  })
}

resource "aws_iam_role_policy" "emr_ec2_pass" {
  count = length(aws_iam_role.emr_service)

  name = "pass-only-course-instance-role"
  role = aws_iam_role.emr_service[0].name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "iam:PassRole"
      Resource  = aws_iam_role.emr_ec2[0].arn
      Condition = { StringEquals = { "iam:PassedToService" = "ec2.amazonaws.com" } }
    }]
  })
}

resource "aws_iam_role_policy" "emr_storage_key" {
  for_each = local.pipeline_on ? {
    service = aws_iam_role.emr_service[0].name
    ec2     = aws_iam_role.emr_ec2[0].name
  } : {}

  name = "use-approved-ebs-key"
  role = each.value

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = ["kms:DescribeKey", "kms:Decrypt", "kms:GenerateDataKeyWithoutPlaintext", "kms:ReEncrypt*"]
        Resource = var.bounded_pipeline.ebs_kms_key_arn
      },
      {
        Effect    = "Allow"
        Action    = "kms:CreateGrant"
        Resource  = var.bounded_pipeline.ebs_kms_key_arn
        Condition = { Bool = { "kms:GrantIsForAWSResource" = "true" } }
      },
    ]
  })
}

resource "aws_emr_security_configuration" "bounded" {
  count = local.pipeline_on ? 1 : 0

  name = "${local.name_prefix}-bounded-v1"
  configuration = jsonencode({
    EncryptionConfiguration = {
      EnableAtRestEncryption    = true
      EnableInTransitEncryption = true
      InTransitEncryptionConfiguration = {
        TLSCertificateConfiguration = {
          CertificateProviderType = "EMR"
          SecretTags              = [for tag, value in local.pipeline_labels : { Key = tag, Value = value }]
        }
      }
      AtRestEncryptionConfiguration = {
        S3EncryptionConfiguration = { EncryptionMode = "SSE-S3" }
        LocalDiskEncryptionConfiguration = {
          EnableEbsEncryption       = true
          EncryptionKeyProviderType = "AwsKms"
          AwsKmsKey                 = var.bounded_pipeline.ebs_kms_key_arn
        }
      }
    }
    InstanceMetadataServiceConfiguration = { MinimumInstanceMetadataServiceVersion = 2 }
  })
}
