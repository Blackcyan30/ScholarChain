# G10 (P14-T4): the foundation owns the evidence archive key the window watcher signs as
# APPROVED-WINDOW-ARCHIVE-KMS-ARN. It exists from the first (inert) plan, survives every cleanup
# retirement, rotates, and only the operator role may use it, only through S3 on the archive prefix.
mock_provider "aws" {
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::111122223333:role/course-fixture" }
  }

  mock_resource "aws_iam_policy" {
    defaults = { arn = "arn:aws:iam::111122223333:policy/course-fixture" }
  }

  mock_resource "aws_cloudwatch_log_group" {
    defaults = { arn = "arn:aws:logs:us-east-2:111122223333:log-group:course-fixture" }
  }

  mock_resource "aws_kms_key" {
    defaults = {
      arn    = "arn:aws:kms:us-east-2:111122223333:key/33333333-3333-3333-3333-333333333333"
      key_id = "33333333-3333-3333-3333-333333333333"
    }
  }
}

variables {
  aws_account_id                     = "111122223333"
  owner                              = "offline-fixture"
  expiration_date                    = "2027-01-01"
  evidence_archive_operator_role_arn = "arn:aws:iam::111122223333:role/managed/OperatorFixture"
}

run "the_inert_foundation_plans_one_rotating_regional_archive_key_with_a_course_alias" {
  command = plan

  assert {
    condition = (
      aws_kms_key.evidence_archive.enable_key_rotation &&
      aws_kms_key.evidence_archive.rotation_period_in_days == 365 &&
      aws_kms_key.evidence_archive.deletion_window_in_days == 30 &&
      aws_kms_key.evidence_archive.key_usage == "ENCRYPT_DECRYPT" &&
      aws_kms_key.evidence_archive.customer_master_key_spec == "SYMMETRIC_DEFAULT" &&
      !aws_kms_key.evidence_archive.multi_region &&
      aws_kms_key.evidence_archive.is_enabled &&
      !aws_kms_key.evidence_archive.bypass_policy_lockout_safety_check
    )
    error_message = "Plan one enabled, rotating, single-Region symmetric key with the longest recovery window."
  }

  assert {
    condition     = aws_kms_alias.evidence_archive.name == "alias/scholarchain-course-evidence-archive"
    error_message = "Name the archive key with one course alias."
  }

  assert {
    condition     = length(aws_kms_key.emr_ebs) == 0
    error_message = "The inert foundation still plans no EMR EBS key."
  }
}

run "the_key_policy_lets_only_the_operator_role_use_the_key_through_s3_on_the_archive_prefix" {
  command = plan

  assert {
    condition = (
      [for statement in jsondecode(aws_kms_key.evidence_archive.policy).Statement : statement.Sid] ==
      ["AccountKeyAdministration", "ArchiveOperatorUseThroughS3"]
    )
    error_message = "The key policy has exactly the administration and the operator use statements."
  }

  # Administration stays with the account (no lockout) but grants no use, no grant, and no
  # disable or deletion: retiring this key needs a reviewed policy change first.
  assert {
    condition = alltrue([
      for statement in jsondecode(aws_kms_key.evidence_archive.policy).Statement :
      statement.Effect == "Allow" && statement.Principal.AWS == "arn:aws:iam::111122223333:root" &&
      statement.Resource == "*"
      ]) && length(setintersection(
      toset(jsondecode(aws_kms_key.evidence_archive.policy).Statement[0].Action),
      toset([
        "kms:*", "kms:Encrypt", "kms:Decrypt", "kms:ReEncryptFrom", "kms:ReEncryptTo", "kms:GenerateDataKey",
        "kms:GenerateDataKeyWithoutPlaintext", "kms:CreateGrant", "kms:DisableKey", "kms:ScheduleKeyDeletion",
      ]),
      )) == 0 && alltrue([
      for action in jsondecode(aws_kms_key.evidence_archive.policy).Statement[0].Action : !strcontains(action, "*")
    ])
    error_message = "Account administration names exact actions and excludes use, grants, disable and deletion."
  }

  assert {
    condition = (
      contains(jsondecode(aws_kms_key.evidence_archive.policy).Statement[0].Action, "kms:PutKeyPolicy") &&
      contains(jsondecode(aws_kms_key.evidence_archive.policy).Statement[0].Action, "kms:DescribeKey") &&
      contains(jsondecode(aws_kms_key.evidence_archive.policy).Statement[0].Action, "kms:EnableKeyRotation") &&
      contains(jsondecode(aws_kms_key.evidence_archive.policy).Statement[0].Action, "kms:CreateAlias")
    )
    error_message = "Terraform can still manage the key, its rotation and its alias (lockout safety check)."
  }

  assert {
    condition = (
      toset(jsondecode(aws_kms_key.evidence_archive.policy).Statement[1].Action) ==
      toset(["kms:GenerateDataKey", "kms:Decrypt"]) &&
      jsondecode(aws_kms_key.evidence_archive.policy).Statement[1].Condition == {
        ArnEquals = { "aws:PrincipalArn" = "arn:aws:iam::111122223333:role/managed/OperatorFixture" }
        StringEquals = {
          "kms:ViaService"    = "s3.us-east-2.amazonaws.com"
          "kms:CallerAccount" = "111122223333"
        }
        ArnLike = {
          "kms:EncryptionContext:aws:s3:arn" = "arn:aws:s3:::scholarchain-course-111122223333-us-east-2-report/windows/*"
        }
      }
    )
    error_message = "Only the operator role may use the key, only through S3, only on the report bucket windows/ prefix."
  }
}

run "an_applied_foundation_exposes_the_archive_key_arn" {
  command = apply

  assert {
    condition = (
      output.evidence_archive_key_arn == aws_kms_key.evidence_archive.arn &&
      can(regex("^arn:aws:kms:us-east-2:111122223333:key/[0-9a-f-]{36}$", output.evidence_archive_key_arn))
    )
    error_message = "Output the archive key ARN that S7 signs as APPROVED-WINDOW-ARCHIVE-KMS-ARN."
  }

  assert {
    condition     = aws_kms_alias.evidence_archive.target_key_id == aws_kms_key.evidence_archive.key_id
    error_message = "The alias targets the archive key."
  }
}

# A live window stack: NAT, Neptune, the Spark pipeline (with the EMR EBS key) and dashboards.
# New runs stay off here only because a launchable window needs a launch_by within 8 hours of
# plan time; the key does not depend on it.
run "a_live_window_stack_adds_the_emr_key_beside_the_same_archive_key" {
  command = apply

  variables {
    enable_private_egress                 = true
    enable_neptune                        = true
    enable_course_dashboards              = true
    course_window_retirement_enabled      = true
    course_window_neptune_deletion_waiver = true
    pipeline_accepts_new_runs             = false
    course_window_admission = {
      run_id    = "window-fixture"
      launch_by = "2027-01-01T00:00:00Z"
    }
    bounded_pipeline = {
      mode           = "spark-j09"
      revision       = "cccccccccccccccccccccccccccccccccccccccc"
      snapshot_label = "sample"
      spark = {
        jar                      = "sparkAnalytics-0.1.0-SNAPSHOT.jar"
        jar_checksum_sha256      = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee="
        hadoop_run_id            = "hadoop-before"
        hadoop_j09_run_id        = "run:ffffffffffffffffffffffffffffffff"
        publication_index_sha256 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        j09_manifest_sha256      = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        input_inventory_sha256   = "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
        start_year               = 1989
        end_year                 = 2026
      }
    }
  }

  assert {
    condition = (
      length(aws_kms_key.emr_ebs) == 1 && length(aws_neptune_cluster.graph) == 1 &&
      output.evidence_archive_key_arn == run.an_applied_foundation_exposes_the_archive_key_arn.evidence_archive_key_arn
    )
    error_message = "Enabling the window adds the EMR EBS key beside the same archive key."
  }
}

# In both retirement plans a replacement would make the ARN unknown at plan time, and a
# deletion would remove the resource and its output.
run "the_window_retirement_keeps_the_same_archive_key" {
  command = plan

  variables {
    enable_private_egress                 = true
    enable_neptune                        = true
    enable_course_dashboards              = true
    course_window_retirement_enabled      = true
    course_window_neptune_deletion_waiver = true
    pipeline_accepts_new_runs             = false
    course_window_admission = {
      run_id    = "window-fixture"
      launch_by = "2027-01-01T00:00:00Z"
    }
    course_retire_nat     = true
    course_retire_neptune = true
    bounded_pipeline = {
      mode           = "spark-j09"
      revision       = "cccccccccccccccccccccccccccccccccccccccc"
      snapshot_label = "sample"
      spark = {
        jar                      = "sparkAnalytics-0.1.0-SNAPSHOT.jar"
        jar_checksum_sha256      = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee="
        hadoop_run_id            = "hadoop-before"
        hadoop_j09_run_id        = "run:ffffffffffffffffffffffffffffffff"
        publication_index_sha256 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        j09_manifest_sha256      = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        input_inventory_sha256   = "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
        start_year               = 1989
        end_year                 = 2026
      }
    }
  }

  assert {
    condition = (
      length(aws_neptune_cluster.graph) == 0 && length(aws_nat_gateway.private_egress) == 0 &&
      output.evidence_archive_key_arn == run.an_applied_foundation_exposes_the_archive_key_arn.evidence_archive_key_arn &&
      aws_kms_alias.evidence_archive.name == "alias/scholarchain-course-evidence-archive"
    )
    error_message = "The window retirement keeps the archive key and its alias."
  }
}

run "the_human_cleanup_with_every_retirement_keeps_the_same_archive_key" {
  command = plan

  variables {
    enable_private_egress          = true
    enable_neptune                 = true
    enable_course_dashboards       = true
    course_cleanup_enabled         = true
    pipeline_accepts_new_runs      = false
    course_retire_nat              = true
    course_unlock_neptune_deletion = true
    course_retire_neptune          = true
    delete_course_dashboards       = true
    course_retire_emr_ebs_key      = true
    bounded_pipeline = {
      mode           = "spark-j09"
      revision       = "cccccccccccccccccccccccccccccccccccccccc"
      snapshot_label = "sample"
      spark = {
        jar                      = "sparkAnalytics-0.1.0-SNAPSHOT.jar"
        jar_checksum_sha256      = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee="
        hadoop_run_id            = "hadoop-before"
        hadoop_j09_run_id        = "run:ffffffffffffffffffffffffffffffff"
        publication_index_sha256 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        j09_manifest_sha256      = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        input_inventory_sha256   = "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
        start_year               = 1989
        end_year                 = 2026
      }
    }
  }

  assert {
    condition = (
      length(aws_kms_key.emr_ebs) == 0 && length(aws_neptune_cluster.graph) == 0 &&
      length(aws_nat_gateway.private_egress) == 0 &&
      output.evidence_archive_key_arn == run.an_applied_foundation_exposes_the_archive_key_arn.evidence_archive_key_arn &&
      aws_kms_alias.evidence_archive.name == "alias/scholarchain-course-evidence-archive"
    )
    error_message = "Only the EMR EBS key retires; the human cleanup keeps the archive key and its alias."
  }
}

run "an_operator_outside_this_account_is_refused" {
  command = plan

  variables {
    evidence_archive_operator_role_arn = "arn:aws:iam::444455556666:role/managed/OperatorFixture"
  }

  expect_failures = [var.evidence_archive_operator_role_arn]
}

run "an_assumed_role_session_or_user_is_refused" {
  command = plan

  variables {
    evidence_archive_operator_role_arn = "arn:aws:sts::111122223333:assumed-role/OperatorFixture/session"
  }

  expect_failures = [var.evidence_archive_operator_role_arn]
}
