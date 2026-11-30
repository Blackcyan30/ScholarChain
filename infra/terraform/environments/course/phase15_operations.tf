# P15-T1: Phase 15 operations. Every resource here is new and opt-in (default off), so a
# plan without course_corpus_fetch adds nothing and changes no live foundation resource.

variable "course_corpus_fetch" {
  description = "Opt into the CodeBuild job that streams bounded DBLP subsets straight into the raw bucket, using the dataset scripts of one release revision, until expires_at (UTC)."
  type = object({
    revision   = string
    bounds     = set(string)
    expires_at = string
  })
  default = null

  validation {
    condition = var.course_corpus_fetch == null || try(
      can(regex("^[0-9a-f]{40}$", var.course_corpus_fetch.revision)) &&
      length(var.course_corpus_fetch.bounds) > 0 &&
      length(setsubtract(var.course_corpus_fetch.bounds, ["integrated-100k", "burst-250k"])) == 0 &&
      can(regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$", var.course_corpus_fetch.expires_at)) &&
      can(timeadd(var.course_corpus_fetch.expires_at, "0s")),
      false,
    )
    error_message = "Give a full lowercase Git SHA, one or both of integrated-100k and burst-250k, and an RFC3339 UTC expiry without fractional seconds."
  }
}

locals {
  # The worker redrive count, shared with the queue so the scaling output cannot drift.
  embedding_max_receive_count = 3

  # Cheapest correct fetch: a CodeBuild build outside the VPC reaches the public release and
  # S3 over CodeBuild's own egress, so it needs no NAT hour, no image build and no cluster.
  corpus_fetch_on       = var.course_corpus_fetch != null
  corpus_fetch_name     = "${local.name_prefix}-corpus-fetch"
  corpus_fetch_snapshot = "2026-11-01"
  corpus_fetch_raw      = aws_s3_bucket.lake["raw"].bucket
  corpus_fetch_artifact = aws_s3_bucket.lake["artifact"].bucket
  corpus_fetch_bundle   = local.corpus_fetch_on ? "corpus-fetch/${var.course_corpus_fetch.revision}/dataset-scripts.tar" : null
  corpus_fetch_bounds   = local.corpus_fetch_on ? sort(var.course_corpus_fetch.bounds) : []
  # Exactly the keys fetch-dblp-subset.sh --run writes by default for each approved bound.
  corpus_fetch_outputs = sort(flatten([
    for bound in local.corpus_fetch_bounds : [
      for suffix in ["xml", "manifest.json"] :
      "arn:aws:s3:::${local.corpus_fetch_raw}/dblp-subset/snapshot_date=${local.corpus_fetch_snapshot}/${bound}/dblp-${local.corpus_fetch_snapshot}.${bound}.${suffix}"
    ]
  ]))
  corpus_fetch_lease = local.corpus_fetch_on ? {
    DateLessThan = { "aws:CurrentTime" = var.course_corpus_fetch.expires_at }
  } : null
  corpus_fetch_log_group = "/scholarchain/${var.environment}/codebuild/corpus-fetch"
  corpus_fetch_trust = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "sts:AssumeRole"
      Principal = { Service = "codebuild.amazonaws.com" }
      Condition = {
        StringEquals = { "aws:SourceAccount" = var.aws_account_id }
        ArnLike      = { "aws:SourceArn" = "arn:aws:codebuild:${var.region}:${var.aws_account_id}:project/${local.corpus_fetch_name}" }
      }
    }]
  })
  corpus_fetch_policy = local.corpus_fetch_on ? {
    Version = "2012-10-17"
    Statement = [
      {
        Sid    = "ReadBundleAndPinnedSource"
        Effect = "Allow"
        Action = ["s3:GetObject"]
        Resource = [
          "arn:aws:s3:::${local.corpus_fetch_artifact}/${local.corpus_fetch_bundle}",
          "arn:aws:s3:::${local.corpus_fetch_raw}/dblp/snapshot_date=${local.corpus_fetch_snapshot}/dblp-${local.corpus_fetch_snapshot}.xml.gz",
        ]
        Condition = local.corpus_fetch_lease
      },
      {
        # The raw bucket policy already makes these keys create-only (RequireCreateOnlyPipelineWrites).
        Sid       = "WriteAndVerifyApprovedSubset"
        Effect    = "Allow"
        Action    = ["s3:GetObject", "s3:PutObject"]
        Resource  = local.corpus_fetch_outputs
        Condition = local.corpus_fetch_lease
      },
      {
        Sid       = "WriteBuildLogs"
        Effect    = "Allow"
        Action    = ["logs:CreateLogStream", "logs:PutLogEvents"]
        Resource  = "arn:aws:logs:${var.region}:${var.aws_account_id}:log-group:${local.corpus_fetch_log_group}:log-stream:*"
        Condition = local.corpus_fetch_lease
      },
    ]
  } : null
  # HCL passes $NAME through; the shell sees only the pinned and the three overridden variables.
  corpus_fetch_buildspec = <<-YAML
    version: 0.2
    env:
      shell: bash
    phases:
      build:
        commands:
          - |
            set -euo pipefail
            bound="$SCHOLARCHAIN_FETCH_BOUND"
            case " $SCHOLARCHAIN_ALLOWED_BOUNDS " in *" $bound "*) ;; *) echo "==> refused: bound is not approved by the plan"; exit 64 ;; esac
            [[ "$SCHOLARCHAIN_BUNDLE_SHA256" =~ ^[0-9a-f]{64}$ ]] || { echo "==> refused: invalid bundle digest"; exit 64; }
            [[ "$SCHOLARCHAIN_RUN_ID" =~ ^[a-z0-9][a-z0-9-]{0,47}$ ]] || { echo "==> refused: invalid run ID"; exit 64; }
            work="$(mktemp -d)"
            aws s3api get-object --bucket "$SCHOLARCHAIN_BUNDLE_BUCKET" --key "$SCHOLARCHAIN_BUNDLE_KEY" "$work/bundle.tar" > /dev/null
            echo "$SCHOLARCHAIN_BUNDLE_SHA256  $work/bundle.tar" | sha256sum --check --strict -
            mkdir "$work/src"
            tar -xf "$work/bundle.tar" -C "$work/src" --no-same-owner datasets/scripts/common.sh datasets/scripts/fetch-dblp-subset.sh datasets/scripts/dblp_subset.py
            echo "==> corpus fetch run=$SCHOLARCHAIN_RUN_ID bound=$bound revision=$SCHOLARCHAIN_REVISION"
            SCHOLARCHAIN_SCRATCH_DIR="$work" bash "$work/src/datasets/scripts/fetch-dblp-subset.sh" --run --bound "$bound"
            echo "==> corpus fetch complete run=$SCHOLARCHAIN_RUN_ID"
  YAML
}

resource "aws_cloudwatch_log_group" "corpus_fetch" {
  count = local.corpus_fetch_on ? 1 : 0

  name              = local.corpus_fetch_log_group
  retention_in_days = 7
}

resource "aws_iam_role" "corpus_fetch" {
  count = local.corpus_fetch_on ? 1 : 0

  name               = local.corpus_fetch_name
  assume_role_policy = local.corpus_fetch_trust
}

resource "aws_iam_role_policy" "corpus_fetch" {
  count = local.corpus_fetch_on ? 1 : 0

  name   = "fetch-one-bounded-subset"
  role   = aws_iam_role.corpus_fetch[0].name
  policy = jsonencode(local.corpus_fetch_policy)
}

resource "aws_codebuild_project" "corpus_fetch" {
  count = local.corpus_fetch_on ? 1 : 0

  name                   = local.corpus_fetch_name
  description            = "Streams one approved bounded DBLP subset into the raw bucket; never a developer machine."
  service_role           = aws_iam_role.corpus_fetch[0].arn
  build_timeout          = 75
  queued_timeout         = 15
  concurrent_build_limit = 1

  artifacts {
    type = "NO_ARTIFACTS"
  }

  environment {
    compute_type                = "BUILD_GENERAL1_SMALL"
    image                       = "aws/codebuild/amazonlinux-aarch64-standard:3.0"
    type                        = "ARM_CONTAINER"
    image_pull_credentials_type = "CODEBUILD"
    privileged_mode             = false

    dynamic "environment_variable" {
      for_each = {
        SCHOLARCHAIN_CLOUD_JOB      = "1"
        RAW_BUCKET                  = local.corpus_fetch_raw
        SCHOLARCHAIN_BUNDLE_BUCKET  = local.corpus_fetch_artifact
        SCHOLARCHAIN_BUNDLE_KEY     = local.corpus_fetch_bundle
        SCHOLARCHAIN_REVISION       = var.course_corpus_fetch.revision
        SCHOLARCHAIN_ALLOWED_BOUNDS = join(" ", local.corpus_fetch_bounds)
      }

      content {
        name  = environment_variable.key
        value = environment_variable.value
        type  = "PLAINTEXT"
      }
    }
  }

  logs_config {
    cloudwatch_logs {
      group_name  = aws_cloudwatch_log_group.corpus_fetch[0].name
      stream_name = "fetch"
    }
  }

  source {
    type      = "NO_SOURCE"
    buildspec = local.corpus_fetch_buildspec
  }

  depends_on = [aws_iam_role_policy.corpus_fetch]
}

output "corpus_fetch_job" {
  description = "The opt-in corpus fetch job that scripts/run-corpus-fetch.sh starts after its human gate."
  value = local.corpus_fetch_on ? {
    schemaVersion = 1
    projectName   = local.corpus_fetch_name
    revision      = var.course_corpus_fetch.revision
    bounds        = local.corpus_fetch_bounds
    expiresAt     = var.course_corpus_fetch.expires_at
    rawBucket     = local.corpus_fetch_raw
    bundleBucket  = local.corpus_fetch_artifact
    bundleKey     = local.corpus_fetch_bundle
    logGroup      = local.corpus_fetch_log_group
  } : null
}

output "runtime_worker_scaling" {
  description = "The worker backlog policy inputs a Phase 15 ingestion manifest signs and the runner rechecks live."
  value = contains(local.runtime_roles, "worker") ? {
    schemaVersion       = 1
    cluster             = local.runtime_name
    service             = "worker"
    targetPerTask       = var.runtime_worker_backlog_target
    countsInFlight      = var.runtime_worker_backlog_counts_in_flight
    minCapacity         = local.runtime_scaling_configured["worker"].min_capacity
    maxCapacity         = local.runtime_scaling_configured["worker"].max_capacity
    queueName           = aws_sqs_queue.embedding.name
    deadLetterQueueName = aws_sqs_queue.embedding_dead_letter.name
    maxReceiveCount     = local.embedding_max_receive_count
  } : null
}
