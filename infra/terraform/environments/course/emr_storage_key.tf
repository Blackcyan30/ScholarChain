# G6 (P14-T2): the EMR EBS key. Leave bounded_pipeline.ebs_kms_key_arn unset and Terraform
# creates the key in the first plan that enables the pipeline (the Hadoop enable plan); a named
# existing key is used as is. The key encrypts only EMR instance volumes, which terminate with
# their cluster, so it holds no data the course keeps: it is neither the report-archive key nor
# the state backend key.
# Removal (P14-T2-R1): the human cleanup plan with --retire-emr-ebs-key sets
# course_retire_emr_ebs_key, which deletes the key (AWS schedules it after the 7-day window),
# its alias, the EMR security configuration and the two role policies that grant the key. The
# cleanup allowlist names exactly these; the archive key and the backend stay protected.
# Cost: $1.00 per key-month prorated hourly (about $0.033 per day) plus requests inside the
# free tier.
variable "course_retire_emr_ebs_key" {
  description = "Human cleanup only: delete the Terraform-owned EMR EBS key, its alias, the EMR security configuration and its key grants."
  type        = bool
  default     = false
  nullable    = false

  validation {
    condition = !var.course_retire_emr_ebs_key || (
      var.course_cleanup_enabled && !var.pipeline_accepts_new_runs &&
      try(var.bounded_pipeline.ebs_kms_key_arn == null, false)
    )
    error_message = "Retire the EMR EBS key only in the human cleanup plan (course_cleanup_enabled, no new runs) and only when Terraform owns it."
  }
}

locals {
  pipeline_owns_ebs_key = local.pipeline_on && try(var.bounded_pipeline.ebs_kms_key_arn == null, false)
  # While retired, nothing that names the key exists (security configuration, role grants, Spot grant).
  pipeline_ebs_key_live = local.pipeline_on && !var.course_retire_emr_ebs_key
  pipeline_ebs_key_arn = !local.pipeline_ebs_key_live ? null : (
    local.pipeline_owns_ebs_key ? aws_kms_key.emr_ebs[0].arn : var.bounded_pipeline.ebs_kms_key_arn
  )
}

resource "aws_kms_key" "emr_ebs" {
  count = local.pipeline_owns_ebs_key && local.pipeline_ebs_key_live ? 1 : 0

  description              = "${local.name_prefix} EMR local disk (EBS) encryption"
  key_usage                = "ENCRYPT_DECRYPT"
  customer_master_key_spec = "SYMMETRIC_DEFAULT"
  multi_region             = false
  enable_key_rotation      = true
  deletion_window_in_days  = 7

  # The account root statement delegates use to IAM, where the two EMR role policies and the
  # Spot grant name this key; no other principal appears here.
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Sid       = "AccountIamControl"
      Effect    = "Allow"
      Principal = { AWS = "arn:aws:iam::${var.aws_account_id}:root" }
      Action    = "kms:*"
      Resource  = "*"
    }]
  })
}

resource "aws_kms_alias" "emr_ebs" {
  count = length(aws_kms_key.emr_ebs)

  name          = "alias/${local.name_prefix}-emr-ebs"
  target_key_id = aws_kms_key.emr_ebs[0].key_id
}
