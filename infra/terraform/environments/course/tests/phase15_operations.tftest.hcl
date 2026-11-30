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
  runtime_components                 = ["query", "graph", "evidence", "worker"]
  runtime_image_git_sha              = "cccccccccccccccccccccccccccccccccccccccc"
  runtime_image_digest               = "sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
}

# P15-T1: the Phase 15 operations are new and opt-in, so a plan without them adds nothing.
run "default_plan_adds_no_phase15_job_and_keeps_the_visible_backlog" {
  command = plan

  assert {
    condition = (
      length(aws_codebuild_project.corpus_fetch) == 0 && length(aws_iam_role.corpus_fetch) == 0 &&
      length(aws_iam_role_policy.corpus_fetch) == 0 && length(aws_cloudwatch_log_group.corpus_fetch) == 0 &&
      output.corpus_fetch_job == null
    )
    error_message = "The corpus fetch job must not exist unless course_corpus_fetch opts in."
  }

  assert {
    condition = (
      length(aws_appautoscaling_policy.runtime_backlog["worker"].target_tracking_scaling_policy_configuration[0].customized_metric_specification[0].metrics) == 3 &&
      [for metric in aws_appautoscaling_policy.runtime_backlog["worker"].target_tracking_scaling_policy_configuration[0].customized_metric_specification[0].metrics :
      metric.expression if metric.id == "e1"][0] == "m1 / m2"
    )
    error_message = "By default the worker backlog stays visible messages per running task, unchanged."
  }

  assert {
    condition = (
      output.runtime_worker_scaling.targetPerTask == 100 &&
      output.runtime_worker_scaling.countsInFlight == false &&
      output.runtime_worker_scaling.minCapacity == 0 &&
      output.runtime_worker_scaling.maxCapacity == 2 &&
      output.runtime_worker_scaling.service == "worker" &&
      output.runtime_worker_scaling.queueName == "scholarchain-course-embedding" &&
      output.runtime_worker_scaling.deadLetterQueueName == "scholarchain-course-embedding-dlq" &&
      output.runtime_worker_scaling.maxReceiveCount == 3
    )
    error_message = "The worker scaling output must publish the signed backlog target and bounds."
  }
}

run "in_flight_backlog_counts_messages_a_worker_holds" {
  command = plan

  variables {
    runtime_worker_backlog_target           = 4
    runtime_worker_backlog_counts_in_flight = true
  }

  assert {
    condition = (
      length(aws_appautoscaling_policy.runtime_backlog["worker"].target_tracking_scaling_policy_configuration[0].customized_metric_specification[0].metrics) == 4 &&
      [for metric in aws_appautoscaling_policy.runtime_backlog["worker"].target_tracking_scaling_policy_configuration[0].customized_metric_specification[0].metrics :
      metric.expression if metric.id == "e1"][0] == "(m1 + m3) / m2" &&
      [for metric in aws_appautoscaling_policy.runtime_backlog["worker"].target_tracking_scaling_policy_configuration[0].customized_metric_specification[0].metrics :
      metric.metric_stat[0].metric[0].metric_name if metric.id == "m3"][0] == "ApproximateNumberOfMessagesNotVisible" &&
      aws_appautoscaling_policy.runtime_backlog["worker"].target_tracking_scaling_policy_configuration[0].target_value == 4
    )
    error_message = "Counting in-flight work adds the not-visible depth to the backlog numerator."
  }

  assert {
    condition = (
      output.runtime_worker_scaling.targetPerTask == 4 && output.runtime_worker_scaling.countsInFlight == true
    )
    error_message = "The scaling output must report the in-flight backlog mode."
  }
}

run "corpus_fetch_is_an_off_vpc_bounded_job_with_exact_writes" {
  command = plan

  variables {
    course_corpus_fetch = {
      revision   = "abababababababababababababababababababab"
      bounds     = ["integrated-100k"]
      expires_at = "2026-12-01T05:00:00Z"
    }
  }

  assert {
    condition = (
      length(aws_codebuild_project.corpus_fetch) == 1 &&
      aws_codebuild_project.corpus_fetch[0].name == "scholarchain-course-corpus-fetch" &&
      aws_codebuild_project.corpus_fetch[0].build_timeout == 75 &&
      aws_codebuild_project.corpus_fetch[0].queued_timeout == 15 &&
      aws_codebuild_project.corpus_fetch[0].concurrent_build_limit == 1 &&
      length(aws_codebuild_project.corpus_fetch[0].vpc_config) == 0 &&
      aws_codebuild_project.corpus_fetch[0].environment[0].type == "ARM_CONTAINER" &&
      aws_codebuild_project.corpus_fetch[0].environment[0].compute_type == "BUILD_GENERAL1_SMALL" &&
      aws_codebuild_project.corpus_fetch[0].environment[0].privileged_mode == false &&
      aws_codebuild_project.corpus_fetch[0].source[0].type == "NO_SOURCE" &&
      aws_codebuild_project.corpus_fetch[0].artifacts[0].type == "NO_ARTIFACTS"
    )
    error_message = "The fetch runs as one small ARM build with no VPC (no NAT hours), bounded in time."
  }

  assert {
    condition = (
      { for variable in aws_codebuild_project.corpus_fetch[0].environment[0].environment_variable : variable.name => variable.value } == {
        SCHOLARCHAIN_CLOUD_JOB      = "1"
        RAW_BUCKET                  = "scholarchain-course-111122223333-us-east-2-raw"
        SCHOLARCHAIN_BUNDLE_BUCKET  = "scholarchain-course-111122223333-us-east-2-artifact"
        SCHOLARCHAIN_BUNDLE_KEY     = "corpus-fetch/abababababababababababababababababababab/dataset-scripts.tar"
        SCHOLARCHAIN_REVISION       = "abababababababababababababababababababab"
        SCHOLARCHAIN_ALLOWED_BOUNDS = "integrated-100k"
      }
    )
    error_message = "The job pins the cloud-job flag, raw bucket, revision bundle and approved bounds."
  }

  assert {
    condition = (
      length(regexall("fetch-dblp-subset\\.sh\" --run --bound", aws_codebuild_project.corpus_fetch[0].source[0].buildspec)) == 1 &&
      length(regexall("sha256sum --check --strict", aws_codebuild_project.corpus_fetch[0].source[0].buildspec)) == 1 &&
      sha256(aws_codebuild_project.corpus_fetch[0].source[0].buildspec) == "66ca0b995db35fc1c1c45ddb1f9e9243d21b2329589c593004d858734a99f1a1"
    )
    error_message = "The buildspec verifies the bundle digest before it runs the reviewed fetch script."
  }

  assert {
    condition = (
      jsondecode(aws_iam_role_policy.corpus_fetch[0].policy).Statement[1].Resource == [
        "arn:aws:s3:::scholarchain-course-111122223333-us-east-2-raw/dblp-subset/snapshot_date=2026-11-01/integrated-100k/dblp-2026-11-01.integrated-100k.manifest.json",
        "arn:aws:s3:::scholarchain-course-111122223333-us-east-2-raw/dblp-subset/snapshot_date=2026-11-01/integrated-100k/dblp-2026-11-01.integrated-100k.xml",
      ] &&
      jsondecode(aws_iam_role_policy.corpus_fetch[0].policy).Statement[1].Action == ["s3:GetObject", "s3:PutObject"] &&
      jsondecode(aws_iam_role_policy.corpus_fetch[0].policy).Statement[0].Resource == [
        "arn:aws:s3:::scholarchain-course-111122223333-us-east-2-artifact/corpus-fetch/abababababababababababababababababababab/dataset-scripts.tar",
        "arn:aws:s3:::scholarchain-course-111122223333-us-east-2-raw/dblp/snapshot_date=2026-11-01/dblp-2026-11-01.xml.gz",
      ] &&
      jsondecode(aws_iam_role_policy.corpus_fetch[0].policy).Statement[0].Action == ["s3:GetObject"] &&
      alltrue([for statement in jsondecode(aws_iam_role_policy.corpus_fetch[0].policy).Statement :
      statement.Condition.DateLessThan["aws:CurrentTime"] == "2026-12-01T05:00:00Z"])
    )
    error_message = "The job reads only its bundle and the pinned source and writes only the approved bound keys, under a lease."
  }

  assert {
    condition = (
      aws_cloudwatch_log_group.corpus_fetch[0].retention_in_days == 7 &&
      output.corpus_fetch_job.projectName == "scholarchain-course-corpus-fetch" &&
      output.corpus_fetch_job.bundleKey == "corpus-fetch/abababababababababababababababababababab/dataset-scripts.tar" &&
      output.corpus_fetch_job.bounds == tolist(["integrated-100k"])
    )
    error_message = "The job logs expire after a week and its launch output names the signed inputs."
  }
}

run "corpus_fetch_refuses_an_unknown_bound" {
  command = plan

  variables {
    course_corpus_fetch = {
      revision   = "abababababababababababababababababababab"
      bounds     = ["full-dblp"]
      expires_at = "2026-12-01T05:00:00Z"
    }
  }

  expect_failures = [var.course_corpus_fetch]
}
