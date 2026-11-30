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
}

variables {
  aws_account_id                     = "111122223333"
  evidence_archive_operator_role_arn = "arn:aws:iam::111122223333:role/managed/OperatorFixture"
  owner                              = "offline-fixture"
  expiration_date                    = "2027-01-01"
  enable_private_egress              = true
  enable_neptune                     = true
  bounded_pipeline = {
    mode            = "spark-j09"
    run_size        = "burst"
    revision        = "cccccccccccccccccccccccccccccccccccccccc"
    snapshot_label  = "dblp-fixture"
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

run "burst_spark_grants_the_spot_role_the_ebs_key_and_the_producer_prefix_is_protected" {
  command = apply

  assert {
    condition = (
      length(aws_kms_grant.emr_spot) == 1 &&
      aws_kms_grant.emr_spot[0].key_id == var.bounded_pipeline.ebs_kms_key_arn &&
      aws_kms_grant.emr_spot[0].grantee_principal == "arn:aws:iam::111122223333:role/aws-service-role/spot.amazonaws.com/AWSServiceRoleForEC2Spot" &&
      contains(aws_kms_grant.emr_spot[0].operations, "CreateGrant") &&
      contains(aws_kms_grant.emr_spot[0].operations, "GenerateDataKeyWithoutPlaintext")
    )
    error_message = "Spot task nodes need the EC2 Spot role granted on the EBS key, and nothing broader."
  }

  assert {
    condition = length([
      for statement in jsondecode(aws_s3_bucket_policy.lake_tls["raw"].policy).Statement : statement
      if statement.Effect == "Deny" && contains([
        "RequireCreateOnlyPipelineWrites", "ProtectApprovedPipelineObjects",
        ], statement.Sid) && toset(statement.Resource) == toset([
        "${aws_s3_bucket.lake["raw"].arn}/bounded/dblp/*",
        "${aws_s3_bucket.lake["raw"].arn}/dblp-subset/*",
      ])
    ]) == 2
    error_message = "Both raw input prefixes, including the larger producer keys, must be create-only and undeletable."
  }
}

run "integrated_spark_stays_fixed_and_adds_no_grant" {
  command = plan

  variables {
    bounded_pipeline = {
      mode            = "spark-j09"
      run_size        = "integrated"
      revision        = "cccccccccccccccccccccccccccccccccccccccc"
      snapshot_label  = "dblp-fixture"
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
    condition     = length(aws_kms_grant.emr_spot) == 0
    error_message = "Only the burst Spark stage uses Spot task nodes, so only it needs the grant."
  }
}
