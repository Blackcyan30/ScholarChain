# P15-T26: the non-sample vector cap floor is a reviewed variable (default 10000, the spec's
# minimum), so an instructor-approved smaller corpus lowers the Terraform floor by tfvars; the
# experiment drafts (minChunks 10000 in experiments/phase15-course, experiment-engineer) change
# too. The integrated Spark stage signs its wider 9600 s window into the run binding.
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
      max_vector_documents     = 10000
    }
  }
}

run "the_default_floor_accepts_the_spec_minimum_and_signs_the_wider_window" {
  command = plan

  assert {
    condition     = var.pipeline_min_vector_documents == 10000
    error_message = "The reviewed floor defaults to the spec's 10,000 vectors."
  }

  assert {
    condition = (
      jsondecode(output.pipeline_run_binding).maxVectorDocuments == 10000 &&
      jsondecode(output.pipeline_run_binding).executionSeconds == 9600
    )
    error_message = "The integrated Spark binding signs the cap and the 9600 s window."
  }
}

run "the_default_floor_refuses_a_cap_below_the_spec_minimum" {
  command = plan

  variables {
    bounded_pipeline = merge(var.bounded_pipeline, {
      spark = merge(var.bounded_pipeline.spark, { max_vector_documents = 9999 })
    })
  }

  expect_failures = [var.bounded_pipeline]
}

run "an_approved_lower_floor_needs_only_a_tfvars_value" {
  command = plan

  variables {
    pipeline_min_vector_documents = 9000
    bounded_pipeline = merge(var.bounded_pipeline, {
      spark = merge(var.bounded_pipeline.spark, { max_vector_documents = 9000 })
    })
  }

  assert {
    condition     = jsondecode(output.pipeline_run_binding).maxVectorDocuments == 9000
    error_message = "A lowered reviewed floor admits a cap at that floor."
  }
}

run "a_lowered_floor_still_refuses_a_cap_below_it" {
  command = plan

  variables {
    pipeline_min_vector_documents = 9000
    bounded_pipeline = merge(var.bounded_pipeline, {
      spark = merge(var.bounded_pipeline.spark, { max_vector_documents = 8999 })
    })
  }

  expect_failures = [var.bounded_pipeline]
}

run "the_floor_itself_must_be_a_whole_number_from_1_to_50000" {
  command = plan

  variables {
    pipeline_min_vector_documents = 0
  }

  expect_failures = [var.pipeline_min_vector_documents]
}

run "a_fractional_floor_is_refused" {
  command = plan

  variables {
    pipeline_min_vector_documents = 9000.5
  }

  expect_failures = [var.pipeline_min_vector_documents]
}

# P15-T26 addendum: the integrated Spark stage runs its driver in client mode on the primary
# node; the core node holds the 512m ExecutorLauncher AM and 4 x 1 core x 2304m executors
# (896 + 4 x 2688 = 11648 of 11712 MiB, P15-T26-R2).
run "integrated_spark_runs_the_driver_on_the_primary_and_fills_the_core_node" {
  command = apply

  assert {
    condition = alltrue([
      for token in ["client", "--driver-memory", "3g", "--num-executors", "2304m", "spark.yarn.am.memory=512m", "spark.dynamicAllocation.enabled=false"] :
      strcontains(aws_sfn_state_machine.bounded.definition, token)
    ]) && !strcontains(aws_sfn_state_machine.bounded.definition, "\\\"cluster\\\"")
    error_message = "The integrated Spark step must submit in client mode with an explicit 3g driver, a 512m AM and 4 x 2304m executors."
  }
}
