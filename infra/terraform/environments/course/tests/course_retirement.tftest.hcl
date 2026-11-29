mock_provider "aws" {
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::111122223333:role/course-fixture" }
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
}

run "protected_defaults" {
  command = plan

  assert {
    condition = (
      aws_neptune_cluster.graph[0].deletion_protection &&
      aws_neptune_cluster.graph[0].storage_encrypted &&
      !aws_neptune_cluster.graph[0].skip_final_snapshot &&
      alltrue([for table in aws_dynamodb_table.data : table.deletion_protection_enabled])
    )
    error_message = "The normal course must retain Neptune, DynamoDB and snapshot protections."
  }
}

run "window_waiver_preserves_neptune_for_the_approved_run" {
  command = plan

  variables {
    course_window_retirement_enabled      = true
    course_window_neptune_deletion_waiver = true
    course_window_admission = {
      run_id    = "window-fixture"
      launch_by = "2027-01-01T00:00:00Z"
    }
  }

  assert {
    condition = (
      !var.course_cleanup_enabled && length(aws_neptune_cluster.graph) == 1 &&
      !aws_neptune_cluster.graph[0].deletion_protection &&
      !aws_neptune_cluster.graph[0].skip_final_snapshot &&
      aws_neptune_cluster.graph[0].storage_encrypted &&
      aws_neptune_cluster.graph[0].final_snapshot_identifier == "scholarchain-course-graph-final-${substr(sha256("window-fixture"), 0, 12)}" &&
      alltrue([for table in aws_dynamodb_table.data : table.deletion_protection_enabled])
    )
    error_message = "A window waiver must preserve the encrypted cluster and its separate final snapshot."
  }
}

run "refuse_neptune_without_explicit_release" {
  command = plan

  variables {
    course_retire_neptune = true
  }

  expect_failures = [var.course_retire_neptune]
}

run "prepare_mock_manual_retirement" {
  command = apply

  variables {
    course_cleanup_enabled         = true
    course_unlock_neptune_deletion = true
    pipeline_accepts_new_runs      = false
  }

  assert {
    condition = length([
      for statement in jsondecode(aws_s3_bucket_policy.lake_tls["report"].policy).Statement : statement
      if statement.Effect == "Deny" && contains([
        "RequireCreateOnlyPipelineWrites", "ProtectApprovedPipelineObjects",
      ], statement.Sid) && toset(statement.Resource) == toset(["${aws_s3_bucket.lake["report"].arn}/windows/*"])
    ]) == 2
    error_message = "The report window prefix must prevent overwrite and deletion."
  }
}

run "plan_mock_manual_retirement" {
  command = plan

  variables {
    course_cleanup_enabled         = true
    course_unlock_neptune_deletion = true
    course_retire_nat              = true
    course_retire_neptune          = true
    pipeline_accepts_new_runs      = false
  }

  assert {
    condition = (
      length(aws_nat_gateway.private_egress) == 0 && length(aws_eip.nat) == 0 &&
      length(aws_route.app_egress) == 0 && length(aws_vpc_security_group_egress_rule.private_https) == 0 &&
      length(aws_neptune_cluster.graph) == 0 && length(aws_neptune_cluster_instance.graph) == 0 &&
      length(aws_neptune_subnet_group.graph) == 1 && length(aws_neptune_cluster_parameter_group.graph) == 1 &&
      length(aws_subnet.public) == 2 && length(aws_internet_gateway.public) == 1 &&
      output.lake_buckets == run.prepare_mock_manual_retirement.lake_buckets &&
      output.dynamodb_table_names == run.prepare_mock_manual_retirement.dynamodb_table_names
    )
    error_message = "Retirement must remove only paid egress and the graph cluster while retaining data and network wiring."
  }
}

run "deploy_mock_window" {
  command = apply

  variables {
    enable_course_dashboards              = true
    course_window_retirement_enabled      = true
    course_window_neptune_deletion_waiver = true
    course_window_admission = {
      run_id    = "window-fixture"
      launch_by = "2027-01-01T00:00:00Z"
    }
  }

  assert {
    condition     = length(aws_cloudwatch_dashboard.course) == 3
    error_message = "The window creates its three dashboards before retirement."
  }
}

run "plan_mock_window_retirement" {
  command = plan

  variables {
    enable_course_dashboards              = true
    course_window_retirement_enabled      = true
    course_window_neptune_deletion_waiver = true
    course_retire_nat                     = true
    course_retire_neptune                 = true
    course_window_admission = {
      run_id    = "window-fixture"
      launch_by = "2027-01-01T00:00:00Z"
    }
  }

  assert {
    condition = (
      !var.course_cleanup_enabled && length(aws_cloudwatch_dashboard.course) == 3 &&
      length(aws_nat_gateway.private_egress) == 0 && length(aws_neptune_cluster.graph) == 0 &&
      output.lake_buckets == run.deploy_mock_window.lake_buckets &&
      output.dynamodb_table_names == run.deploy_mock_window.dynamodb_table_names
    )
    error_message = "Automatic retirement must preserve data and dashboards with human cleanup disabled."
  }
}
