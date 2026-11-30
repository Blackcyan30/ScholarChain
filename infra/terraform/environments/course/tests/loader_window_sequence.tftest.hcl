# P14-T19: evidence for finding F2 (one loader window per state), modelled offline.
# Sequence: S6 release with the loader applied, then (a) a second admission, (c) the S7
# window retirement, then (b) the human cleanup plan and (a) a new window after S7.
# Each refused plan is pinned by expect_failures; a passing control beside it proves which
# check refuses. The script guards are run on these change sets in
# scripts/tests/test_loader_window_sequence.py.
# P14-T21 fix for F2 (a): the loader view pins its own window (window_run_id, launch_by)
# and image, so a later admission leaves a stale loader unchanged; its window checks arm
# only while the admission names that run. File-level variables are evaluated once, so
# the loader's launch_by below is the S6 admission's value in every run.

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

  mock_resource "aws_service_discovery_service" {
    defaults = { arn = "arn:aws:servicediscovery:us-east-2:111122223333:service/srv-fixture" }
  }

  mock_resource "aws_neptune_cluster" {
    defaults = {
      endpoint            = "scholarchain-course-graph.cluster-fixture0001.us-east-2.neptune.amazonaws.com"
      cluster_resource_id = "cluster-FIXTURE0000000000001"
    }
  }
}

variables {
  aws_account_id                     = "111122223333"
  evidence_archive_operator_role_arn = "arn:aws:iam::111122223333:role/managed/OperatorFixture"
  owner                              = "offline-fixture"
  expiration_date                    = "2027-01-01"
  enable_private_egress              = true
  enable_neptune                     = true
  runtime_components                 = ["query", "graph", "evidence", "worker"]
  runtime_image_git_sha              = "cccccccccccccccccccccccccccccccccccccccc"
  runtime_image_digest               = "sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"

  bounded_pipeline = {
    mode           = "spark-j09"
    revision       = "cccccccccccccccccccccccccccccccccccccccc"
    snapshot_label = "sample"
    spark = {
      jar                      = "sparkAnalytics-0.1.0-SNAPSHOT.jar"
      jar_checksum_sha256      = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee="
      hadoop_run_id            = "p14-hadoop-1"
      hadoop_j09_run_id        = "run:ffffffffffffffffffffffffffffffff"
      publication_index_sha256 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      j09_manifest_sha256      = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
      input_inventory_sha256   = "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
      start_year               = 1989
      end_year                 = 2026
    }
  }

  # The S4 window and the S6 loader inputs, as the T3 runbook writes them.
  course_window_retirement_enabled      = true
  course_window_neptune_deletion_waiver = true
  course_window_admission = {
    run_id    = "p14-spark-1"
    launch_by = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "2h"))
  }
  runtime_neptune_connection = {
    endpoint            = "scholarchain-course-graph.cluster-fixture0001.us-east-2.neptune.amazonaws.com"
    cluster_resource_id = "cluster-FIXTURE0000000000001"
  }
  runtime_graph_views = {
    course = {
      workflow_run_id = "p14-spark-1"
      run_id          = "run:99999999999999999999999999999999"
      snapshot_id     = "snapshot:dblp:sample"
      metric_version  = "metrics-v1"
      year_from       = 1989
      year_to         = 2026
      manifest_sha256 = "8888888888888888888888888888888888888888888888888888888888888888"
    }
  }
  runtime_neptune_loader = {
    tenant                   = "course"
    publication_index_sha256 = "7777777777777777777777777777777777777777777777777777777777777777"
    window_run_id            = "p14-spark-1"
    launch_by                = var.course_window_admission.launch_by
    image_digest             = var.runtime_image_digest
  }
}

# S6: the release with the loader lands; from here its resources are in state.
run "s6_release_lands_the_loader" {
  command = apply

  assert {
    condition = (
      length(aws_iam_role.neptune_loader) == 1 && length(aws_iam_role.neptune_loader_execution) == 1 &&
      length(aws_iam_role_policy.neptune_loader) == 1 && length(aws_iam_role_policy.neptune_loader_execution) == 1 &&
      length(aws_cloudwatch_log_group.neptune_loader) == 1 && length(aws_ecs_task_definition.neptune_loader) == 1 &&
      length(aws_security_group.neptune_loader) == 1 &&
      contains(keys(aws_vpc_security_group_egress_rule.graph_client), "neptune_loader") &&
      contains(keys(aws_vpc_security_group_ingress_rule.neptune_client), "neptune_loader") &&
      contains(keys(aws_vpc_security_group_egress_rule.aws_gateway), "neptune_loader-s3") &&
      contains(keys(aws_vpc_security_group_egress_rule.aws_gateway), "neptune_loader-dynamodb") &&
      contains(keys(aws_vpc_security_group_egress_rule.private_https), "neptune_loader") &&
      output.neptune_loader_launch.windowRunId == "p14-spark-1"
    )
    error_message = "The S6 loader must land its seven resources and five network rules."
  }

  # P14-T22: 1 vCPU and 6 GB, so the 75 % heap (4.5 GiB) covers the 102,000-work bound.
  assert {
    condition     = aws_ecs_task_definition.neptune_loader[0].cpu == "1024" && aws_ecs_task_definition.neptune_loader[0].memory == "6144"
    error_message = "The loader task is sized for the integrated publication bound."
  }

  assert {
    condition = length([
      for statement in jsondecode(aws_s3_bucket_policy.lake_tls["graph"].policy).Statement : statement
      if statement.Sid == "FreezeApprovedNeptuneCsv"
    ]) == 1
    error_message = "The S6 loader freezes its CSV prefix in the graph bucket policy."
  }
}

# Control for (a): the unchanged S6 inputs plan cleanly after the apply.
run "a0_control_same_admission_plans" {
  command = plan
}

# (a1) A second admission (a Phase 15 run) with the loader kept: before P14-T21 refused at
# :233. Now the loader is not armed by a window that is not its own, so the plan passes
# and the stale loader keeps the S6 image, load config and lease, with no launch output.
run "a1_new_admission_leaves_the_stale_loader_unchanged" {
  command = plan

  variables {
    course_window_admission = {
      run_id    = "p15-integrated-1"
      launch_by = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "2h"))
    }
  }

  assert {
    condition = (
      jsondecode(aws_ecs_task_definition.neptune_loader[0].container_definitions)[0].image == run.s6_release_lands_the_loader.neptune_loader_launch.image &&
      [for setting in jsondecode(aws_ecs_task_definition.neptune_loader[0].container_definitions)[0].environment :
      setting.value if setting.name == "SCHOLARCHAIN_NEPTUNE_LOAD_CONFIG"][0] == jsonencode(run.s6_release_lands_the_loader.neptune_loader_launch.publication) &&
      alltrue([for statement in jsondecode(aws_iam_role_policy.neptune_loader[0].policy).Statement :
      statement.Condition.DateLessThan["aws:CurrentTime"] == run.s6_release_lands_the_loader.neptune_loader_launch.launchBy])
    )
    error_message = "A later admission must leave the stale loader's image, load config and lease unchanged."
  }

  assert {
    condition     = output.neptune_loader_launch == null
    error_message = "A stale loader outside its window publishes no launch descriptor."
  }
}

# (a1b) The later admission with the shared view switched to the new run but the loader
# view still naming its own window: refused, so a new view never silently repoints it.
run "a1b_new_view_without_a_new_loader_window_is_refused" {
  command = plan

  variables {
    course_window_admission = {
      run_id    = "p15-integrated-1"
      launch_by = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "2h"))
    }
    runtime_graph_views = {
      course = {
        workflow_run_id = "p15-integrated-1"
        run_id          = "run:99999999999999999999999999999999"
        snapshot_id     = "snapshot:dblp:sample"
        metric_version  = "metrics-v1"
        year_from       = 1989
        year_to         = 2026
        manifest_sha256 = "8888888888888888888888888888888888888888888888888888888888888888"
      }
    }
  }

  expect_failures = [aws_ecs_task_definition.neptune_loader]
}

# (a1c) A stale loader whose lease would outlive the later window: refused, so a later
# admission can neither extend nor overlap a stale loader's lease.
run "a1c_stale_lease_outliving_the_new_window_is_refused" {
  command = plan

  variables {
    course_window_admission = {
      run_id    = "p15-integrated-1"
      launch_by = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "1h"))
    }
  }

  expect_failures = [aws_ecs_task_definition.neptune_loader]
}

# (a1d) A new loader view for the new window (view, run and deadline): it plans on the same
# twelve addresses, a task replacement and policy updates, never a delete; the Python test
# runs change_summary on that change set.
run "a1d_new_loader_view_reuses_the_loader_addresses" {
  command = plan

  variables {
    course_window_admission = {
      run_id    = "p15-integrated-1"
      launch_by = run.s6_release_lands_the_loader.neptune_loader_launch.launchBy
    }
    runtime_graph_views = {
      course = {
        workflow_run_id = "p15-integrated-1"
        run_id          = "run:66666666666666666666666666666666"
        snapshot_id     = "snapshot:dblp:sample"
        metric_version  = "metrics-v1"
        year_from       = 1989
        year_to         = 2026
        manifest_sha256 = "5555555555555555555555555555555555555555555555555555555555555555"
      }
    }
    runtime_neptune_loader = {
      tenant                   = "course"
      publication_index_sha256 = "4444444444444444444444444444444444444444444444444444444444444444"
      window_run_id            = "p15-integrated-1"
      launch_by                = run.s6_release_lands_the_loader.neptune_loader_launch.launchBy
      image_digest             = "sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
    }
  }

  assert {
    condition = (
      length(aws_iam_role.neptune_loader) == 1 && length(aws_iam_role.neptune_loader_execution) == 1 &&
      length(aws_iam_role_policy.neptune_loader) == 1 && length(aws_iam_role_policy.neptune_loader_execution) == 1 &&
      length(aws_cloudwatch_log_group.neptune_loader) == 1 && length(aws_ecs_task_definition.neptune_loader) == 1 &&
      length(aws_security_group.neptune_loader) == 1 &&
      contains(keys(aws_vpc_security_group_egress_rule.graph_client), "neptune_loader") &&
      contains(keys(aws_vpc_security_group_ingress_rule.neptune_client), "neptune_loader") &&
      contains(keys(aws_vpc_security_group_egress_rule.aws_gateway), "neptune_loader-s3") &&
      contains(keys(aws_vpc_security_group_egress_rule.aws_gateway), "neptune_loader-dynamodb") &&
      contains(keys(aws_vpc_security_group_egress_rule.private_https), "neptune_loader")
    )
    error_message = "A new loader view keeps all twelve loader addresses."
  }

  assert {
    condition = (
      output.neptune_loader_launch.windowRunId == "p15-integrated-1" &&
      output.neptune_loader_launch.publication.runId == "run:66666666666666666666666666666666" &&
      output.neptune_loader_launch.publication != run.s6_release_lands_the_loader.neptune_loader_launch.publication
    )
    error_message = "The new loader view is armed by its own window and carries the new publication."
  }
}

# (a2) A second admission with the loader dropped: Terraform plans, and the change set
# deletes the seven loader resources, their four rules and the private HTTPS rule, and
# updates the graph bucket policy. The guards are run on this set in the Python test.
run "a2_new_admission_with_loader_dropped_deletes_its_resources" {
  command = plan

  variables {
    course_window_admission = {
      run_id    = "p15-integrated-1"
      launch_by = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "2h"))
    }
    runtime_neptune_loader = null
  }

  assert {
    condition = (
      length(aws_iam_role.neptune_loader) == 0 && length(aws_iam_role.neptune_loader_execution) == 0 &&
      length(aws_iam_role_policy.neptune_loader) == 0 && length(aws_iam_role_policy.neptune_loader_execution) == 0 &&
      length(aws_cloudwatch_log_group.neptune_loader) == 0 && length(aws_ecs_task_definition.neptune_loader) == 0 &&
      length(aws_security_group.neptune_loader) == 0 &&
      !contains(keys(aws_vpc_security_group_egress_rule.graph_client), "neptune_loader") &&
      !contains(keys(aws_vpc_security_group_ingress_rule.neptune_client), "neptune_loader") &&
      !contains(keys(aws_vpc_security_group_egress_rule.aws_gateway), "neptune_loader-s3") &&
      !contains(keys(aws_vpc_security_group_egress_rule.aws_gateway), "neptune_loader-dynamodb") &&
      !contains(keys(aws_vpc_security_group_egress_rule.private_https), "neptune_loader")
    )
    error_message = "Dropping the loader must plan away all twelve of its resources."
  }

  assert {
    condition = (
      length([
        for statement in jsondecode(aws_s3_bucket_policy.lake_tls["graph"].policy).Statement : statement
        if statement.Sid == "FreezeApprovedNeptuneCsv"
      ]) == 0
    )
    error_message = "Dropping the loader also updates the graph bucket policy."
  }
}

# (c1) The S7 retire file written as the runbook says, without the image pins (plan.sh
# passed them by -var; teardown-window.sh passes only -var-file), fails with a provider
# error, not a checkable object, so it lives with the other refused plans in
# target/infra-engineer/p14-t19/refused/ (P14-T19 report).

# (c2) The S7 retire file with the image pins carried in it: Terraform plans, the loader
# definition and roles stay unchanged, and only the loader's private HTTPS rule leaves
# with the NAT. Applied, so the runs below start from the post-S7 state.
# P14-T21: these variables are the S7 retire template (inbox
# 20261130T064445Z-infra-engineer-P14-T21-s7-retire.md) with fixture values: the release
# file plus every desired count 0, both retirements and both image pins.
run "c2_retire_file_with_image_keeps_the_loader_unchanged" {
  command = apply

  variables {
    runtime_image_git_sha  = "cccccccccccccccccccccccccccccccccccccccc"
    runtime_image_digest   = "sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
    runtime_desired_counts = { query = 0, graph = 0, evidence = 0, worker = 0 }
    course_retire_nat      = true
    course_retire_neptune  = true
  }

  assert {
    condition = (
      length(aws_neptune_cluster.graph) == 0 && length(aws_nat_gateway.private_egress) == 0 &&
      jsondecode(aws_ecs_task_definition.neptune_loader[0].container_definitions)[0].image == run.s6_release_lands_the_loader.neptune_loader_launch.image &&
      [for setting in jsondecode(aws_ecs_task_definition.neptune_loader[0].container_definitions)[0].environment :
      setting.value if setting.name == "SCHOLARCHAIN_NEPTUNE_LOAD_CONFIG"][0] == jsonencode(run.s6_release_lands_the_loader.neptune_loader_launch.publication) &&
      length([
        for statement in jsondecode(aws_s3_bucket_policy.lake_tls["graph"].policy).Statement : statement
        if statement.Sid == "FreezeApprovedNeptuneCsv"
      ]) == 1 &&
      length(aws_security_group.neptune_loader) == 1 && length(aws_cloudwatch_log_group.neptune_loader) == 1 &&
      contains(keys(aws_vpc_security_group_egress_rule.aws_gateway), "neptune_loader-s3") &&
      !contains(keys(aws_vpc_security_group_egress_rule.private_https), "neptune_loader")
    )
    error_message = "The S7 retirement must keep the loader as it is and remove only paid egress and Neptune."
  }

  assert {
    condition = length([
      for statement in jsondecode(aws_iam_policy.data_graph_loader[0].policy).Statement : statement
      if statement.Sid == "SubmitAndPollLoad"
    ]) == 1
    error_message = "The window keeps the graph-loader load grant pinned to the retired writer."
  }
}

# (b1) The human cleanup plan from the last deployed file (the S7 retire file) with the
# plan.sh --cleanup overrides: refused by the variable check foundation_variables.tf:84.
run "b1_cleanup_from_the_retire_file_is_refused" {
  command = plan

  variables {
    runtime_desired_counts         = { query = 0, graph = 0, evidence = 0, worker = 0 }
    course_retire_nat              = true
    course_retire_neptune          = true
    course_cleanup_enabled         = true
    course_unlock_neptune_deletion = true
    pipeline_accepts_new_runs      = false
  }

  expect_failures = [var.course_window_retirement_enabled]
}

# (b2) The cleanup file without the window variables but with the loader kept fails with a
# provider error (the loader app policy renders null), so it is in the refused set too.

# (b3) The same cleanup file with the loader also dropped: Terraform plans, deleting the
# loader resources and updating the graph bucket and graph-loader data policies; the cleanup
# guards refuse it. This is also the documented human prep plan (course_cleanup_plan.py
# help), which the human may apply by hand outside the guarded cleanup chain.
run "b3_cleanup_dropping_loader_plans_unlisted_deletions_and_updates" {
  command = plan

  variables {
    runtime_image_git_sha                 = null
    runtime_image_digest                  = null
    runtime_desired_counts                = {}
    course_window_retirement_enabled      = false
    course_window_neptune_deletion_waiver = false
    course_window_admission               = null
    course_retire_nat                     = true
    course_retire_neptune                 = true
    course_cleanup_enabled                = true
    course_unlock_neptune_deletion        = true
    pipeline_accepts_new_runs             = false
    runtime_neptune_loader                = null
  }

  assert {
    condition = (
      length(aws_iam_role.neptune_loader) == 0 && length(aws_ecs_task_definition.neptune_loader) == 0 &&
      length(aws_security_group.neptune_loader) == 0 &&
      !contains(keys(aws_vpc_security_group_egress_rule.aws_gateway), "neptune_loader-s3") &&
      length([
        for statement in jsondecode(aws_s3_bucket_policy.lake_tls["graph"].policy).Statement : statement
        if statement.Sid == "FreezeApprovedNeptuneCsv"
      ]) == 0 &&
      length(aws_lb.runtime) == 0
    )
    error_message = "A loader-free cleanup deletes the loader and the ALB and updates the graph policy."
  }

  assert {
    condition = length([
      for statement in jsondecode(aws_iam_policy.data_graph_loader[0].policy).Statement : statement
      if statement.Sid == "SubmitAndPollLoad"
    ]) == 0
    error_message = "The cleanup unlock also updates the graph-loader data policy, a second non-delete change."
  }
}

# (a3) A new window after S7 (Neptune recreated, new admission), loader kept: before
# P14-T21 refused at :233. Now it applies and the stale loader keeps the S6 image, load
# config and lease. Applied, because the recreated writer is unknown at plan and :237 is
# checked only then; the mock keeps the pins (in AWS the new cluster has a new resource ID,
# see the P14-T21 report RISKS).
run "a3_new_window_after_retirement_leaves_the_stale_loader_unchanged" {
  command = apply

  variables {
    course_window_admission = {
      run_id    = "p15-integrated-1"
      launch_by = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "2h"))
    }
  }

  assert {
    condition = (
      length(aws_neptune_cluster.graph) == 1 &&
      jsondecode(aws_ecs_task_definition.neptune_loader[0].container_definitions)[0].image == run.s6_release_lands_the_loader.neptune_loader_launch.image &&
      [for setting in jsondecode(aws_ecs_task_definition.neptune_loader[0].container_definitions)[0].environment :
      setting.value if setting.name == "SCHOLARCHAIN_NEPTUNE_LOAD_CONFIG"][0] == jsonencode(run.s6_release_lands_the_loader.neptune_loader_launch.publication) &&
      alltrue([for statement in jsondecode(aws_iam_role_policy.neptune_loader[0].policy).Statement :
      statement.Condition.DateLessThan["aws:CurrentTime"] == run.s6_release_lands_the_loader.neptune_loader_launch.launchBy]) &&
      output.neptune_loader_launch == null
    )
    error_message = "After S7 a new window must leave the stale loader unchanged and unlaunchable."
  }
}
