# P14-T23: run p14-hadoop-1 stopped at launch with VALIDATION_ERROR "EMR service role
# arn:aws:iam::762197749394:role/scholarchain-course-emr-service is invalid" (cluster
# j-00956921DRGBBL6MPZHJ, 0 instance hours). The EMR service role reference
# (https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-iam-role.html) gives the trust
# policy aws:SourceArn as arn:aws:elasticmapreduce:<region>:<account>:*, not cluster/*, and
# says AmazonEMRServicePolicy_v2 needs the cluster tag
# for-use-with-amazon-emr-managed-policies = true at RunJobFlow
# (https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-managed-iam-policies.html#manually-tagged-resources).
# Plan cannot catch either, so this test renders both and pins them to those pages.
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

run "emr_can_assume_the_service_role_and_launch_with_the_v2_policy" {
  command = apply

  # Trust: the documented confused-deputy guard, pinned to this account and region only.
  assert {
    condition = (
      jsondecode(aws_iam_role.emr_service[0].assume_role_policy).Statement[0].Principal.Service == "elasticmapreduce.amazonaws.com" &&
      jsondecode(aws_iam_role.emr_service[0].assume_role_policy).Statement[0].Condition.StringEquals["aws:SourceAccount"] == "111122223333" &&
      jsondecode(aws_iam_role.emr_service[0].assume_role_policy).Statement[0].Condition.ArnLike["aws:SourceArn"] == "arn:aws:elasticmapreduce:us-east-2:111122223333:*"
    )
    error_message = "The EMR service role trust needs aws:SourceArn arn:aws:elasticmapreduce:<region>:<account>:* (emr-iam-role.html)."
  }

  # Launch: the v2 managed policy only allows instances, volumes and launch templates that
  # carry the tag, and EMR propagates it from the cluster tags.
  assert {
    condition = contains(
      jsondecode(aws_sfn_state_machine.bounded.definition).States.CreateCluster.Arguments.Tags,
      { Key = "for-use-with-amazon-emr-managed-policies", Value = "true" }
    )
    error_message = "CreateCluster must pass for-use-with-amazon-emr-managed-policies = true for AmazonEMRServicePolicy_v2."
  }

  # The workflow role admits that tag and no other new key.
  assert {
    condition = (
      [for statement in jsondecode(aws_iam_role_policy.pipeline_emr[0].policy).Statement :
      statement.Condition.StringEquals["aws:RequestTag/for-use-with-amazon-emr-managed-policies"] if statement.Sid == "CreateOnlyProjectClusters"] == ["true"] &&
      [for statement in jsondecode(aws_iam_role_policy.pipeline_emr[0].policy).Statement :
      sort(statement.Condition["ForAllValues:StringEquals"]["aws:TagKeys"]) if statement.Sid == "CreateOnlyProjectClusters"] ==
      [sort(["Course", "Environment", "Expiration", "Owner", "Project", "ScholarChainWorkflow", "for-use-with-amazon-emr-managed-policies"])]
    )
    error_message = "RunJobFlow must require the v2 policy tag and admit only the reviewed tag keys."
  }
}
