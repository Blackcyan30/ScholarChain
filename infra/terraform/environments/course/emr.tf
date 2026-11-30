variable "bounded_pipeline" {
  description = "Approved EMR execution inputs. Null disables cluster creation."
  type = object({
    mode            = optional(string, "legacy")
    run_size        = optional(string, "sample")
    instance_type   = optional(string)
    revision        = string
    source_key      = optional(string)
    source_etag     = optional(string)
    snapshot_label  = string
    hadoop_jar      = optional(string)
    ebs_kms_key_arn = optional(string)
    bootstrap       = optional(string)
    hadoop_graph = optional(object({
      source_sha256             = string
      jar_checksum_sha256       = string
      publisher_checksum_sha256 = string
      ops_checksum_sha256       = string
      # Larger input: the signed producer manifest and the bound of its snapshot label.
      input_max_bytes = optional(number)
      input_manifest = optional(object({
        snapshot_label = string
        source_uri     = string
        source_sha256  = string
        subset_rule    = string
        works          = number
        records        = number
        bytes          = number
        sha256         = string
        s3_key         = string
      }))
    }))
    spark = optional(object({
      jar                      = string
      jar_checksum_sha256      = string
      hadoop_run_id            = string
      hadoop_j09_run_id        = string
      publication_index_sha256 = string
      j09_manifest_sha256      = string
      input_inventory_sha256   = string
      start_year               = number
      end_year                 = number
      # The signed cap on the exported S3 Vectors documents (--max-vector-documents, 1 to
      # 50,000, the ingestion runner's list ceiling). Null passes no cap (the sample path).
      max_vector_documents = optional(number)
    }))
    # Signed handoff bounds shared by the Hadoop publisher and the Spark staging reader.
    handoff = optional(object({
      max_bytes   = optional(number, 2147483648)
      max_objects = optional(number, 8192)
    }), {})
  })
  default = null

  validation {
    condition = var.bounded_pipeline == null ? true : (
      can(regex("^[a-f0-9]{40}$", var.bounded_pipeline.revision)) &&
      can(regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$", var.bounded_pipeline.snapshot_label)) &&
      (var.bounded_pipeline.ebs_kms_key_arn == null || can(regex("^arn:aws:kms:${var.region}:${var.aws_account_id}:key/[a-f0-9-]{36}$", var.bounded_pipeline.ebs_kms_key_arn))) &&
      (var.bounded_pipeline.bootstrap == null || can(regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}[.]sh$", var.bounded_pipeline.bootstrap)))
    )
    error_message = "Pin the approved revision and snapshot label, and leave ebs_kms_key_arn unset (Terraform creates the EBS key) or name a regional key in this account."
  }

  validation {
    condition = var.bounded_pipeline == null ? true : (
      var.bounded_pipeline.mode == "spark-j09" ? try(
        var.bounded_pipeline.source_key == null && var.bounded_pipeline.source_etag == null &&
        var.bounded_pipeline.hadoop_jar == null && var.bounded_pipeline.hadoop_graph == null &&
        var.bounded_pipeline.bootstrap == null &&
        can(regex("^sparkAnalytics-[A-Za-z0-9._-]{1,68}[.]jar$", var.bounded_pipeline.spark.jar)) &&
        can(regex("^[A-Za-z0-9+/]{43}=$", var.bounded_pipeline.spark.jar_checksum_sha256)) &&
        can(regex("^[a-z0-9][a-z0-9-]{0,47}$", var.bounded_pipeline.spark.hadoop_run_id)) &&
        can(regex("^run:[a-f0-9]{32}$", var.bounded_pipeline.spark.hadoop_j09_run_id)) &&
        alltrue([
          for digest in [
            var.bounded_pipeline.spark.publication_index_sha256,
            var.bounded_pipeline.spark.j09_manifest_sha256,
            var.bounded_pipeline.spark.input_inventory_sha256,
          ] : can(regex("^[a-f0-9]{64}$", digest))
        ]) &&
        var.bounded_pipeline.spark.start_year == floor(var.bounded_pipeline.spark.start_year) &&
        var.bounded_pipeline.spark.end_year == floor(var.bounded_pipeline.spark.end_year) &&
        var.bounded_pipeline.spark.start_year >= 1000 &&
        var.bounded_pipeline.spark.end_year <= 3000 &&
        var.bounded_pipeline.spark.start_year <= var.bounded_pipeline.spark.end_year,
        false
        ) : (
        var.bounded_pipeline.spark == null &&
        (can(regex("^bounded/dblp/[A-Za-z0-9_-]+/[A-Za-z0-9_-]+[.]xml$", var.bounded_pipeline.source_key)) || (
          try(var.bounded_pipeline.hadoop_graph.input_manifest, null) != null &&
          can(regex("^dblp-subset/snapshot_date=[0-9]{4}-[0-9]{2}-[0-9]{2}/[a-z0-9-]{1,40}/[A-Za-z0-9._-]{1,120}[.]xml$", var.bounded_pipeline.source_key))
        )) &&
        can(regex("^[a-f0-9]{32}(-[1-9][0-9]*)?$", var.bounded_pipeline.source_etag)) &&
        can(regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}[.]jar$", var.bounded_pipeline.hadoop_jar))
      )
    )
    error_message = "Use a pinned Spark assembly and sealed Hadoop J09 closure in spark-j09 mode, or configure only approved Hadoop inputs."
  }

  validation {
    condition = var.bounded_pipeline == null ? true : (
      contains(["legacy", "spark-j09"], var.bounded_pipeline.mode) ? var.bounded_pipeline.hadoop_graph == null :
      var.bounded_pipeline.mode == "hadoop-j09" && try(
        var.bounded_pipeline.spark == null && var.bounded_pipeline.bootstrap == null &&
        (var.bounded_pipeline.hadoop_graph.input_manifest == null ? (
          var.bounded_pipeline.hadoop_graph.source_sha256 == local.pipeline_sample_sha256 &&
          filesha256(local.pipeline_sample_path) == local.pipeline_sample_sha256 &&
          var.bounded_pipeline.hadoop_graph.input_max_bytes == null &&
          var.bounded_pipeline.run_size == "sample"
          ) : (
          var.bounded_pipeline.run_size != "sample" &&
          var.bounded_pipeline.snapshot_label != "sample" &&
          var.bounded_pipeline.hadoop_graph.input_manifest.snapshot_label == var.bounded_pipeline.snapshot_label &&
          var.bounded_pipeline.hadoop_graph.input_manifest.sha256 == var.bounded_pipeline.hadoop_graph.source_sha256 &&
          var.bounded_pipeline.hadoop_graph.input_manifest.sha256 != local.pipeline_sample_sha256 &&
          can(regex("^[a-f0-9]{64}$", var.bounded_pipeline.hadoop_graph.input_manifest.sha256)) &&
          (can(regex("^[a-f0-9]{64}$", var.bounded_pipeline.hadoop_graph.input_manifest.source_sha256)) ||
          var.bounded_pipeline.hadoop_graph.input_manifest.source_sha256 == local.pipeline_unverified_source_sha256) &&
          can(regex("^(https|s3)://[!-~]{1,1000}$", var.bounded_pipeline.hadoop_graph.input_manifest.source_uri)) &&
          can(regex("^[^\\x00-\\x1f]{1,512}$", var.bounded_pipeline.hadoop_graph.input_manifest.subset_rule)) &&
          var.bounded_pipeline.hadoop_graph.input_manifest.s3_key == var.bounded_pipeline.source_key &&
          alltrue([for count in [var.bounded_pipeline.hadoop_graph.input_manifest.works, var.bounded_pipeline.hadoop_graph.input_manifest.records, var.bounded_pipeline.hadoop_graph.input_manifest.bytes] :
          count == floor(count) && count >= 1]) &&
          var.bounded_pipeline.hadoop_graph.input_manifest.records >= var.bounded_pipeline.hadoop_graph.input_manifest.works &&
          var.bounded_pipeline.hadoop_graph.input_manifest.works >= try(local.pipeline_profiles[var.bounded_pipeline.run_size].min_accepted_works, 0) &&
          var.bounded_pipeline.hadoop_graph.input_max_bytes != null &&
          var.bounded_pipeline.hadoop_graph.input_max_bytes == floor(var.bounded_pipeline.hadoop_graph.input_max_bytes) &&
          var.bounded_pipeline.hadoop_graph.input_manifest.bytes <= var.bounded_pipeline.hadoop_graph.input_max_bytes &&
          var.bounded_pipeline.hadoop_graph.input_max_bytes <= local.pipeline_input_ceiling_bytes
        )) &&
        can(regex("^[A-Za-z0-9+/]{43}=$", var.bounded_pipeline.hadoop_graph.jar_checksum_sha256)) &&
        var.bounded_pipeline.hadoop_graph.publisher_checksum_sha256 == filebase64sha256("${local.pipeline_script_dir}/bounded_hadoop_publication.py") &&
        var.bounded_pipeline.hadoop_graph.ops_checksum_sha256 == filebase64sha256("${local.pipeline_script_dir}/phase12_ops.py"),
        false
      )
    )
    error_message = "Use legacy or spark-j09 mode, or pin the tracked sample, JAR and both checked-in Python files in hadoop-j09 mode. A larger hadoop-j09 input needs a non-sample run size, a producer manifest with at least the run size's accepted-works floor and a byte bound of at most 512 MiB (Hadoop's limit)."
  }

  validation {
    condition = var.bounded_pipeline == null ? true : (
      contains(["sample", "baseline", "integrated", "burst"], var.bounded_pipeline.run_size) &&
      (var.bounded_pipeline.run_size == "sample" || contains(["hadoop-j09", "spark-j09"], var.bounded_pipeline.mode)) &&
      (var.bounded_pipeline.instance_type == null ? true : (
        var.bounded_pipeline.run_size == "sample" ? var.bounded_pipeline.instance_type == "m5.xlarge" :
        contains(["m6g.xlarge", "m5.xlarge"], var.bounded_pipeline.instance_type)
      )) &&
      var.bounded_pipeline.handoff.max_bytes == floor(var.bounded_pipeline.handoff.max_bytes) &&
      var.bounded_pipeline.handoff.max_objects == floor(var.bounded_pipeline.handoff.max_objects) &&
      var.bounded_pipeline.handoff.max_bytes >= 1 && var.bounded_pipeline.handoff.max_bytes <= local.pipeline_handoff_ceiling.max_bytes &&
      var.bounded_pipeline.handoff.max_objects >= 1 && var.bounded_pipeline.handoff.max_objects <= local.pipeline_handoff_ceiling.max_objects
    )
    error_message = "Use run size sample, baseline, integrated or burst (larger sizes need an enriched mode and m6g.xlarge or m5.xlarge), with handoff bounds of 1 to 2 GiB and 1 to 8192 objects."
  }

  validation {
    condition = try(var.bounded_pipeline.spark.max_vector_documents == null, true) || try(
      floor(var.bounded_pipeline.spark.max_vector_documents) == var.bounded_pipeline.spark.max_vector_documents &&
      var.bounded_pipeline.spark.max_vector_documents >= 1 && var.bounded_pipeline.spark.max_vector_documents <= 50000 &&
      # A larger run must export at least the reviewed vector floor (the spec's 10,000 unless
      # the instructor approved less), so a typo fails here, not after the Spark spend.
      (var.bounded_pipeline.run_size == "sample" || var.bounded_pipeline.spark.max_vector_documents >= var.pipeline_min_vector_documents),
      false,
    )
    error_message = "Set the Spark vector document cap to a whole number from 1 to 50000 (at least pipeline_min_vector_documents for a non-sample run), or leave it unset."
  }
}

variable "pipeline_min_vector_documents" {
  description = "Reviewed floor for the Spark vector document cap of a non-sample run: the spec's 10,000 text chunks. Lower it only for a smaller corpus with written instructor approval (spec: a smaller final scale requires instructor approval and an explanation of the limiting factor)."
  type        = number
  default     = 10000
  nullable    = false

  validation {
    condition     = floor(var.pipeline_min_vector_documents) == var.pipeline_min_vector_documents && var.pipeline_min_vector_documents >= 1 && var.pipeline_min_vector_documents <= 50000
    error_message = "Set the reviewed vector document floor to a whole number from 1 to 50000."
  }
}

locals {
  pipeline_on            = var.bounded_pipeline != null
  pipeline_name          = "${local.name_prefix}-bounded-pipeline"
  pipeline_arn           = "arn:aws:states:${var.region}:${var.aws_account_id}:stateMachine:${local.pipeline_name}"
  pipeline_log_uri       = "s3://${aws_s3_bucket.lake["log"].bucket}/emr/"
  pipeline_work_uri      = "s3://${aws_s3_bucket.lake["curated"].bucket}/${local.emr_pipeline_work_prefix}/"
  pipeline_artifacts     = local.pipeline_on ? "releases/${var.bounded_pipeline.revision}" : null
  pipeline_hadoop        = local.pipeline_on && !local.pipeline_spark_stage ? "${local.pipeline_artifacts}/jobs/${var.bounded_pipeline.hadoop_jar}" : null
  pipeline_spark_stage   = try(var.bounded_pipeline.mode == "spark-j09", false)
  pipeline_release_label = local.pipeline_spark_stage ? "emr-spark-8.2.0" : "emr-7.14.0"
  # A fixed name, so retiring the EBS key (and with it this configuration) leaves the workflow
  # definition that names it unchanged and the cleanup plan delete-only.
  pipeline_security_configuration = "${local.name_prefix}-bounded-v1"
  pipeline_spark                  = local.pipeline_spark_stage ? var.bounded_pipeline.spark : null
  pipeline_spark_jar              = local.pipeline_spark_stage ? "${local.pipeline_artifacts}/jobs/${local.pipeline_spark.jar}" : null
  pipeline_spark_input            = local.pipeline_spark_stage ? "${local.emr_pipeline_work_prefix}/${local.pipeline_spark.hadoop_run_id}/hadoop/" : null
  pipeline_four_stage             = try(var.bounded_pipeline.mode == "hadoop-j09", false)
  pipeline_script_dir             = "${path.module}/../../../../scripts/lib"
  pipeline_sample_path            = "${local.pipeline_script_dir}/../../datasets/samples/dblp/dblp-sample.xml"
  pipeline_sample_sha256          = "60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f"
  pipeline_sample_bytes           = 12587

  # Larger input: bound each approved label by its signed byte bound. The ceiling is Hadoop's own
  # --max-input-bytes maximum (512 MiB); the launcher passes the signed size to the jar.
  pipeline_input_ceiling_bytes = 536870912
  pipeline_handoff_ceiling     = { max_bytes = 2147483648, max_objects = 8192 }
  pipeline_input               = try(var.bounded_pipeline.hadoop_graph.input_manifest, null)
  pipeline_input_bytes         = try(local.pipeline_input.bytes, local.pipeline_sample_bytes)
  pipeline_input_max_bytes     = try(var.bounded_pipeline.hadoop_graph.input_max_bytes, null) == null ? local.pipeline_sample_bytes : var.bounded_pipeline.hadoop_graph.input_max_bytes

  # The full release publishes no SHA-256, so the producer records exactly this text as the
  # manifest's source_sha256 (datasets/scripts/fetch-dblp-subset.sh:34, dblp_subset.py:259).
  # It is provenance only: the fetched object's own sha256 stays the strict integrity binding.
  pipeline_unverified_source_sha256 = "UNVERIFIED: not published for the release"

  # S3 reports a FULL_OBJECT SHA-256 as base64 of the raw digest; convert the signed hex.
  pipeline_hex_digits = split("", "0123456789abcdef")
  pipeline_b64_digits = split("", "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/")
  pipeline_source_nibbles = local.pipeline_four_stage ? [
    for digit in split("", var.bounded_pipeline.hadoop_graph.source_sha256) : index(local.pipeline_hex_digits, digit)
  ] : []
  pipeline_source_words = [
    for group in range(length(local.pipeline_source_nibbles) == 64 ? 10 : 0) :
    sum([for offset in range(6) : local.pipeline_source_nibbles[6 * group + offset] * pow(16, 5 - offset)])
  ]
  pipeline_source_tail = length(local.pipeline_source_nibbles) == 64 ? sum([
    for offset in range(4) : local.pipeline_source_nibbles[60 + offset] * pow(16, 3 - offset)
  ]) : 0
  pipeline_source_b64 = length(local.pipeline_source_nibbles) == 64 ? join("", concat(
    [for word in local.pipeline_source_words : join("", [
      local.pipeline_b64_digits[floor(word / 262144) % 64], local.pipeline_b64_digits[floor(word / 4096) % 64],
      local.pipeline_b64_digits[floor(word / 64) % 64], local.pipeline_b64_digits[word % 64],
    ])],
    [
      local.pipeline_b64_digits[floor(local.pipeline_source_tail / 1024)],
      local.pipeline_b64_digits[floor(local.pipeline_source_tail / 16) % 64],
      local.pipeline_b64_digits[(local.pipeline_source_tail % 16) * 4], "=",
    ],
  )) : ""
  pipeline_handoff = try(var.bounded_pipeline.handoff, { max_bytes = 2147483648, max_objects = 8192 })

  # Run size selects capacity, time limits and the accepted-works floor. The Hadoop and Spark
  # executions each run their own cluster, so each gets its own window and the two sum to the
  # run window: baseline 3 h, integrated 4 h 40 min, burst 5 h. A window covers cluster start
  # (24 polls), the step, the seal check and one 1440 s termination, so a step limit is its window
  # minus 3000 s. P15-T26: the integrated Spark stage timed out at its 4200 s step on 2026-11-30,
  # so it gets 6600 s (window 9600 s), still under the 10800 s burst ceiling.
  # Spark executors (fixed sizes only; burst uses dynamic allocation): the core node is one
  # m6g.xlarge whose NodeManager offers 11712 MiB and 4 vCores (p15-spark-100k-1 node log); the
  # primary runs no NodeManager. YARN uses the DefaultResourceCalculator (memory only, minimum
  # allocation 1 MiB, RM log). A cluster-mode driver would take 2432 MiB (2048m + 384m) of the
  # core node, so integrated runs the driver in client mode on the primary (the EMR step process).
  # Client mode still places the ExecutorLauncher AM on the core node: spark.yarn.am.memory is
  # pinned at 512m (its default) plus 384m overhead = 896 MiB. With 4 x 1 core x 2304m executors
  # the core node holds 896 + 4 x (2304 + 384) = 11648 of 11712 MiB (64 spare); 2400m would need
  # 12032 and start only 3 (review P15-T26-R1). vCores are not enforced, so AM + 4 executors run.
  # The primary (15613 MiB) had about 7.1 GiB free at 14:15 on p15-spark-100k-1 (process RSS sum
  # 8463 MiB, instance-state log; ResourceManager, proxy and JobHistoryServer at -Xmx2401m,
  # NameNode -Xmx1766m), and the cluster-mode spark-submit client (558 MiB RSS) goes away. The
  # driver gets 3g heap, about 3.75 GiB with native memory and its 64 S3 copy threads (spark
  # P15-T24 publishes about 200,000 objects from the driver), which fits that headroom.
  # The driver output moves from YARN container 000001 to the step's stdout and stderr.
  # Only the burst Spark stage adds Spot task nodes; every other size keeps the fixed On-Demand pair.
  # min_accepted_works is the J01 ACCEPTED_RECORDS floor. It mirrors dataset-manifest.yaml
  # bounded_producer.accepted_floors per bound (integrated-100k = 100,000, burst-250k = 250,000);
  # baseline and integrated use the integrated-100k floor. A render test cross-checks the values.
  pipeline_run_size = try(var.bounded_pipeline.run_size, "sample")
  pipeline_profiles = {
    sample = {
      larger                   = false, spot_tasks = false, min_accepted_works = 0,
      hadoop_execution_timeout = 3420, spark_execution_timeout = 3420,
      hadoop_step_timeout      = 960, spark_step_timeout = 600,
      hadoop_run_timeout       = 360, publish_timeout = 150, spark_partitions = 2,
      spark_executors          = 2, spark_executor_memory = "2g",
      spark_deploy_mode        = "cluster", spark_driver_memory = null, spark_am_memory = null,
    }
    baseline = {
      larger                   = true, spot_tasks = false, min_accepted_works = 100000,
      hadoop_execution_timeout = 6000, spark_execution_timeout = 4800,
      hadoop_step_timeout      = 3000, spark_step_timeout = 1800,
      hadoop_run_timeout       = 2000, publish_timeout = 600, spark_partitions = 16,
      spark_executors          = 2, spark_executor_memory = "2g",
      spark_deploy_mode        = "cluster", spark_driver_memory = null, spark_am_memory = null,
    }
    integrated = {
      larger                   = true, spot_tasks = false, min_accepted_works = 100000,
      hadoop_execution_timeout = 7200, spark_execution_timeout = 9600,
      hadoop_step_timeout      = 4200, spark_step_timeout = 6600,
      hadoop_run_timeout       = 3200, publish_timeout = 600, spark_partitions = 16,
      spark_executors          = 4, spark_executor_memory = "2304m",
      spark_deploy_mode        = "client", spark_driver_memory = "3g", spark_am_memory = "512m",
    }
    burst = {
      larger                   = true, spot_tasks = true, min_accepted_works = 250000,
      hadoop_execution_timeout = 7200, spark_execution_timeout = 10800,
      hadoop_step_timeout      = 4200, spark_step_timeout = 7800,
      hadoop_run_timeout       = 3200, publish_timeout = 600, spark_partitions = 16,
      # Dynamic allocation sets the count; spark_executors stays only for one profile shape.
      spark_executors   = 2, spark_executor_memory = "2g",
      spark_deploy_mode = "cluster", spark_driver_memory = null, spark_am_memory = null,
    }
  }
  pipeline_profile = local.pipeline_profiles[local.pipeline_run_size]
  pipeline_instance_type = (
    try(var.bounded_pipeline.instance_type, null) != null ? var.bounded_pipeline.instance_type :
    local.pipeline_profile.larger ? "m6g.xlarge" : "m5.xlarge"
  )
  pipeline_scaling = {
    min_units     = 1, max_units = 3, max_core_units = 1, max_on_demand_units = 1,
    min_executors = 1, initial_executors = 2, max_executors = 8,
  }
  # Spot task nodes exist only in the burst Spark stage; Hadoop's single reducer cannot use them.
  pipeline_spot_on = local.pipeline_on && local.pipeline_spark_stage && local.pipeline_profile.spot_tasks
  # AWSServiceRoleForEC2Spot is a human prerequisite (see course.tfvars.example), never managed here.
  pipeline_spot_role_arn = "arn:aws:iam::${var.aws_account_id}:role/aws-service-role/spot.amazonaws.com/AWSServiceRoleForEC2Spot"
  pipeline_hadoop_script_keys = local.pipeline_four_stage ? [
    "${local.pipeline_artifacts}/jobs/bounded_hadoop_publication.py",
    "${local.pipeline_artifacts}/jobs/phase12_ops.py",
  ] : []
  pipeline_bootstrap = try(var.bounded_pipeline.bootstrap, null)
  pipeline_bootstrap_key = local.pipeline_bootstrap == null ? null : (
    "${local.pipeline_artifacts}/bootstrap/${local.pipeline_bootstrap}"
  )
  pipeline_labels = merge(local.tags, { ScholarChainWorkflow = local.pipeline_name })
  cluster_scope   = "arn:aws:elasticmapreduce:${var.region}:${var.aws_account_id}:cluster/*"
  # EMR's documented trust guard (emr-iam-role.html) is any EMR resource in the account, not
  # cluster/*: with cluster/* the S3 launch failed "EMR service role ... is invalid" (P14-T23).
  emr_trust_source_scope = "arn:aws:elasticmapreduce:${var.region}:${var.aws_account_id}:*"
}

resource "aws_iam_role" "emr_service" {
  count = local.pipeline_on ? 1 : 0

  name = "${local.name_prefix}-emr-service"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "sts:AssumeRole"
      Principal = { Service = "elasticmapreduce.amazonaws.com" }
      Condition = {
        StringEquals = { "aws:SourceAccount" = var.aws_account_id }
        ArnLike      = { "aws:SourceArn" = local.emr_trust_source_scope }
      }
    }]
  })
}

resource "aws_iam_role_policy_attachment" "emr_service" {
  count = length(aws_iam_role.emr_service)

  role       = aws_iam_role.emr_service[0].name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonEMRServicePolicy_v2"
}

resource "aws_iam_role" "emr_ec2" {
  count = local.pipeline_on ? 1 : 0

  name = "${local.name_prefix}-emr-ec2"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "sts:AssumeRole"
      Principal = { Service = "ec2.amazonaws.com" }
    }]
  })
}

resource "aws_iam_instance_profile" "emr_ec2" {
  count = length(aws_iam_role.emr_ec2)

  name = aws_iam_role.emr_ec2[0].name
  role = aws_iam_role.emr_ec2[0].name
}

resource "aws_iam_role_policy_attachment" "emr_ec2" {
  count = length(aws_iam_role.emr_ec2)

  role       = aws_iam_role.emr_ec2[0].name
  policy_arn = aws_iam_policy.data_emr.arn
}

resource "aws_iam_role_policy" "emr_bootstrap" {
  count = local.pipeline_bootstrap_key == null ? 0 : 1

  name = "read-exact-release-bootstrap"
  role = aws_iam_role.emr_ec2[0].name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = "s3:GetObject"
      Resource = "${aws_s3_bucket.lake["artifact"].arn}/${local.pipeline_bootstrap_key}"
    }]
  })
}

resource "aws_iam_role_policy" "emr_ec2_pass" {
  count = length(aws_iam_role.emr_service)

  name = "pass-only-course-instance-role"
  role = aws_iam_role.emr_service[0].name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "iam:PassRole"
      Resource  = aws_iam_role.emr_ec2[0].arn
      Condition = { StringEquals = { "iam:PassedToService" = "ec2.amazonaws.com" } }
    }]
  })
}

resource "aws_iam_role_policy" "emr_storage_key" {
  for_each = local.pipeline_ebs_key_live ? {
    service = aws_iam_role.emr_service[0].name
    ec2     = aws_iam_role.emr_ec2[0].name
  } : {}

  name = "use-approved-ebs-key"
  role = each.value

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = ["kms:DescribeKey", "kms:Decrypt", "kms:GenerateDataKeyWithoutPlaintext", "kms:ReEncrypt*"]
        Resource = local.pipeline_ebs_key_arn
      },
      {
        Effect    = "Allow"
        Action    = "kms:CreateGrant"
        Resource  = local.pipeline_ebs_key_arn
        Condition = { Bool = { "kms:GrantIsForAWSResource" = "true" } }
      },
    ]
  })
}

locals {
  pipeline_security_configuration_json = jsonencode({
    EncryptionConfiguration = {
      EnableAtRestEncryption    = true
      EnableInTransitEncryption = true
      InTransitEncryptionConfiguration = {
        TLSCertificateConfiguration = {
          CertificateProviderType = "EMR"
          SecretTags              = [for tag, value in local.pipeline_labels : { Key = tag, Value = value }]
        }
      }
      AtRestEncryptionConfiguration = {
        S3EncryptionConfiguration = { EncryptionMode = "SSE-S3" }
        LocalDiskEncryptionConfiguration = {
          EnableEbsEncryption       = true
          EncryptionKeyProviderType = "AwsKms"
          AwsKmsKey                 = local.pipeline_ebs_key_arn
        }
      }
    }
    # Both fields are required once the block is present (CreateSecurityConfiguration returns 400
    # otherwise). Version 2 allows IMDSv2 only. The hop limit stays at the documented default of
    # 1: Hadoop and Spark run as host processes under YARN, with no container network hop.
    # https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-create-security-configuration.html
    InstanceMetadataServiceConfiguration = {
      MinimumInstanceMetadataServiceVersion = 2
      HttpPutResponseHopLimit               = 1
    }
  })
}

# P14-T16: EMR stores the configuration with CACertificateSecretARN (the secret it created from
# SecretTags) in place of SecretTags, so the stored value never equals the sent one, and
# configuration forces replacement. The configuration ignores that rewrite; this record carries
# the intended JSON's hash, and any change to that JSON updates it, which replaces the
# configuration. The trigger names the whole instance, not an attribute: only an update or
# replace of the instance triggers, so the plan that first creates the record does not.
# https://developer.hashicorp.com/terraform/language/meta-arguments/lifecycle
resource "terraform_data" "emr_security_configuration_intent" {
  count = local.pipeline_ebs_key_live ? 1 : 0

  input = sha256(local.pipeline_security_configuration_json)
}

resource "aws_emr_security_configuration" "bounded" {
  count = local.pipeline_ebs_key_live ? 1 : 0

  name          = local.pipeline_security_configuration
  configuration = local.pipeline_security_configuration_json

  lifecycle {
    ignore_changes       = [configuration]
    replace_triggered_by = [terraform_data.emr_security_configuration_intent[count.index]]
  }
}

# EC2 launches Spot task nodes through the account's AWSServiceRoleForEC2Spot role. With the
# customer managed EBS key of the security configuration it needs this grant, exactly as the
# EC2 Spot guide prescribes. Applying it requires the role to exist already.
resource "aws_kms_grant" "emr_spot" {
  count = local.pipeline_spot_on && local.pipeline_ebs_key_live ? 1 : 0

  name              = "${local.name_prefix}-emr-spot-ebs"
  key_id            = local.pipeline_ebs_key_arn
  grantee_principal = local.pipeline_spot_role_arn
  operations = [
    "Decrypt", "Encrypt", "GenerateDataKey", "GenerateDataKeyWithoutPlaintext",
    "CreateGrant", "DescribeKey", "ReEncryptFrom", "ReEncryptTo",
  ]
}
