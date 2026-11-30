# P15-T8: the loader's signed load bound (SCHOLARCHAIN_NEPTUNE_LOAD_MAX_SECONDS, P15-T7).
# A set bound extends the loader's IAM lease that many seconds past launch_by and needs the
# window's runtime_stop_at no earlier than that lease end, so a long load launched at the
# cutoff cannot outlive its window. A loader without a bound keeps the binary default (35 s)
# and its lease at launch_by (loader_window_sequence.tftest.hcl).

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
    load_max_seconds         = 900
  }
  # The S6 runbook value: launch_by + 30 min, past the 900 s lease end.
  runtime_stop_at = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "2h30m"))
}


# The integrated 102,000-work load: the bound is in the task and the lease fits the window.
run "bound_set_and_lease_fits" {
  command = apply

  assert {
    condition = [
      for setting in jsondecode(aws_ecs_task_definition.neptune_loader[0].container_definitions)[0].environment :
      setting.value if setting.name == "SCHOLARCHAIN_NEPTUNE_LOAD_MAX_SECONDS"
    ] == ["900"]
    error_message = "The loader task must carry the signed 900 s load bound."
  }

  assert {
    condition = alltrue([for statement in jsondecode(aws_iam_role_policy.neptune_loader[0].policy).Statement :
    statement.Condition.DateLessThan["aws:CurrentTime"] == timeadd(output.neptune_loader_launch.launchBy, "900s")])
    error_message = "Every loader statement's lease must end 900 s past launch_by."
  }

  assert {
    condition     = output.neptune_loader_launch.windowRunId == "p14-spark-1"
    error_message = "A loader whose bound fits its window stays launch eligible."
  }
}

# runtime_stop_at 10 minutes past launch_by leaves less than the 900 s bound: refused.
run "window_ending_before_the_lease_is_refused" {
  command = plan

  variables {
    runtime_stop_at = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "2h10m"))
  }

  expect_failures = [aws_ecs_task_definition.neptune_loader]
}

# Fail closed: a bound with no runtime_stop_at to hold it is refused.
run "bound_without_a_window_stop_is_refused" {
  command = plan

  variables {
    runtime_stop_at = null
  }

  expect_failures = [aws_ecs_task_definition.neptune_loader]
}

# A lease the bound would push past the eight-hour horizon is refused, even when the
# runtime stop would hold it.
run "bound_pushing_the_lease_past_eight_hours_is_refused" {
  command = plan

  variables {
    course_window_admission = {
      run_id    = "p14-spark-1"
      launch_by = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "7h55m"))
    }
    runtime_stop_at = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "8h20m"))
    runtime_neptune_loader = {
      tenant                   = "course"
      publication_index_sha256 = "7777777777777777777777777777777777777777777777777777777777777777"
      window_run_id            = "p14-spark-1"
      launch_by                = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "7h55m"))
      image_digest             = "sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
      load_max_seconds         = 900
    }
  }

  expect_failures = [aws_ecs_task_definition.neptune_loader]
}

# The bound stays inside the binary's 35 to 1200 s range, in whole seconds.
run "bound_outside_the_binary_range_is_refused" {
  command = plan

  variables {
    runtime_neptune_loader = {
      tenant                   = "course"
      publication_index_sha256 = "7777777777777777777777777777777777777777777777777777777777777777"
      window_run_id            = "p14-spark-1"
      launch_by                = formatdate("YYYY-MM-DD'T'hh:mm:ss'Z'", timeadd(timestamp(), "2h"))
      image_digest             = "sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
      load_max_seconds         = 1201
    }
  }

  expect_failures = [var.runtime_neptune_loader]
}
