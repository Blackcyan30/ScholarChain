# G10 (P14-T4): the evidence archive key. The window watcher writes the grading archive under
# report/windows/ with SSE-KMS and reads the key back as Enabled, so the ARN it signs as
# APPROVED-WINDOW-ARCHIVE-KMS-ARN must be a customer key that exists before the window. The
# foundation creates it unconditionally (no count), so it exists after the first apply (S1).
# Protection, like the archive bucket and the state backend: no variable removes it, the cleanup
# plan refuses any aws_kms_ change outside the EMR EBS key, prevent_destroy refuses a deletion or
# replacement, the key policy grants no DisableKey or ScheduleKeyDeletion, and a scheduled
# deletion would still wait the longest window (30 days). Retiring it after grading needs a
# reviewed change to this file first.
# Users: no Terraform role reads or writes report/windows/; the operator role does (the window
# watcher, the capture and the human cleanup run under it), so the key policy names that role
# alone, only through S3 in this Region, only for objects under the archive prefix.
# Cost: $1.00 per key-month prorated hourly (about $0.033 per day); the first rotation is a year
# out; requests stay inside the 20,000 per month free tier.
variable "evidence_archive_operator_role_arn" {
  description = "IAM role ARN (with its path) of the operator profile that writes and reads the evidence archive."
  type        = string
  nullable    = false

  validation {
    condition = can(regex(
      "^arn:aws:iam::${var.aws_account_id}:role/[A-Za-z0-9_+=,.@/-]+$", var.evidence_archive_operator_role_arn,
    ))
    error_message = "Provide the operator's IAM role ARN in this account (iam get-role Arn, not the assumed-role session ARN)."
  }
}

locals {
  evidence_archive_prefix = "windows"
}

resource "aws_kms_key" "evidence_archive" {
  description                        = "${local.name_prefix} evidence archive (report/${local.evidence_archive_prefix}) encryption"
  key_usage                          = "ENCRYPT_DECRYPT"
  customer_master_key_spec           = "SYMMETRIC_DEFAULT"
  multi_region                       = false
  is_enabled                         = true
  enable_key_rotation                = true
  rotation_period_in_days            = 365
  deletion_window_in_days            = 30
  bypass_policy_lockout_safety_check = false

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        # The account keeps administration through IAM, so Terraform can read, tag, rotate,
        # alias and re-apply the policy, and the key cannot be locked out. It grants no use,
        # no grant creation, and no disable or deletion.
        Sid       = "AccountKeyAdministration"
        Effect    = "Allow"
        Principal = { AWS = "arn:aws:iam::${var.aws_account_id}:root" }
        Action = [
          "kms:DescribeKey", "kms:GetKeyPolicy", "kms:GetKeyRotationStatus", "kms:ListKeyRotations",
          "kms:ListResourceTags", "kms:ListGrants", "kms:PutKeyPolicy", "kms:EnableKeyRotation",
          "kms:UpdateKeyDescription", "kms:TagResource", "kms:UntagResource", "kms:CreateAlias",
          "kms:UpdateAlias", "kms:DeleteAlias", "kms:RevokeGrant", "kms:CancelKeyDeletion",
        ]
        Resource = "*"
      },
      {
        # S3 calls KMS as the caller with the object ARN as encryption context (no bucket key).
        Sid       = "ArchiveOperatorUseThroughS3"
        Effect    = "Allow"
        Principal = { AWS = "arn:aws:iam::${var.aws_account_id}:root" }
        Action    = ["kms:GenerateDataKey", "kms:Decrypt"]
        Resource  = "*"
        Condition = {
          ArnEquals = { "aws:PrincipalArn" = var.evidence_archive_operator_role_arn }
          StringEquals = {
            "kms:ViaService"    = "s3.${var.region}.amazonaws.com"
            "kms:CallerAccount" = var.aws_account_id
          }
          ArnLike = {
            "kms:EncryptionContext:aws:s3:arn" = "arn:aws:s3:::${aws_s3_bucket.lake["report"].bucket}/${local.evidence_archive_prefix}/*"
          }
        }
      },
    ]
  })

  lifecycle {
    prevent_destroy = true
  }
}

resource "aws_kms_alias" "evidence_archive" {
  name          = "alias/${local.name_prefix}-evidence-archive"
  target_key_id = aws_kms_key.evidence_archive.key_id
}

output "evidence_archive_key_arn" {
  description = "Customer key ARN of the evidence archive; sign it as APPROVED-WINDOW-ARCHIVE-KMS-ARN."
  value       = aws_kms_key.evidence_archive.arn
}
