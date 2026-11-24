variable "bounded_pipeline" {
  description = "Approved EMR execution inputs. Null disables cluster creation."
  type = object({
    mode            = optional(string, "legacy")
    revision        = string
    source_key      = optional(string)
    source_etag     = optional(string)
    snapshot_label  = string
    hadoop_jar      = optional(string)
    ebs_kms_key_arn = string
    bootstrap       = optional(string)
    hadoop_graph = optional(object({
      source_sha256             = string
      jar_checksum_sha256       = string
      publisher_checksum_sha256 = string
      ops_checksum_sha256       = string
    }))
    spark = optional(object({
      jar                      = string
      jar_checksum_sha256      = string
      hadoop_run_id            = string
      hadoop_j09_run_id        = string
      publication_index_sha256 = string
      j09_manifest_sha256      = string
      input_inventory_sha256   = string
      start_year               = number
      end_year                 = number
    }))
  })
  default = null

  validation {
    condition = var.bounded_pipeline == null ? true : (
      can(regex("^[a-f0-9]{40}$", var.bounded_pipeline.revision)) &&
      can(regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$", var.bounded_pipeline.snapshot_label)) &&
      can(regex("^arn:aws:kms:${var.region}:${var.aws_account_id}:key/[a-f0-9-]{36}$", var.bounded_pipeline.ebs_kms_key_arn)) &&
      (var.bounded_pipeline.bootstrap == null || can(regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}[.]sh$", var.bounded_pipeline.bootstrap)))
    )
    error_message = "Pin the approved revision, snapshot label and regional EBS key."
  }

  validation {
    condition = var.bounded_pipeline == null ? true : (
      var.bounded_pipeline.mode == "spark-j09" ? try(
        var.bounded_pipeline.source_key == null && var.bounded_pipeline.source_etag == null &&
        var.bounded_pipeline.hadoop_jar == null && var.bounded_pipeline.hadoop_graph == null &&
        var.bounded_pipeline.bootstrap == null &&
        can(regex("^sparkAnalytics-[A-Za-z0-9._-]{1,68}[.]jar$", var.bounded_pipeline.spark.jar)) &&
        can(regex("^[A-Za-z0-9+/]{43}=$", var.bounded_pipeline.spark.jar_checksum_sha256)) &&
        can(regex("^[a-z0-9][a-z0-9-]{0,47}$", var.bounded_pipeline.spark.hadoop_run_id)) &&
        can(regex("^run:[a-f0-9]{32}$", var.bounded_pipeline.spark.hadoop_j09_run_id)) &&
        alltrue([
          for digest in [
            var.bounded_pipeline.spark.publication_index_sha256,
            var.bounded_pipeline.spark.j09_manifest_sha256,
            var.bounded_pipeline.spark.input_inventory_sha256,
          ] : can(regex("^[a-f0-9]{64}$", digest))
        ]) &&
        var.bounded_pipeline.spark.start_year == floor(var.bounded_pipeline.spark.start_year) &&
        var.bounded_pipeline.spark.end_year == floor(var.bounded_pipeline.spark.end_year) &&
        var.bounded_pipeline.spark.start_year >= 1000 &&
        var.bounded_pipeline.spark.end_year <= 3000 &&
        var.bounded_pipeline.spark.start_year <= var.bounded_pipeline.spark.end_year,
        false
        ) : (
        var.bounded_pipeline.spark == null &&
        can(regex("^bounded/dblp/[A-Za-z0-9_-]+/[A-Za-z0-9_-]+[.]xml$", var.bounded_pipeline.source_key)) &&
        can(regex("^[a-f0-9]{32}(-[1-9][0-9]*)?$", var.bounded_pipeline.source_etag)) &&
        can(regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}[.]jar$", var.bounded_pipeline.hadoop_jar))
      )
    )
    error_message = "Use a pinned Spark assembly and sealed Hadoop J09 closure in spark-j09 mode, or configure only approved Hadoop inputs."
  }

  validation {
    condition = var.bounded_pipeline == null ? true : (
      contains(["legacy", "spark-j09"], var.bounded_pipeline.mode) ? var.bounded_pipeline.hadoop_graph == null :
      var.bounded_pipeline.mode == "hadoop-j09" && try(
        var.bounded_pipeline.spark == null && var.bounded_pipeline.bootstrap == null &&
        var.bounded_pipeline.hadoop_graph.source_sha256 == local.pipeline_sample_sha256 &&
        filesha256(local.pipeline_sample_path) == local.pipeline_sample_sha256 &&
        can(regex("^[A-Za-z0-9+/]{43}=$", var.bounded_pipeline.hadoop_graph.jar_checksum_sha256)) &&
        var.bounded_pipeline.hadoop_graph.publisher_checksum_sha256 == filebase64sha256("${local.pipeline_script_dir}/bounded_hadoop_publication.py") &&
        var.bounded_pipeline.hadoop_graph.ops_checksum_sha256 == filebase64sha256("${local.pipeline_script_dir}/phase12_ops.py"),
        false
      )
    )
    error_message = "Use legacy or spark-j09 mode, or pin the tracked sample, JAR and both checked-in Python files in hadoop-j09 mode."
  }
}

locals {
  pipeline_on            = var.bounded_pipeline != null
  pipeline_name          = "${local.name_prefix}-bounded-pipeline"
  pipeline_arn           = "arn:aws:states:${var.region}:${var.aws_account_id}:stateMachine:${local.pipeline_name}"
  pipeline_log_uri       = "s3://${aws_s3_bucket.lake["log"].bucket}/emr/"
  pipeline_work_uri      = "s3://${aws_s3_bucket.lake["curated"].bucket}/${local.emr_pipeline_work_prefix}/"
  pipeline_artifacts     = local.pipeline_on ? "releases/${var.bounded_pipeline.revision}" : null
  pipeline_hadoop        = local.pipeline_on && !local.pipeline_spark_stage ? "${local.pipeline_artifacts}/jobs/${var.bounded_pipeline.hadoop_jar}" : null
  pipeline_spark_stage   = try(var.bounded_pipeline.mode == "spark-j09", false)
  pipeline_release_label = local.pipeline_spark_stage ? "emr-spark-8.2.0" : "emr-7.14.0"
  pipeline_spark         = local.pipeline_spark_stage ? var.bounded_pipeline.spark : null
  pipeline_spark_jar     = local.pipeline_spark_stage ? "${local.pipeline_artifacts}/jobs/${local.pipeline_spark.jar}" : null
  pipeline_spark_input   = local.pipeline_spark_stage ? "${local.emr_pipeline_work_prefix}/${local.pipeline_spark.hadoop_run_id}/hadoop/" : null
  pipeline_four_stage    = try(var.bounded_pipeline.mode == "hadoop-j09", false)
  pipeline_script_dir    = "${path.module}/../../../../scripts/lib"
  pipeline_sample_path   = "${local.pipeline_script_dir}/../../datasets/samples/dblp/dblp-sample.xml"
  pipeline_sample_sha256 = "60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f"
  pipeline_hadoop_script_keys = local.pipeline_four_stage ? [
    "${local.pipeline_artifacts}/jobs/bounded_hadoop_publication.py",
    "${local.pipeline_artifacts}/jobs/phase12_ops.py",
  ] : []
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
