# G6 (P14-T2): Terraform owns the EMR EBS key, so the human need not name an existing key.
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
      arn    = "arn:aws:kms:us-east-2:111122223333:key/22222222-2222-2222-2222-222222222222"
      key_id = "22222222-2222-2222-2222-222222222222"
    }
  }
}

variables {
  aws_account_id                     = "111122223333"
  evidence_archive_operator_role_arn = "arn:aws:iam::111122223333:role/managed/OperatorFixture"
  owner                              = "offline-fixture"
  expiration_date                    = "2027-01-01"
  enable_private_egress              = true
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

run "an_unnamed_key_is_created_once_with_the_shortest_deletion_window_and_used_everywhere" {
  command = apply

  assert {
    condition = (
      length(aws_kms_key.emr_ebs) == 1 &&
      aws_kms_key.emr_ebs[0].deletion_window_in_days == 7 &&
      aws_kms_key.emr_ebs[0].enable_key_rotation &&
      aws_kms_key.emr_ebs[0].key_usage == "ENCRYPT_DECRYPT" &&
      aws_kms_key.emr_ebs[0].customer_master_key_spec == "SYMMETRIC_DEFAULT" &&
      !aws_kms_key.emr_ebs[0].multi_region
    )
    error_message = "Create one regional symmetric EBS key with rotation and a 7-day deletion window."
  }

  assert {
    condition = (
      jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.AtRestEncryptionConfiguration.LocalDiskEncryptionConfiguration.AwsKmsKey == aws_kms_key.emr_ebs[0].arn &&
      alltrue([
        for policy in values(aws_iam_role_policy.emr_storage_key) :
        alltrue([for statement in jsondecode(policy.policy).Statement : statement.Resource == aws_kms_key.emr_ebs[0].arn])
      ]) &&
      length(aws_iam_role_policy.emr_storage_key) == 2
    )
    error_message = "The security configuration and both EMR role grants use the Terraform-owned key."
  }

  assert {
    condition = (
      aws_kms_alias.emr_ebs[0].name == "alias/scholarchain-course-emr-ebs" &&
      aws_kms_alias.emr_ebs[0].target_key_id == aws_kms_key.emr_ebs[0].key_id
    )
    error_message = "Name the Terraform-owned key with one course alias."
  }

  # The key policy keeps the account in control (no lockout) and names no other principal.
  assert {
    condition = (
      length(jsondecode(aws_kms_key.emr_ebs[0].policy).Statement) == 1 &&
      jsondecode(aws_kms_key.emr_ebs[0].policy).Statement[0].Principal.AWS == "arn:aws:iam::111122223333:root" &&
      jsondecode(aws_kms_key.emr_ebs[0].policy).Statement[0].Action == "kms:*"
    )
    error_message = "The key policy delegates to this account's IAM and nothing else."
  }
}

run "a_named_existing_key_still_creates_no_key" {
  command = plan

  variables {
    bounded_pipeline = {
      mode            = "spark-j09"
      revision        = "cccccccccccccccccccccccccccccccccccccccc"
      snapshot_label  = "sample"
      ebs_kms_key_arn = "arn:aws:kms:us-east-2:111122223333:key/11111111-1111-1111-1111-111111111111"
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
    condition     = length(aws_kms_key.emr_ebs) == 0 && length(aws_kms_alias.emr_ebs) == 0
    error_message = "A named key is used as is."
  }
}

run "no_pipeline_creates_no_key" {
  command = plan

  variables {
    bounded_pipeline = null
  }

  assert {
    condition     = length(aws_kms_key.emr_ebs) == 0
    error_message = "The inert foundation creates no key (and no key charge)."
  }
}

# P14-T2-R1 finding 2: the human cleanup retires the key with its alias, security configuration
# and the two role grants; the workflow definition keeps naming the configuration, unchanged.
run "a_live_key_before_cleanup" {
  command = apply
}

run "cleanup_retirement_removes_the_key_set_and_leaves_the_workflow_definition_unchanged" {
  command = plan

  variables {
    course_cleanup_enabled    = true
    pipeline_accepts_new_runs = false
    course_retire_emr_ebs_key = true
  }

  assert {
    condition = (
      length(aws_kms_key.emr_ebs) == 0 && length(aws_kms_alias.emr_ebs) == 0 &&
      length(aws_emr_security_configuration.bounded) == 0 && length(aws_iam_role_policy.emr_storage_key) == 0 &&
      length(aws_kms_grant.emr_spot) == 0
    )
    error_message = "Retirement deletes the key, its alias, the security configuration and both key grants."
  }

  assert {
    condition     = local.pipeline_security_configuration == "scholarchain-course-bounded-v1"
    error_message = "The workflow keeps the same security configuration name, so its definition does not change."
  }
}

run "the_retirement_flag_needs_the_human_cleanup" {
  command = plan

  variables {
    course_retire_emr_ebs_key = true
  }

  expect_failures = [var.course_retire_emr_ebs_key]
}
